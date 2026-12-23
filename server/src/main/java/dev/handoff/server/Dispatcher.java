package dev.handoff.server;

import dev.handoff.engine.Costs;
import dev.handoff.engine.Matcher;
import dev.handoff.engine.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Offers waiting orders to idle couriers, and takes back offers and orders that couriers let go. */
@Component
class Dispatcher {

    private final JdbcTemplate jdbc;
    private final Matcher matcher;
    private final Outbox outbox;
    private final DispatchProperties properties;

    Dispatcher(JdbcTemplate jdbc, Matcher matcher, Outbox outbox, DispatchProperties properties) {
        this.jdbc = jdbc;
        this.matcher = matcher;
        this.outbox = outbox;
        this.properties = properties;
    }

    private record WaitingOrder(UUID id, Point pickup, double secondsWaited) {
    }

    private record IdleCourier(UUID id, Point position) {
    }

    private record Pair(UUID orderId, UUID courierId) {
    }

    /**
     * One round, unless another server is already running one. The lock is for match quality, since two
     * rounds at once would each see half the picture. {@link #offerRound} is safe without it.
     */
    @Transactional
    public int runRound() {
        return Locks.tryLock(jdbc, Locks.DISPATCH) ? offerRound() : 0;
    }

    /** @return how many offers were made */
    @Transactional
    public int offerRound() {
        List<WaitingOrder> orders = jdbc.query("""
                select id, pickup_x, pickup_y, extract(epoch from now() - created_at) as waited
                from orders where status = 'WAITING' order by created_at limit ?
                """,
                (rs, i) -> new WaitingOrder(rs.getObject("id", UUID.class),
                        new Point(rs.getDouble("pickup_x"), rs.getDouble("pickup_y")), rs.getDouble("waited")),
                properties.maxOrdersPerRound());
        if (orders.isEmpty()) {
            return 0;
        }
        List<IdleCourier> couriers = jdbc.query("""
                select c.id, l.x, l.y from couriers c join courier_locations l on l.courier_id = c.id
                where c.status = 'IDLE' and l.seen_at > now() - make_interval(secs => ?)
                """,
                (rs, i) -> new IdleCourier(rs.getObject("id", UUID.class),
                        new Point(rs.getDouble("x"), rs.getDouble("y"))),
                properties.staleAfter().toMillis() / 1000.0);
        if (couriers.isEmpty()) {
            return 0;
        }

        List<Pair> claimed = claim(match(orders, couriers));
        makeOffers(claimed);
        return claimed.size();
    }

    private List<Pair> match(List<WaitingOrder> orders, List<IdleCourier> couriers) {
        Map<UUID, Set<UUID>> refusals = refusals(orders);
        double[][] cost = new double[orders.size()][couriers.size()];
        for (int o = 0; o < orders.size(); o++) {
            WaitingOrder order = orders.get(o);
            Set<UUID> refusedBy = refusals.getOrDefault(order.id(), Set.of());
            for (int c = 0; c < couriers.size(); c++) {
                IdleCourier courier = couriers.get(c);
                cost[o][c] = refusedBy.contains(courier.id())
                        ? Matcher.FORBIDDEN
                        : Costs.of(courier.position(), order.pickup(), order.secondsWaited());
            }
        }
        int[] result = matcher.match(cost);
        List<Pair> pairs = new ArrayList<>();
        for (int o = 0; o < result.length; o++) {
            if (result[o] != Matcher.UNMATCHED) {
                pairs.add(new Pair(orders.get(o).id(), couriers.get(result[o]).id()));
            }
        }
        return pairs;
    }

    /** Couriers who turned an order down in the last minute are not asked again straight away. */
    private Map<UUID, Set<UUID>> refusals(List<WaitingOrder> orders) {
        Map<UUID, Set<UUID>> refusals = new HashMap<>();
        jdbc.query("""
                select order_id, courier_id from offers
                where order_id = any (?) and status in ('DECLINED', 'EXPIRED', 'ABANDONED')
                  and closed_at > now() - interval '1 minute'
                """,
                rs -> {
                    refusals.computeIfAbsent(rs.getObject(1, UUID.class), k -> new HashSet<>())
                            .add(rs.getObject(2, UUID.class));
                },
                (Object) orders.stream().map(WaitingOrder::id).toArray(UUID[]::new));
        return refusals;
    }

