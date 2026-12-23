package dev.handoff.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves committed events from the outbox table to Kafka.
 *
 * <p>A row is marked published only after Kafka confirms it. A crash in between sends the event again,
 * so delivery is at least once and consumers must ignore repeats.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 500;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;

    OutboxRelay(JdbcTemplate jdbc, TransactionTemplate tx, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.kafka = kafka;
    }

    private record Row(long id, UUID orderId, String payload) {
    }

    /** Runs at a fixed rate because fixed-delay tasks share one thread, and this can block while Kafka is down. */
    @Scheduled(fixedRate = 250)
    void relay() {
        try {
            while (Boolean.TRUE.equals(tx.execute(status -> relayBatch()))) {
                // A full batch means there is probably more waiting.
            }
        } catch (RuntimeException e) {
            log.warn("Could not relay events; they stay in the outbox for the next attempt", e);
        }
    }

    private boolean relayBatch() {
        // One relay at a time: two could send events for the same order out of sequence.
        if (!Locks.tryLock(jdbc, Locks.RELAY)) {
            return false;
        }
        List<Row> rows = jdbc.query(
                "select id, order_id, payload from outbox where published_at is null order by id limit " + BATCH,
                (rs, i) -> new Row(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3)));
        if (rows.isEmpty()) {
            return false;
        }
        List<CompletableFuture<?>> sends = new ArrayList<>(rows.size());
        for (Row row : rows) {
            CompletableFuture<?> send = kafka.send(OrderEvent.TOPIC, row.orderId().toString(), row.payload());
            sends.add(send);
            if (send.isCompletedExceptionally()) {
                break; // Kafka is unreachable. Trying the rest would wait out the same timeout each time.
            }
        }
        CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).join();
        jdbc.update("update outbox set published_at = now() where id = any (?)",
                (Object) rows.stream().map(Row::id).toArray(Long[]::new));
        return rows.size() == BATCH;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void purge() {
        jdbc.update("delete from outbox where published_at < now() - interval '1 hour'");
        // Kept far longer than Kafka could plausibly take to redeliver.
        jdbc.update("delete from processed_events where processed_at < now() - interval '7 days'");
    }
}
