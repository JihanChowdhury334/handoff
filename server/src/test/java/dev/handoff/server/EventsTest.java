package dev.handoff.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

class EventsTest extends IntegrationTest {

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired StatsProjection stats;

    @Test
    void eventsReachTheStatsOnceEvenWhenKafkaDeliversThemTwice() {
        for (int i = 0; i < 25; i++) {
            orderAt(i, i);
        }
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(placed()).isEqualTo(25));
        assertThat(count("outbox", "published_at is null")).isZero();

        // Send every event again, as a relay that crashed before marking them published would.
        List<String> payloads = jdbc.queryForList("select payload from outbox order by id", String.class);
        payloads.forEach(p -> kafka.send(OrderEvent.TOPIC, "replay", p));
        orderAt(1, 1);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(placed()).isEqualTo(26));
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> placed() == 26);
    }

    private long placed() {
        return stats.lastMinutes(5).stream().mapToLong(StatsProjection.Minute::placed).sum();
    }
}
