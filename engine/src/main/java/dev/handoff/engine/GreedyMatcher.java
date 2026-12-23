package dev.handoff.engine;

import java.util.Arrays;

/** Oldest order first, each taking the nearest courier still free. */
public final class GreedyMatcher implements Matcher {

    @Override
    public int[] match(double[][] cost) {
        int[] result = new int[cost.length];
        Arrays.fill(result, UNMATCHED);
        if (cost.length == 0) {
            return result;
        }
        boolean[] taken = new boolean[cost[0].length];
        for (int order = 0; order < cost.length; order++) {
            int best = UNMATCHED;
            for (int courier = 0; courier < taken.length; courier++) {
                double c = cost[order][courier];
                if (!taken[courier] && c != FORBIDDEN && (best == UNMATCHED || c < cost[order][best])) {
                    best = courier;
                }
            }
            if (best != UNMATCHED) {
                taken[best] = true;
                result[order] = best;
            }
        }
        return result;
    }
}
