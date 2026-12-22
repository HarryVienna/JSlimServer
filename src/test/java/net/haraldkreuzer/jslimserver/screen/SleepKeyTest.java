package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The sleep key goes to the next sleep time (Perl: Buttons::Common 'sleep'). */
class SleepKeyTest {

    @Test
    void withoutASongThePressesGoThroughTheDefaultsAndOff() {
        assertThat(CommonFunctions.nextSleepMinutes(0, 0)).isEqualTo(15);
        assertThat(CommonFunctions.nextSleepMinutes(15, 0)).isEqualTo(30);
        assertThat(CommonFunctions.nextSleepMinutes(45, 0)).isEqualTo(60);
        assertThat(CommonFunctions.nextSleepMinutes(60, 0)).isEqualTo(90);
        assertThat(CommonFunctions.nextSleepMinutes(90, 0)).isZero();
    }

    @Test
    void theEndOfThePlayingSongIsOneMoreChoice() {
        // 20 minutes left: between 15 and 30
        assertThat(CommonFunctions.nextSleepMinutes(0, 20)).isEqualTo(15);
        assertThat(CommonFunctions.nextSleepMinutes(15, 20)).isEqualTo(20);
        assertThat(CommonFunctions.nextSleepMinutes(20, 20)).isEqualTo(30);
        // close to a default: it replaces it
        assertThat(CommonFunctions.nextSleepMinutes(0, 14.8)).isEqualTo(14.8);
        // longer than the highest: after 90
        assertThat(CommonFunctions.nextSleepMinutes(90, 120)).isEqualTo(120);
        assertThat(CommonFunctions.nextSleepMinutes(120, 120)).isZero();
    }
}
