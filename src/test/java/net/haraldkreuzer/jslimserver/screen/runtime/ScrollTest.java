package net.haraldkreuzer.jslimserver.screen.runtime;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Perl: Slim::Buttons::Common scroll_dynamic. The expected positions come from a separate transcription of the Perl
 * code (a remote repeats about ten times a second).
 */
class ScrollTest {

    private final IrState ir = new IrState();
    private final Scroll scroll = new Scroll();

    /** The button held for this many seconds (0: a new press) */
    private void held(double seconds) {
        ir.setStartHold(100);
        ir.setLastTime(100 + seconds);
    }

    private int scroll(int direction, int length, int position, double heldFor) {
        held(heldFor);
        return scroll.scroll(direction, length, position, ir);
    }

    @Test
    void aPressMovesByOneAndWrapsAtTheEnds() {
        assertThat(scroll(1, 10, 3, 0)).isEqualTo(4);
        assertThat(scroll(1, 10, 9, 0)).isEqualTo(0);
        assertThat(scroll(-1, 10, 0, 0)).isEqualTo(9);
        assertThat(scroll(-1, 10, 5, 0)).isEqualTo(4);
    }

    @Test
    void holdingWaitsBeforeItScrolls() {
        assertThat(scroll(1, 100, 0, 0)).isEqualTo(1);
        assertThat(scroll(1, 100, 1, 0.2)).isEqualTo(1);
        assertThat(scroll(1, 100, 1, 0.4)).isEqualTo(2);
    }

    /** Holding down for 15 s on a long list: slow at first, then ever faster */
    @Test
    void holdingAccelerates() {
        Map<Integer, Integer> after = hold(1000);
        assertThat(after).containsEntry(1, 3).containsEntry(5, 16).containsEntry(10, 84).containsEntry(15, 452);
    }

    @Test
    void holdingStopsAtTheEnd() {
        assertThat(hold(50)).containsEntry(9, 49).containsEntry(15, 49);
    }

    /** The positions after each full second of holding down, ten repeats a second */
    private Map<Integer, Integer> hold(int length) {
        Map<Integer, Integer> after = new LinkedHashMap<>();
        int position = scroll(1, length, 0, 0);
        for (int i = 1; i <= 150; i++) {
            position = scroll(1, length, position, i / 10.0);
            if (i % 10 == 0) after.put(i / 10, position);
        }
        return after;
    }

    @Test
    void theKnobStepsByOneWhenItStarts_andByAtMostOnePercentWhenItSpins() {
        ir.setKnob(new IrState.Knob(true, 0, 0, 1.0, 1.0, 3.0));
        assertThat(scroll.scroll(1, 1000, 10, ir)).isEqualTo(11);

        // spinning fast: the step is capped at 1 % of the list
        int position = 11;
        for (int i = 0; i < 20; i++) {
            ir.setKnob(new IrState.Knob(true, 50, 0, 1.0 + i * 0.02, 1.0, 0.02));
            position = scroll.scroll(1, 1000, position, ir);
        }
        assertThat(position).isGreaterThan(31).isLessThanOrEqualTo(11 + 20 * 10);
    }

    @Test
    void theKnobRollsOverOnlyAfterTurningAgainstTheEndForAWhile() {
        ir.setKnob(new IrState.Knob(true, 0, 0, 1.0, 1.0, 3.0));
        scroll.scroll(1, 10, 8, ir);
        ir.setKnob(new IrState.Knob(true, 50, 0, 1.0, 1.0, 0.02));
        assertThat(scroll.scroll(1, 10, 9, ir)).isEqualTo(9);
        ir.setKnob(new IrState.Knob(true, 50, 0, 1.5, 1.0, 0.02));
        assertThat(scroll.scroll(1, 10, 9, ir)).isEqualTo(9);
        ir.setKnob(new IrState.Knob(true, 50, 0, 2.0, 1.5, 0.02));
        assertThat(scroll.scroll(1, 10, 9, ir)).isEqualTo(0);
    }
}
