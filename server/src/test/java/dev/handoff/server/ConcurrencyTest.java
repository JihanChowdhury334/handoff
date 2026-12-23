package dev.handoff.server;

import static org.assertj.core.api.Assertions.assertThat;

import dev.handoff.engine.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ConcurrencyTest extends IntegrationTest {

    /** Calls offerRound directly, skipping the lock that normally allows one round at a time. */
    @RepeatedTest(10)
    void simultaneousRoundsNeverDoubleBook() throws Exception {
        for (int i = 0; i < 60; i++) {
            courierAt(i * 100, i * 50);
            orderAt(6_000 - i * 100, i * 70);
        }
        List<Object> results = race(Collections.nCopies(12, () -> dispatcher.offerRound()));

        assertThat(results).allMatch(r -> r instanceof Integer, "no round failed");
        int offered = results.stream().mapToInt(r -> (Integer) r).sum();
        assertThat(offered).isPositive();
        assertThat(count("offers", "true")).isEqualTo(offered);
        assertThat(count("orders", "status = 'OFFERED'")).isEqualTo(offered);
        assertThat(count("couriers", "status = 'OFFERED'")).isEqualTo(offered);

        // Whatever the losing rounds skipped is picked up next time.
        dispatcher.offerRound();
        assertThat(count("orders", "status = 'OFFERED'")).isEqualTo(60);
    }

    @RepeatedTest(10)
    void anOfferIsEitherAcceptedOrExpiredNeverBoth() throws Exception {
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            courierAt(i * 100, 0);
            orderAt(i * 100, 10);
        }
        dispatcher.runRound();
        // Everything expires a few milliseconds from now, in the middle of the race.
        jdbc.update("update offers set expires_at = clock_timestamp() + random() * interval '30 milliseconds'");
        jdbc.query("select id, courier_id from offers", rs -> {
            UUID offer = rs.getObject(1, UUID.class);
            UUID courier = rs.getObject(2, UUID.class);
            tasks.add(() -> {
                couriers.accept(offer, courier);
                return "accepted";
            });
        });
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> {
                for (int n = 0; n < 10; n++) {
                    dispatcher.expireOffers();
                    Thread.sleep(4);
                }
                return "swept";
            });
        }
        List<Object> results = race(tasks);
        dispatcher.expireOffers();

        int accepted = Collections.frequency(results, "accepted");
        assertThat(results).allMatch(r -> r instanceof String || r instanceof ResponseStatusException);
        assertThat(count("offers", "status = 'ACCEPTED'")).isEqualTo(accepted);
        assertThat(count("offers", "status = 'EXPIRED'")).isEqualTo(20 - accepted);
        assertThat(count("orders", "status = 'ASSIGNED'")).isEqualTo(accepted);
        assertThat(count("orders", "status = 'WAITING'")).isEqualTo(20 - accepted);
        assertThat(count("couriers", "status = 'BUSY'")).isEqualTo(accepted);
        assertThat(count("couriers", "status = 'IDLE'")).isEqualTo(20 - accepted);
    }

    @Test
    void retriesWithOneKeyPlaceOneOrder() throws Exception {
        List<Object> results = race(Collections.nCopies(30,
                () -> orders.place("same-key", new Point(1, 1), new Point(2, 2))));

        assertThat(results).allMatch(r -> r instanceof OrderService.Placed);
        assertThat(results.stream().filter(r -> ((OrderService.Placed) r).created())).hasSize(1);
        assertThat(results.stream().map(r -> ((OrderService.Placed) r).order().id()).distinct()).hasSize(1);
        assertThat(count("orders", "true")).isEqualTo(1);
        assertThat(count("outbox", "true")).isEqualTo(1);
    }
}
