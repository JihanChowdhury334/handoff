package dev.handoff.sim;

import dev.handoff.engine.Point;
import java.util.random.RandomGenerator;

/** Where orders come from. Made up, but shaped like a city: most restaurants sit in a few busy areas. */
final class City {

    static final double SIZE = 10_000;
    private static final Point[] BUSY_AREAS = {
        new Point(5_000, 5_200), new Point(3_000, 6_800), new Point(7_200, 3_400), new Point(6_600, 7_600)
    };
    private static final double AREA_SPREAD = 700;
    private static final double MAX_DROPOFF_OFFSET = 2_500;

    private City() {
    }

    static Point anywhere(RandomGenerator random) {
        return new Point(random.nextDouble() * SIZE, random.nextDouble() * SIZE);
    }

    /** Four in five orders come from a busy area. */
    static Point pickup(RandomGenerator random) {
        if (random.nextInt(5) == 0) {
            return anywhere(random);
        }
        Point centre = BUSY_AREAS[random.nextInt(BUSY_AREAS.length)];
        return new Point(clamp(centre.x() + random.nextGaussian() * AREA_SPREAD),
                clamp(centre.y() + random.nextGaussian() * AREA_SPREAD));
    }

    static Point dropoff(RandomGenerator random, Point pickup) {
        return new Point(
                clamp(pickup.x() + (random.nextDouble() * 2 - 1) * MAX_DROPOFF_OFFSET),
                clamp(pickup.y() + (random.nextDouble() * 2 - 1) * MAX_DROPOFF_OFFSET));
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(SIZE, value));
    }
}
