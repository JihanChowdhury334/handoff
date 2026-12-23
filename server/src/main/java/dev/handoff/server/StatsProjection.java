package dev.handoff.server;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Keeps per-minute totals up to date from the event stream. */
@Component
class StatsProjection {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    StatsProjection(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record Minute(Instant minute, long placed, long assigned, long delivered,
                  Double averageAssignSeconds, Double averageDeliverySeconds) {
    }

    /**
     * Handles a batch at a time, because one update per event had every consumer queueing for the same
     * minute's row. Waiting up to half a second for more events makes the batches worth having. Recording the ids and adding the totals commit together, so a redelivered event is
     * counted once.
     */
    @KafkaListener(topics = OrderEvent.TOPIC, groupId = "stats", concurrency = "2", batch = "true",
            properties = {"fetch.min.bytes=100000", "fetch.max.wait.ms=500"})
    @Transactional
    public void on(List<String> payloads) {
        List<OrderEvent> events = payloads.stream().map(p -> json.readValue(p, OrderEvent.class)).toList();
        Set<UUID> unseen = record(events);
        // Sorted, so that two consumers always lock minutes in the same order.
        Map<Instant, Totals> byMinute = new TreeMap<>();
        for (OrderEvent event : events) {
            // Removing the id also skips a repeat inside this batch.
            if (unseen.remove(event.eventId())) {
                byMinute.computeIfAbsent(event.at().truncatedTo(ChronoUnit.MINUTES), m -> new Totals()).add(event);
            }
        }
        byMinute.forEach(this::save);
    }

    /** @return the ids that had not been recorded before */
    private Set<UUID> record(List<OrderEvent> events) {
        return new HashSet<>(jdbc.query("""
                insert into processed_events (event_id)
                select distinct id from unnest(?::uuid[]) as id order by id
                on conflict do nothing returning event_id
                """, (rs, i) -> rs.getObject(1, UUID.class),
                (Object) events.stream().map(OrderEvent::eventId).toArray(UUID[]::new)));
    }

    private static final class Totals {
        private long placed;
        private long assigned;
        private long delivered;
        private long assignMillis;
        private long deliveryMillis;

        void add(OrderEvent event) {
            switch (event.type()) {
                case PLACED -> placed++;
                case ASSIGNED -> {
                    assigned++;
                    assignMillis += event.millisSincePlaced();
                }
                case DELIVERED -> {
                    delivered++;
                    deliveryMillis += event.millisSincePlaced();
                }
                default -> { }
            }
        }
    }

    private void save(Instant minute, Totals totals) {
        jdbc.update("""
                insert into minute_stats as s (minute, placed, assigned, delivered, assign_millis, delivery_millis)
                values (?, ?, ?, ?, ?, ?)
                on conflict (minute) do update set
                    placed = s.placed + excluded.placed,
                    assigned = s.assigned + excluded.assigned,
                    delivered = s.delivered + excluded.delivered,
                    assign_millis = s.assign_millis + excluded.assign_millis,
                    delivery_millis = s.delivery_millis + excluded.delivery_millis
                """, Timestamp.from(minute), totals.placed, totals.assigned, totals.delivered,
                totals.assignMillis, totals.deliveryMillis);
    }

    List<Minute> lastMinutes(int minutes) {
        return jdbc.query("""
                select minute, placed, assigned, delivered,
                       assign_millis / 1000.0 / nullif(assigned, 0) as assign_seconds,
                       delivery_millis / 1000.0 / nullif(delivered, 0) as delivery_seconds
                from minute_stats where minute > now() - make_interval(mins => ?) order by minute
                """,
                (rs, i) -> new Minute(rs.getTimestamp("minute").toInstant(),
                        rs.getLong("placed"), rs.getLong("assigned"), rs.getLong("delivered"),
                        nullable(rs.getBigDecimal("assign_seconds")), nullable(rs.getBigDecimal("delivery_seconds"))),
                minutes);
    }

    private static Double nullable(java.math.BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }
}
