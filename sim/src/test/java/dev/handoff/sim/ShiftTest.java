package dev.handoff.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.handoff.engine.GreedyMatcher;
import dev.handoff.engine.OptimalMatcher;
import org.junit.jupiter.api.Test;

class ShiftTest {

    private static final Shift.Demand QUIET = new Shift.Demand("quiet", 60, 60, 0, 0);
    private static final Shift.Policy GREEDY = new Shift.Policy("greedy", new GreedyMatcher(), 0);

    @Test
    void theSameSeedGivesTheSameShift() {
        assertThat(Shift.run(GREEDY, QUIET, 30, 5)).isEqualTo(Shift.run(GREEDY, QUIET, 30, 5));
        assertThat(Shift.run(GREEDY, QUIET, 30, 5)).isNotEqualTo(Shift.run(GREEDY, QUIET, 30, 6));
    }

    /** With couriers to spare there is only ever one order to match, so both algorithms agree. */
    @Test
    void policiesAgreeWhenThereIsNothingToOptimise() {
        var optimal = new Shift.Policy("optimal", new OptimalMatcher(), 0);
        assertThat(Shift.run(optimal, QUIET, 200, 5)).isEqualTo(Shift.run(GREEDY, QUIET, 200, 5));
    }

    @Test
    void aDeliveryTakesAtLeastItsHandoverTime() {
        assertThat(Shift.run(GREEDY, QUIET, 30, 5).meanMinutes()).isGreaterThan(2 * Shift.HANDOVER_SECONDS / 60);
    }
}
