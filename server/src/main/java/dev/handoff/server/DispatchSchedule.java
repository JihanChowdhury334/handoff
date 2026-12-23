package dev.handoff.server;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every server runs this. The locks inside each step decide which one does the work. */
@Component
@ConditionalOnProperty(name = "handoff.schedule-enabled", matchIfMissing = true)
class DispatchSchedule {

    private final Dispatcher dispatcher;
    private final Timer rounds;
    private final Counter offers;

    DispatchSchedule(Dispatcher dispatcher, MeterRegistry metrics) {
        this.dispatcher = dispatcher;
        this.rounds = Timer.builder("handoff.dispatch.round").publishPercentileHistogram().register(metrics);
        this.offers = metrics.counter("handoff.offers.made");
    }

    @Scheduled(fixedRateString = "${handoff.round-interval}")
    void round() {
        offers.increment(rounds.record(dispatcher::runRound));
    }

    @Scheduled(fixedRate = 1000)
    void release() {
        dispatcher.expireOffers();
        dispatcher.releaseAbandoned();
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void purge() {
        dispatcher.purgeDelivered();
    }
}
