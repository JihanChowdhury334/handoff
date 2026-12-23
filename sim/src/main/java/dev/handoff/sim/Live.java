package dev.handoff.sim;

import dev.handoff.engine.Point;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Drives running servers over HTTP, with one virtual thread per courier and one per order placed. */
final class Live {

    /** @param speed how many times faster than real life couriers move */
    record Options(List<String> servers, int couriers, double ordersPerMinute, Duration duration,
                   Duration heartbeat, double speed, double declineRate, long seed) {
    }

    private final Options options;
    private final Client client;
    private final Latencies placing = new Latencies();
    private final Latencies heartbeats = new Latencies();
    /** Orders the server confirmed, and who says they delivered each. */
    private final Set<UUID> placed = ConcurrentHashMap.newKeySet();
    private final Map<UUID, UUID> delivered = new ConcurrentHashMap<>();
    private final AtomicInteger deliveredTwice = new AtomicInteger();
    private final AtomicInteger failures = new AtomicInteger();
    private volatile boolean running = true;

    Live(Options options) {
        this.options = options;
        this.client = new Client(options.servers());
    }

    /** @return whether every confirmed order was delivered exactly once */
    boolean run() throws InterruptedException {
        long startedAt = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < options.couriers(); i++) {
                int number = i;
                pool.submit(() -> guarded(() -> courier(number)));
            }
            placeOrders(pool);
            System.out.printf("Placed %,d orders in %d s. Waiting for the last deliveries.%n",
                    placed.size(), seconds(startedAt));
            long deadline = System.nanoTime() + Duration.ofMinutes(5).toNanos();
            while (!delivered.keySet().containsAll(placed) && System.nanoTime() < deadline) {
                Thread.sleep(200);
            }
            running = false;
        }

        long missing = placed.stream().filter(id -> !delivered.containsKey(id)).count();
        System.out.printf("""
                Orders confirmed: %,d
                Delivered:        %,d
                Never delivered:  %,d
                Delivered twice:  %,d
                Client failures:  %,d
                Retried requests: %,d
                Placing orders:   %s
                Heartbeats:       %s
                Total time:       %d s
                """, placed.size(), delivered.size(), missing, deliveredTwice.get(), failures.get(),
                client.retries.get(), placing.summary(), heartbeats.summary(), seconds(startedAt));
        return missing == 0 && deliveredTwice.get() == 0 && failures.get() == 0;
    }

    /**
     * Orders are due on a fixed timetable whether or not earlier ones have finished, and each is timed
     * from when it was due. A slow server therefore shows up as latency instead of as fewer orders.
     */
    private void placeOrders(ExecutorService pool) throws InterruptedException {
        RandomGenerator random = new SplittableRandom(options.seed());
        String batch = UUID.randomUUID().toString();
        double gapNanos = 60e9 / options.ordersPerMinute();
        long start = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        long total = (long) (options.duration().toNanos() / gapNanos);
        var remaining = new AtomicInteger((int) Math.min(total, Integer.MAX_VALUE));
        for (long i = 0; i < total; i++) {
            long dueAt = start + (long) (i * gapNanos);
            long wait = dueAt - System.nanoTime();
            if (wait > 0) {
                Thread.sleep(Duration.ofNanos(wait));
            }
            String key = batch + "-" + i;
            Point pickup = City.pickup(random);
            Point dropoff = City.dropoff(random, pickup);
            pool.submit(() -> {
                guarded(() -> {
                    UUID id = client.placeOrder(key, pickup, dropoff);
                    placing.add(System.nanoTime() - dueAt);
                    placed.add(id);
                });
                remaining.decrementAndGet();
            });
        }
        while (remaining.get() > 0) {
            Thread.sleep(50);
        }
    }

    private void courier(int number) throws InterruptedException {
        RandomGenerator random = new SplittableRandom(options.seed() * 31 + number);
        Point position = City.anywhere(random);
        UUID id = client.signUp("Courier " + (number + 1), position);
        long interval = options.heartbeat().toNanos();
        double stride = Shift.METRES_PER_SECOND * options.speed() * interval / 1e9;
        long nextBeat = System.nanoTime() + (long) (random.nextDouble() * interval);
        while (running) {
            Thread.sleep(Duration.ofNanos(Math.max(0, nextBeat - System.nanoTime())));
            long sentAt = System.nanoTime();
            nextBeat = Math.max(nextBeat + interval, sentAt);
            Client.Heartbeat reply = client.heartbeat(id, position);
            heartbeats.add(System.nanoTime() - sentAt);
            if (reply.task() != null) {
                position = advance(id, position, reply.task(), stride, random);
            }
        }
    }

    private Point advance(UUID courier, Point position, Client.Task task, double stride, RandomGenerator random)
            throws InterruptedException {
        switch (task.orderStatus()) {
            case "OFFERED" -> {
                String answer = random.nextDouble() < options.declineRate() ? "decline" : "accept";
                client.act("/offers/" + task.offerId() + "/" + answer, courier);
                return position;
            }
            case "ASSIGNED" -> {
                Point moved = position.stepToward(task.pickup(), stride);
                if (moved.equals(task.pickup())) {
                    client.act("/orders/" + task.orderId() + "/pickup", courier);
                }
                return moved;
            }
            case "PICKED_UP" -> {
                Point moved = position.stepToward(task.dropoff(), stride);
                if (moved.equals(task.dropoff()) && client.act("/orders/" + task.orderId() + "/deliver", courier)
                        && delivered.put(task.orderId(), courier) != null) {
                    deliveredTwice.incrementAndGet();
                }
                return moved;
            }
            default -> {
                return position;
            }
        }
    }

    private interface Step {
        void run() throws InterruptedException;
    }

    private void guarded(Step step) {
        try {
            step.run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            if (failures.incrementAndGet() <= 5) {
                System.err.println("Failed: " + e.getMessage());
            }
        }
    }

    private static long seconds(long since) {
        return Duration.ofNanos(System.nanoTime() - since).toSeconds();
    }
}
