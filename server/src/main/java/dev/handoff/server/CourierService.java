package dev.handoff.server;

import dev.handoff.engine.Point;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Courier sign-in, heartbeats, and answers to offers. */
@Service
class CourierService {

    private final JdbcTemplate jdbc;
    private final Outbox outbox;

    CourierService(JdbcTemplate jdbc, Outbox outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    enum Status { OFFLINE, IDLE, OFFERED, BUSY }

    record Courier(UUID id, String name, Status status) {
    }

    /** What the courier should be doing now: an offer to answer, or an order to carry. */
    record Task(UUID offerId, UUID orderId, OrderService.Status orderStatus, Point pickup, Point dropoff,
                Instant expiresAt) {
    }

    record Heartbeat(Status status, Task task) {
    }

    @Transactional
    public Courier signUp(String name, Point position) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into couriers (id, name, status) values (?, ?, 'IDLE')", id, name);
        jdbc.update("insert into courier_locations (courier_id, x, y) values (?, ?, ?)", id, position.x(), position.y());
        return new Courier(id, name, Status.IDLE);
    }

    /**
     * Records the courier's position and returns their current task. The reply carries the whole state, so
     * a courier's app that restarts or misses a message catches up on its next heartbeat.
     */
    Heartbeat heartbeat(UUID courierId, Point position) {
        int updated = jdbc.update("update courier_locations set x = ?, y = ?, seen_at = now() where courier_id = ?",
                position.x(), position.y(), courierId);
        if (updated == 0) {
            throw notFound();
        }
        return jdbc.queryForObject("""
                select c.status, f.id as offer_id, f.expires_at, o.id as order_id, o.status as order_status,
                       o.pickup_x, o.pickup_y, o.dropoff_x, o.dropoff_y
                from couriers c
                left join offers f on f.courier_id = c.id and f.status in ('PENDING', 'ACCEPTED')
                left join orders o on o.id = f.order_id
                where c.id = ?
                """,
                (rs, i) -> {
                    UUID offerId = rs.getObject("offer_id", UUID.class);
                    Task task = offerId == null ? null : new Task(offerId,
                            rs.getObject("order_id", UUID.class),
                            OrderService.Status.valueOf(rs.getString("order_status")),
                            new Point(rs.getDouble("pickup_x"), rs.getDouble("pickup_y")),
                            new Point(rs.getDouble("dropoff_x"), rs.getDouble("dropoff_y")),
                            rs.getTimestamp("expires_at").toInstant());
                    return new Heartbeat(Status.valueOf(rs.getString("status")), task);
                },
                courierId);
    }

    /** Couriers can only change availability between jobs. */
    @Transactional
    public Courier setOnline(UUID courierId, boolean online) {
        jdbc.update("update couriers set status = ? where id = ? and status in ('IDLE', 'OFFLINE')",
                online ? "IDLE" : "OFFLINE", courierId);
        Courier courier = get(courierId);
        if (courier.status() != (online ? Status.IDLE : Status.OFFLINE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Courier is " + courier.status());
        }
        return courier;
    }

    /**
     * Accepting races with the offer expiring. Both are updates that require the offer to be PENDING, and
     * Postgres runs updates to one row one after the other, so exactly one of them takes effect.
     */
    @Transactional
    public void accept(UUID offerId, UUID courierId) {
        UUID orderId = answer("""
                update offers set status = 'ACCEPTED'
                where id = ? and courier_id = ? and status = 'PENDING' and expires_at > now()
                returning order_id
                """, offerId, courierId, "ACCEPTED");
        if (orderId == null) {
            return;
        }
        jdbc.update("update orders set status = 'ASSIGNED', courier_id = ?, assigned_at = now() where id = ?",
                courierId, orderId);
        jdbc.update("update couriers set status = 'BUSY' where id = ?", courierId);
        outbox.add(OrderEvent.Type.ASSIGNED, orderId, courierId);
    }

    @Transactional
    public void decline(UUID offerId, UUID courierId) {
        UUID orderId = answer("""
                update offers set status = 'DECLINED', closed_at = clock_timestamp()
                where id = ? and courier_id = ? and status = 'PENDING'
                returning order_id
                """, offerId, courierId, "DECLINED");
        if (orderId == null) {
            return;
        }
        jdbc.update("update orders set status = 'WAITING' where id = ?", orderId);
        jdbc.update("update couriers set status = 'IDLE' where id = ?", courierId);
        outbox.add(OrderEvent.Type.DECLINED, orderId, courierId);
    }

    /** @return the order, or null when this is a repeat of an answer already recorded */
    private UUID answer(String sql, UUID offerId, UUID courierId, String wanted) {
        var answered = jdbc.query(sql, (rs, i) -> rs.getObject(1, UUID.class), offerId, courierId);
        if (!answered.isEmpty()) {
            return answered.getFirst();
        }
        var status = jdbc.queryForList("select status from offers where id = ? and courier_id = ?",
                String.class, offerId, courierId);
        if (status.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such offer for this courier");
        }
        String current = status.getFirst();
        if (!current.equals(wanted)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Offer is no longer open (" + (current.equals("PENDING") ? "EXPIRED" : current) + ")");
        }
        return null;
    }

    private Courier get(UUID id) {
        return jdbc.query("select id, name, status from couriers where id = ?",
                        (rs, i) -> new Courier(rs.getObject(1, UUID.class), rs.getString(2), Status.valueOf(rs.getString(3))),
                        id)
                .stream().findFirst().orElseThrow(CourierService::notFound);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such courier");
    }
}
