package dev.handoff.engine;

/** A position in metres from the city's south-west corner. */
public record Point(double x, double y) {

    /** Couriers follow a street grid, so distance is measured along the axes. */
    public double distanceTo(Point other) {
        return Math.abs(x - other.x) + Math.abs(y - other.y);
    }

    /** The position after travelling at most {@code metres} toward {@code target}, x first. */
    public Point stepToward(Point target, double metres) {
        double dx = target.x - x;
        double alongX = Math.min(Math.abs(dx), metres);
        double dy = target.y - y;
        double alongY = Math.min(Math.abs(dy), metres - alongX);
        return new Point(
                alongX == Math.abs(dx) ? target.x : x + Math.signum(dx) * alongX,
                alongY == Math.abs(dy) ? target.y : y + Math.signum(dy) * alongY);
    }
}
