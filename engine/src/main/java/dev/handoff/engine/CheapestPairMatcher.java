package dev.handoff.engine;

import java.util.Arrays;

/** Repeatedly takes the cheapest order-courier pair left. Simpler than {@link OptimalMatcher}, but short-sighted. */
public final class CheapestPairMatcher implements Matcher {

    @Override
    public int[] match(double[][] cost) {
        int[] result = new int[cost.length];
        Arrays.fill(result, UNMATCHED);
        if (cost.length == 0) {
            return result;
        }
        boolean[] taken = new boolean[cost[0].length];
        while (true) {
            int bestOrder = UNMATCHED;
            int bestCourier = UNMATCHED;
            double best = FORBIDDEN;
            for (int order = 0; order < cost.length; order++) {
                if (result[order] != UNMATCHED) {
                    continue;
                }
                for (int courier = 0; courier < taken.length; courier++) {
                    if (!taken[courier] && cost[order][courier] < best) {
                        best = cost[order][courier];
                        bestOrder = order;
                        bestCourier = courier;
                    }
                }
            }
            if (bestOrder == UNMATCHED) {
                return result;
            }
            result[bestOrder] = bestCourier;
            taken[bestCourier] = true;
        }
    }
}
