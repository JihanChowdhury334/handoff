package dev.handoff.engine;

import java.util.Arrays;

/**
 * Matches as many orders as possible at the lowest total cost, using the Hungarian algorithm in its
 * shortest-augmenting-path form. Runs in O(n² m) for n = min(orders, couriers), m = max of the two.
 */
public final class OptimalMatcher implements Matcher {

    @Override
    public int[] match(double[][] cost) {
        int orders = cost.length;
        int[] result = new int[orders];
        Arrays.fill(result, UNMATCHED);
        if (orders == 0 || cost[0].length == 0) {
            return result;
        }
        int couriers = cost[0].length;
        boolean transposed = orders > couriers;
        int rows = Math.min(orders, couriers);
        int cols = Math.max(orders, couriers);

        double penalty = forbiddenPenalty(cost, rows);
        double[][] c = new double[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int col = 0; col < cols; col++) {
                double value = transposed ? cost[col][r] : cost[r][col];
                c[r][col] = value == FORBIDDEN ? penalty : value;
            }
        }

        int[] rowOfCol = solve(c, rows, cols);
        for (int col = 0; col < cols; col++) {
            if (rowOfCol[col] == UNMATCHED) {
                continue;
            }
            int order = transposed ? col : rowOfCol[col];
            int courier = transposed ? rowOfCol[col] : col;
            if (cost[order][courier] != FORBIDDEN) {
                result[order] = courier;
            }
        }
        return result;
    }

    /** Large enough that using one more forbidden pair always costs more than any allowed matching. */
    private static double forbiddenPenalty(double[][] cost, int rows) {
        double min = 0;
        double max = 0;
        for (double[] row : cost) {
            for (double value : row) {
                if (value != FORBIDDEN) {
                    min = Math.min(min, value);
                    max = Math.max(max, value);
                }
            }
        }
        return max + (max - min + 1) * (rows + 1);
    }

    /** Assigns every row a distinct column. Row and column 0 are sentinels, so indexes are shifted by one. */
    private static int[] solve(double[][] c, int rows, int cols) {
        double[] rowPotential = new double[rows + 1];
        double[] colPotential = new double[cols + 1];
        int[] matchedRow = new int[cols + 1];
        int[] previousCol = new int[cols + 1];

        for (int row = 1; row <= rows; row++) {
            matchedRow[0] = row;
            int col = 0;
            double[] slack = new double[cols + 1];
            Arrays.fill(slack, Double.POSITIVE_INFINITY);
            boolean[] visited = new boolean[cols + 1];

            // Grow a tree of cheapest alternating paths until it reaches a free column.
            do {
                visited[col] = true;
                int currentRow = matchedRow[col];
                int nextCol = 0;
                double delta = Double.POSITIVE_INFINITY;
                for (int j = 1; j <= cols; j++) {
                    if (visited[j]) {
                        continue;
                    }
                    double reduced = c[currentRow - 1][j - 1] - rowPotential[currentRow] - colPotential[j];
                    if (reduced < slack[j]) {
                        slack[j] = reduced;
                        previousCol[j] = col;
                    }
                    if (slack[j] < delta) {
                        delta = slack[j];
                        nextCol = j;
                    }
                }
                for (int j = 0; j <= cols; j++) {
                    if (visited[j]) {
                        rowPotential[matchedRow[j]] += delta;
                        colPotential[j] -= delta;
                    } else {
                        slack[j] -= delta;
                    }
                }
                col = nextCol;
            } while (matchedRow[col] != 0);

            // Flip the matches along the path back to the root.
            while (col != 0) {
                int previous = previousCol[col];
                matchedRow[col] = matchedRow[previous];
                col = previous;
            }
        }

        int[] rowOfCol = new int[cols];
        for (int j = 1; j <= cols; j++) {
            rowOfCol[j - 1] = matchedRow[j] == 0 ? UNMATCHED : matchedRow[j] - 1;
        }
        return rowOfCol;
    }
}
