package dev.handoff.engine;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PointTest {

    @Test
    void stepsAlongTheGridAndStopsAtTheTarget() {
        Point target = new Point(30, -40);
        Point p = new Point(0, 0);
        p = p.stepToward(target, 50);
        assertThat(p).isEqualTo(new Point(30, -20));
        assertThat(p.stepToward(target, 500)).isEqualTo(target);
        assertThat(new Point(0, 0).distanceTo(target)).isEqualTo(70);
    }
}
