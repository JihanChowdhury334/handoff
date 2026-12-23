package dev.handoff.sim;

import dev.handoff.engine.CheapestPairMatcher;
import dev.handoff.engine.GreedyMatcher;
import dev.handoff.engine.OptimalMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;
import java.util.stream.LongStream;

/** Compares matching policies on the same simulated shifts. */
final class Compare {

    private static final int COURIERS = 100;

    private static final List<Shift.Demand> DEMANDS = List.of(
            new Shift.Demand("Quiet", 200, 200, 0, 0),
            new Shift.Demand("Busy", 340, 340, 0, 0),
            new Shift.Demand("Dinner rush", 260, 560, 3600, 6300));

    private static final List<Shift.Policy> POLICIES = List.of(
            new Shift.Policy("Oldest order first, 1 s rounds", new GreedyMatcher(), 1),
            new Shift.Policy("Cheapest pair first, 1 s rounds", new CheapestPairMatcher(), 1),
            new Shift.Policy("Optimal, 1 s rounds", new OptimalMatcher(), 1),
            new Shift.Policy("Optimal, 10 s rounds", new OptimalMatcher(), 10),
            new Shift.Policy("Optimal, 30 s rounds", new OptimalMatcher(), 30),
            new Shift.Policy("Optimal, 60 s rounds", new OptimalMatcher(), 60));

    private Compare() {
    }

    static void run(int shifts) {
        System.out.printf("%d simulated shifts per row, %d couriers. +/- is a 95%% confidence interval on the "
                + "paired difference from the first policy.%n%n", shifts, COURIERS);
        for (Shift.Demand demand : DEMANDS) {
            System.out.printf("%s%n%n| Matching | Mean delivery (min) | Change | p95 (min) | Travel to pickup (m) |%n"
                    + "|---|---|---|---|---|%n", demand.name());
            List<Shift.Result> baseline = null;
            for (Shift.Policy policy : POLICIES) {
                List<Shift.Result> results = LongStream.range(0, shifts).parallel()
                        .mapToObj(seed -> Shift.run(policy, demand, COURIERS, seed)).toList();
                if (baseline == null) {
                    baseline = results;
                }
                System.out.printf("| %s | %.2f | %s | %.2f | %.0f |%n", policy.name(),
                        mean(results, Shift.Result::meanMinutes), difference(results, baseline),
                        mean(results, Shift.Result::p95Minutes), mean(results, Shift.Result::meanPickupMetres));
            }
            System.out.println();
        }
    }

    private static double mean(List<Shift.Result> results, ToDoubleFunction<Shift.Result> field) {
        return results.stream().mapToDouble(field).average().orElseThrow();
    }

    private static String difference(List<Shift.Result> results, List<Shift.Result> baseline) {
        if (results == baseline) {
            return "";
        }
        List<Double> differences = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            differences.add(results.get(i).meanMinutes() - baseline.get(i).meanMinutes());
        }
        double mean = differences.stream().mapToDouble(d -> d).average().orElseThrow();
        double variance = differences.stream().mapToDouble(d -> (d - mean) * (d - mean)).sum() / (differences.size() - 1);
        double margin = 1.96 * Math.sqrt(variance / differences.size());
        return "%+.2f +/- %.2f".formatted(mean, margin);
    }
}
