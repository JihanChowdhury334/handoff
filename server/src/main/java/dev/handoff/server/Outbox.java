package dev.handoff.server;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Records events in the caller's transaction, so an event exists exactly when its change was committed. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class Outbox {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    Outbox(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** One order and the courier involved, if any. */
    record Subject(UUID orderId, UUID courierId) {
    }

    public void add(OrderEvent.Type type, UUID orderId, UUID courierId) {
        addAll(type, List.of(new Subject(orderId, courierId)));
    }

    public void addAll(OrderEvent.Type type, Collection<Subject> subjects) {
        Map<UUID, UUID> courierByOrder = new HashMap<>();
        subjects.forEach(s -> courierByOrder.put(s.orderId(), s.courierId()));
        // The database's clock is used throughout, so servers with drifting clocks still agree.
        List<OrderEvent> events = jdbc.query("""
                select id, now() as at, (extract(epoch from now() - created_at) * 1000)::bigint as millis
                from orders where id = any (?)
                """,
                (rs, i) -> {
                    UUID orderId = rs.getObject("id", UUID.class);
                    return new OrderEvent(UUID.randomUUID(), orderId, type, courierByOrder.get(orderId),
                            rs.getTimestamp("at").toInstant(), rs.getLong("millis"));
                },
                (Object) courierByOrder.keySet().toArray(UUID[]::new));
        jdbc.batchUpdate("insert into outbox (event_id, order_id, payload) values (?, ?, ?)",
                events.stream()
                        .map(e -> new Object[] {e.eventId(), e.orderId(), json.writeValueAsString(e)})
                        .toList());
    }
}
