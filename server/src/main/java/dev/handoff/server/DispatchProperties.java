package dev.handoff.server;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("handoff")
public record DispatchProperties(
        MatcherKind matcher,
        Duration roundInterval,
        Duration offerTtl,
        Duration staleAfter,
        Duration abandonAfter,
        int maxOrdersPerRound,
        Duration keepDeliveredFor) {

    public enum MatcherKind { OPTIMAL, CHEAPEST_PAIR, GREEDY }
}
