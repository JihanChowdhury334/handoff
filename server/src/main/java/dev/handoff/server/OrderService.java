package dev.handoff.server;

import dev.handoff.engine.Point;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Placing orders, and moving them through pickup and delivery. */
@Service
class OrderService {

    private final JdbcTemplate jdbc;
    private final Outbox outbox;

    OrderService(JdbcTemplate jdbc, Outbox outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    enum Status { WAITING, OFFERED, ASSIGNED, PICKED_UP, DELIVERED }

    record Order(UUID id, Status status, Point pickup, Point dropoff, UUID courierId,
                 Instant createdAt, Instant assignedAt, Instant pickedUpAt, Instant deliveredAt) {
    }

    record Placed(Order order, boolean created) {
    }

    /** Places an order once per key, however many times the client retries. */
    @Transactional
    public Placed place(String idempotencyKey, Point pickup, Point dropoff) {
        UUID id = UUID.randomUUID();
        // If another request with this key is in flight, this waits for it to commit or roll back.
        int inserted = jdbc.update("""
                insert into orders (id, idempotency_key, pickup_x, pickup_y, dropoff_x, dropoff_y, status)
                values (?, ?, ?, ?, ?, ?, 'WAITING')
                on conflict (idempotency_key) do nothing
                """, id, idempotencyKey, pickup.x(), pickup.y(), dropoff.x(), dropoff.y());
        if (inserted == 1) {
            outbox.add(OrderEvent.Type.PLACED, id, null);
            return new Placed(get(id), true);
        }
        Order existing = query("idempotency_key = ?", idempotencyKey).getFirst();
        if (!existing.pickup().equals(pickup) || !existing.dropoff().equals(dropoff)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "This Idempotency-Key was already used for a different order");
        }
        return new Placed(existing, false);
    }

    Order get(UUID id) {
        return query("id = ?", id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such order"));
    }

    @Transactional
    public Order pickUp(UUID orderId, UUID courierId) {
        int changed = jdbc.update("""
                update orders set status = 'PICKED_UP', picked_up_at = now()
                where id = ? and courier_id = ? and status = 'ASSIGNED'
                """, orderId, courierId);
        if (changed == 1) {
            outbox.add(OrderEvent.Type.PICKED_UP, orderId, courierId);
        }
        return settled(orderId, courierId, changed, Status.PICKED_UP);
    }

    @Transactional
    public Order deliver(UUID orderId, UUID courierId) {
        int changed = jdbc.update("""
                update orders set status = 'DELIVERED', delivered_at = now()
                where id = ? and courier_id = ? and status = 'PICKED_UP'
                """, orderId, courierId);
        if (changed == 1) {
            jdbc.update("""
                    update offers set status = 'COMPLETED', closed_at = clock_timestamp()
                    where order_id = ? and courier_id = ? and status = 'ACCEPTED'
                    """, orderId, courierId);
            jdbc.update("update couriers set status = 'IDLE' where id = ?", courierId);
            outbox.add(OrderEvent.Type.DELIVERED, orderId, courierId);
        }
        return settled(orderId, courierId, changed, Status.DELIVERED);
    }

    /** A repeat of a request that already worked succeeds again. Anything else that changed nothing is a conflict. */
    private Order settled(UUID orderId, UUID courierId, int changed, Status wanted) {
        Order order = get(orderId);
        if (changed == 0 && !(order.status() == wanted && courierId.equals(order.courierId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Order is " + order.status() + " and cannot become " + wanted + " for this courier");
        }
        return order;
    }

    private List<Order> query(String where, Object argument) {
        return jdbc.query("select * from orders where " + where, OrderService::map, argument);
    }

    private static Order map(ResultSet rs, int row) throws SQLException {
        return new Order(
                rs.getObject("id", UUID.class),
                Status.valueOf(rs.getString("status")),
                new Point(rs.getDouble("pickup_x"), rs.getDouble("pickup_y")),
                new Point(rs.getDouble("dropoff_x"), rs.getDouble("dropoff_y")),
                rs.getObject("courier_id", UUID.class),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("assigned_at")),
                instant(rs.getTimestamp("picked_up_at")),
                instant(rs.getTimestamp("delivered_at")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
