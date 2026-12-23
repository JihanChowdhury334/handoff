package dev.handoff.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MatcherTest {

    private static final double X = Matcher.FORBIDDEN;
    private final Matcher optimal = new OptimalMatcher();
    private final Matcher greedy = new GreedyMatcher();
    private final Matcher cheapestPair = new CheapestPairMatcher();

    @Test
    void optimalGivesUpTheNearestCourierWhenThatShortensTheTotal() {
        double[][] cost = {{1, 2}, {1, 100}};
        assertThat(greedy.match(cost)).containsExactly(0, 1);
        assertThat(optimal.match(cost)).containsExactly(1, 0);
    }

    @Test
    void cheapestPairIgnoresTheOrderOrdersArrivedIn() {
        double[][] cost = {{10, 50}, {1, 60}};
        assertThat(greedy.match(cost)).containsExactly(0, 1);
        assertThat(cheapestPair.match(cost)).containsExactly(1, 0);
    }

    @Test
    void handlesEmptyInput() {
        for (Matcher m : new Matcher[] {optimal, greedy, cheapestPair}) {
            assertThat(m.match(new double[0][0])).isEmpty();
            assertThat(m.match(new double[2][0])).containsExactly(-1, -1);
        }
    }

    @Test
    void neverUsesAForbiddenPair() {
        double[][] cost = {{X, X}, {5, X}};
        assertThat(optimal.match(cost)).containsExactly(-1, 0);
        assertThat(greedy.match(cost)).containsExactly(-1, 0);
        assertThat(cheapestPair.match(cost)).containsExactly(-1, 0);
    }

    @Test
    void optimalPrefersMatchingMoreOrdersOverACheaperPair() {
        double[][] cost = {{1, 900}, {1000, X}};
        assertThat(optimal.match(cost)).containsExactly(1, 0);
    }

    /** Checks the algorithm against every possible matching on small random boards. */
    @Test
    void optimalAgreesWithBruteForce() {
        Random random = new Random(7);
        for (int trial = 0; trial < 5_000; trial++) {
            double[][] cost = randomCost(random, 1 + random.nextInt(5), 1 + random.nextInt(5));
            int[] result = optimal.match(cost);
            Score actual = score(cost, result);
            Score best = bruteForce(cost, 0, new boolean[cost[0].length]);
            assertThat(actual.matched).as("trial %d", trial).isEqualTo(best.matched);
            assertThat(actual.total).as("trial %d", trial).isCloseTo(best.total, org.assertj.core.data.Offset.offset(1e-6));
        }
    }

    @Test
    void noCourierIsMatchedTwiceOnLargeBoards() {
        Random random = new Random(11);
        for (int trial = 0; trial < 50; trial++) {
            double[][] cost = randomCost(random, 1 + random.nextInt(80), 1 + random.nextInt(80));
            score(cost, optimal.match(cost));
            score(cost, greedy.match(cost));
            score(cost, cheapestPair.match(cost));
        }
    }

    private static double[][] randomCost(Random random, int orders, int couriers) {
        double[][] cost = new double[orders][couriers];
        for (double[] row : cost) {
            for (int i = 0; i < row.length; i++) {
                row[i] = random.nextInt(5) == 0 ? X : random.nextInt(2_000) - 500;
            }
        }
        return cost;
    }

    private record Score(int matched, double total) {
        boolean betterThan(Score other) {
            return matched > other.matched || (matched == other.matched && total < other.total);
        }
    }

    private static Score score(double[][] cost, int[] result) {
        Set<Integer> used = new HashSet<>();
        double total = 0;
        for (int i = 0; i < result.length; i++) {
            if (result[i] >= 0) {
                assertThat(used.add(result[i])).as("courier used twice").isTrue();
                assertThat(cost[i][result[i]]).isNotEqualTo(X);
                total += cost[i][result[i]];
            }
        }
        return new Score(used.size(), total);
    }

    private static Score bruteForce(double[][] cost, int order, boolean[] used) {
        if (order == cost.length) {
            return new Score(0, 0);
        }
        Score best = bruteForce(cost, order + 1, used);
        for (int c = 0; c < used.length; c++) {
            if (!used[c] && cost[order][c] != X) {
                used[c] = true;
                Score rest = bruteForce(cost, order + 1, used);
                used[c] = false;
                Score candidate = new Score(rest.matched + 1, rest.total + cost[order][c]);
                if (candidate.betterThan(best)) {
                    best = candidate;
                }
            }
        }
        return best;
    }
}
