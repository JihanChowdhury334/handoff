package dev.handoff.server;

import static org.awaitility.Awaitility.await;

import dev.handoff.engine.Point;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs against real Postgres and Kafka. Rounds are run by hand, so tests control the timing. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"handoff.schedule-enabled=false", "spring.datasource.hikari.maximum-pool-size=40"})
abstract class IntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired OrderService orders;
    @Autowired CourierService couriers;
    @Autowired Dispatcher dispatcher;

    @BeforeEach
    void emptyDatabase() {
        // Events still on their way through Kafka would otherwise be counted in the next test.
        await().atMost(Duration.ofSeconds(20)).until(
                () -> count("processed_events", "true") == count("outbox", "true"));
        jdbc.execute("truncate couriers, courier_locations, orders, offers, outbox, processed_events, minute_stats");
    }

    UUID courierAt(double x, double y) {
        return couriers.signUp("Test", new Point(x, y)).id();
    }

    UUID orderAt(double x, double y) {
        return orders.place(UUID.randomUUID().toString(), new Point(x, y), new Point(5_000, 5_000)).order().id();
    }

    CourierService.Task taskOf(UUID courierId) {
        return couriers.heartbeat(courierId, new Point(0, 0)).task();
    }

    int count(String table, String where) {
        return jdbc.queryForObject("select count(*) from " + table + " where " + where, Integer.class);
    }

    /** Starts every task at the same moment and returns their results, with exceptions as values. */
    static List<Object> race(List<Callable<Object>> tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.size());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
