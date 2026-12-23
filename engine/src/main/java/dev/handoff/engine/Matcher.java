package dev.handoff.engine;

/** Decides which courier each waiting order is offered to. */
public interface Matcher {

    /** Marks a pair that must not be matched. */
    double FORBIDDEN = Double.POSITIVE_INFINITY;

    /** The value returned for an order that gets no courier this round. */
    int UNMATCHED = -1;

    /**
     * @param cost cost[order][courier], or {@link #FORBIDDEN}. Orders are listed oldest first.
     * @return the courier index for each order, or {@link #UNMATCHED}. No courier appears twice.
     */
    int[] match(double[][] cost);
}
