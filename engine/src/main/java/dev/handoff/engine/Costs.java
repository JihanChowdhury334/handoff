package dev.handoff.engine;

/** The cost of sending a courier to an order. */
public final class Costs {

    /**
     * How many metres of extra travel one second of waiting is worth. It only matters when orders
     * outnumber couriers: then older orders win, so a far-away order cannot wait forever.
     */
    public static final double METRES_PER_SECOND_WAITED = 2.0;

    private Costs() {
    }

    public static double of(Point courier, Point pickup, double secondsWaited) {
        return courier.distanceTo(pickup) - METRES_PER_SECOND_WAITED * secondsWaited;
    }
}