    /**
     * Locks both sides of each pair and rechecks their status, since either may have changed after it was
     * read. SKIP LOCKED means two rounds never wait on each other, so they cannot deadlock.
     */
    private List<Pair> claim(List<Pair> pairs) {
        Set<UUID> couriers = lock("select id from couriers where id = any (?) and status = 'IDLE' for update skip locked",
                pairs.stream().map(Pair::courierId).toArray(UUID[]::new));
        // Only lock orders whose courier was claimed. Locking them all would let two rounds each hold the
        // courier for one half of the pairs and the order for the other half, and both end up with nothing.
        List<Pair> withCourier = pairs.stream().filter(p -> couriers.contains(p.courierId())).toList();
        Set<UUID> orders = lock("select id from orders where id = any (?) and status = 'WAITING' for update skip locked",
                withCourier.stream().map(Pair::orderId).toArray(UUID[]::new));
        return withCourier.stream().filter(p -> orders.contains(p.orderId())).toList();
    }

    private Set<UUID> lock(String sql, UUID[] ids) {
        return new HashSet<>(jdbc.query(sql, (rs, i) -> rs.getObject(1, UUID.class), (Object) ids));
    }

    private void makeOffers(List<Pair> pairs) {
        if (pairs.isEmpty()) {
            return;
        }
        double ttlSeconds = properties.offerTtl().toMillis() / 1000.0;
        jdbc.batchUpdate("""
                insert into offers (id, order_id, courier_id, status, created_at, expires_at)
                values (?, ?, ?, 'PENDING', clock_timestamp(), clock_timestamp() + make_interval(secs => ?))
                """,
                pairs.stream()
                        .map(p -> new Object[] {UUID.randomUUID(), p.orderId(), p.courierId(), ttlSeconds})
                        .toList());
        jdbc.update("update orders set status = 'OFFERED' where id = any (?)",
                (Object) pairs.stream().map(Pair::orderId).toArray(UUID[]::new));
        jdbc.update("update couriers set status = 'OFFERED' where id = any (?)",
                (Object) pairs.stream().map(Pair::courierId).toArray(UUID[]::new));
        outbox.addAll(OrderEvent.Type.OFFERED,
                pairs.stream().map(p -> new Outbox.Subject(p.orderId(), p.courierId())).toList());
    }

    /** Puts orders back in the queue when their offer ran out unanswered. */
    @Transactional
    public int expireOffers() {
        List<Outbox.Subject> expired = jdbc.query("""
                update offers set status = 'EXPIRED', closed_at = clock_timestamp()
                where id in (select id from offers where status = 'PENDING' and expires_at <= now()
                             for update skip locked)
                returning order_id, courier_id
                """,
                (rs, i) -> new Outbox.Subject(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
        requeue(expired, "IDLE", OrderEvent.Type.EXPIRED);
        return expired.size();
    }

    /** Puts orders back in the queue when their courier went silent before pickup. */
    @Transactional
    public int releaseAbandoned() {
        List<Outbox.Subject> abandoned = jdbc.query("""
                update offers set status = 'ABANDONED', closed_at = clock_timestamp()
                where id in (select f.id from offers f
                             join orders o on o.id = f.order_id
                             join courier_locations l on l.courier_id = f.courier_id
                             where f.status = 'ACCEPTED' and o.status = 'ASSIGNED'
                               and l.seen_at < now() - make_interval(secs => ?)
                             for update of f, o skip locked)
                returning order_id, courier_id
                """,
                (rs, i) -> new Outbox.Subject(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
                properties.abandonAfter().toMillis() / 1000.0);
        requeue(abandoned, "OFFLINE", OrderEvent.Type.ABANDONED);
        return abandoned.size();
    }

    /** Deletes delivered orders once they are old enough, so the tables stop growing. */
    @Transactional
    public int purgeDelivered() {
        UUID[] old = jdbc.query("""
                select id from orders
                where status = 'DELIVERED' and delivered_at < now() - make_interval(secs => ?) limit 5000
                """, (rs, i) -> rs.getObject(1, UUID.class), (double) properties.keepDeliveredFor().toSeconds())
                .toArray(UUID[]::new);
        jdbc.update("delete from offers where order_id = any (?)", (Object) old);
        return jdbc.update("delete from orders where id = any (?)", (Object) old);
    }

    private void requeue(List<Outbox.Subject> released, String courierStatus, OrderEvent.Type type) {
        if (released.isEmpty()) {
            return;
        }
        jdbc.update("""
                update orders set status = 'WAITING', courier_id = null, assigned_at = null where id = any (?)
                """, (Object) released.stream().map(Outbox.Subject::orderId).toArray(UUID[]::new));
        jdbc.update("update couriers set status = ? where id = any (?)", courierStatus,
                released.stream().map(Outbox.Subject::courierId).toArray(UUID[]::new));
        outbox.addAll(type, released);
    }
}
