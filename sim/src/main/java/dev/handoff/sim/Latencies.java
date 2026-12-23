package dev.handoff.sim;

import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Collects request times and reports percentiles. */
final class Latencies {

    private final ConcurrentLinkedQueue<Long> nanos = new ConcurrentLinkedQueue<>();

    void add(long value) {
        nanos.add(value);
    }

    String summary() {
        long[] sorted = nanos.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(sorted);
        if (sorted.length == 0) {
            return "none";
        }
        return "%,d requests, p50 %.1f ms, p95 %.1f ms, p99 %.1f ms, max %.1f ms".formatted(sorted.length,
                at(sorted, 0.50), at(sorted, 0.95), at(sorted, 0.99), at(sorted, 1.0));
    }

    private static double at(long[] sorted, double quantile) {
        return sorted[Math.max(0, (int) Math.ceil(sorted.length * quantile) - 1)] / 1e6;
    }
}
