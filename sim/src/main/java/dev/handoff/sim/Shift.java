package dev.handoff.sim;

import dev.handoff.engine.Costs;
import dev.handoff.engine.Matcher;
import dev.handoff.engine.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/**
 * Plays one shift in simulated time, with no server involved, to compare ways of matching. Couriers
 * always accept, travel at a constant speed and wait where their last delivery ended.
 */
final class Shift {

    static final double METRES_PER_SECOND = 5.5;
    static final double HANDOVER_SECONDS = 120;

    /** @param window seconds between rounds, or 0 to match whenever an order arrives or a courier frees up */
    record Policy(String name, Matcher matcher, double window) {
    }

    /** Orders per hour before, during and after a rush. */
    record Demand(String name, double usual, double rush, double rushStart, double rushEnd) {
        double rateAt(double seconds) {
            return seconds >= rushStart && seconds < rushEnd ? rush : usual;
        }
    }

    record Order(double placedAt, Point pickup, Point dropoff) {
    }

    record Result(double meanMinutes, double p95Minutes, double meanPickupMetres) {
    }

    private record Event(double at, int courier) {
        static final int ORDER = -1;
        static final int ROUND = -2;
    }

    private static final double LENGTH = 3 * 3600;
    private static final double WARM_UP = 1800;

    private Shift() {
    }

    /** The same seed gives every policy the same orders and starting positions. */
    static Result run(Policy policy, Demand demand, int courierCount, long seed) {
        RandomGenerator random = new SplittableRandom(seed);
        Point[] position = new Point[courierCount];
        Arrays.setAll(position, i -> City.anywhere(random));
        List<Order> orders = orders(demand, random);

        boolean[] idle = new boolean[courierCount];
        Arrays.fill(idle, true);
        List<Order> waiting = new ArrayList<>();
        PriorityQueue<Event> events = new PriorityQueue<>(
                Comparator.comparingDouble(Event::at).thenComparingInt(Event::courier));
        orders.forEach(o -> events.add(new Event(o.placedAt(), Event.ORDER)));
        if (policy.window() > 0) {
            events.add(new Event(policy.window(), Event.ROUND));
        }

        int nextOrder = 0;
        int delivered = 0;
        List<Double> minutes = new ArrayList<>();
        double pickupMetres = 0;
        while (delivered < orders.size()) {
            Event event = events.remove();
            double now = event.at();
            if (event.courier() == Event.ORDER) {
                waiting.add(orders.get(nextOrder++));
            } else if (event.courier() == Event.ROUND) {
                events.add(new Event(now + policy.window(), Event.ROUND));
            } else {
                idle[event.courier()] = true;
            }
            if (policy.window() > 0 && event.courier() != Event.ROUND) {
                continue;
            }

            int[] free = java.util.stream.IntStream.range(0, courierCount).filter(i -> idle[i]).toArray();
            if (waiting.isEmpty() || free.length == 0) {
                continue;
            }
            int[] match = policy.matcher().match(costs(waiting, free, position, now));
            List<Order> unmatched = new ArrayList<>();
            for (int i = 0; i < match.length; i++) {
                Order order = waiting.get(i);
                if (match[i] == Matcher.UNMATCHED) {
                    unmatched.add(order);
                    continue;
                }
                int courier = free[match[i]];
                double toPickup = position[courier].distanceTo(order.pickup());
                double doneAt = now + 2 * HANDOVER_SECONDS
                        + (toPickup + order.pickup().distanceTo(order.dropoff())) / METRES_PER_SECOND;
                idle[courier] = false;
                position[courier] = order.dropoff();
                events.add(new Event(doneAt, courier));
                delivered++;
                if (order.placedAt() >= WARM_UP) {
                    minutes.add((doneAt - order.placedAt()) / 60);
                    pickupMetres += toPickup;
                }
            }
            waiting = unmatched;
        }

        minutes.sort(null);
        return new Result(
                minutes.stream().mapToDouble(m -> m).average().orElseThrow(),
                minutes.get((int) Math.ceil(minutes.size() * 0.95) - 1),
                pickupMetres / minutes.size());
    }

    private static List<Order> orders(Demand demand, RandomGenerator random) {
        List<Order> orders = new ArrayList<>();
        double peak = Math.max(demand.usual(), demand.rush());
        double t = 0;
        while (true) {
            t += -Math.log(1 - random.nextDouble()) * 3600 / peak;
            if (t >= LENGTH) {
                return orders;
            }
            if (random.nextDouble() < demand.rateAt(t) / peak) {
                Point pickup = City.pickup(random);
                orders.add(new Order(t, pickup, City.dropoff(random, pickup)));
            }
        }
    }

    private static double[][] costs(List<Order> waiting, int[] free, Point[] position, double now) {
        double[][] cost = new double[waiting.size()][free.length];
        for (int o = 0; o < cost.length; o++) {
            Order order = waiting.get(o);
            for (int c = 0; c < free.length; c++) {
                cost[o][c] = Costs.of(position[free[c]], order.pickup(), now - order.placedAt());
            }
        }
        return cost;
    }
}
