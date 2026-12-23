package dev.handoff.server;

import java.time.Instant;
import java.util.UUID;

/** Something that happened to an order. Published to Kafka, keyed by order so its events stay in sequence. */
public record OrderEvent(
        UUID eventId,
        UUID orderId,
        Type type,
        UUID courierId,
        Instant at,
        long millisSincePlaced) {

    public static final String TOPIC = "order-events";

    public enum Type { PLACED, OFFERED, DECLINED, EXPIRED, ABANDONED, ASSIGNED, PICKED_UP, DELIVERED }
}
