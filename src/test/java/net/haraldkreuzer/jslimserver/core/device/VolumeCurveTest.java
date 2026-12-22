package net.haraldkreuzer.jslimserver.core.device;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Volume to dB mapping of the audg frame, checked against the values of Perl's Squeezebox2::getVolume with the
 * parameters of Squeezebox2.pm, SqueezePlay.pm and Boom.pm. The golden master does not see audg frames, so this is a
 * unit test (mapping-rules 27).
 */
class VolumeCurveTest {

    @Test
    void squeezebox2UsesSingleRampOf50dB() {
        // Perl: slope_high = 50 / 101
        assertThat(VolumeCurve.SQUEEZEBOX2.decibels(100)).isCloseTo(0.0, within(1e-9));
        assertThat(VolumeCurve.SQUEEZEBOX2.decibels(50)).isCloseTo(-24.752475, within(1e-6));
        assertThat(VolumeCurve.SQUEEZEBOX2.decibels(1)).isCloseTo(-49.009901, within(1e-6));
    }

    @Test
    void boomCurveOf74dBWithTheStepAt25() {
        // Perl: slope_low = (-37 - -74) / 25 = 1.48 up to step 25, slope_high = 37 / 75 above
        assertThat(VolumeCurve.BOOM.decibels(1)).isCloseTo(-72.52, within(1e-9));
        assertThat(VolumeCurve.BOOM.decibels(8)).isCloseTo(-62.16, within(1e-9));
        assertThat(VolumeCurve.BOOM.decibels(25)).isCloseTo(-37.0, within(1e-9));
        assertThat(VolumeCurve.BOOM.decibels(50)).isCloseTo(-24.666667, within(1e-6));
        assertThat(VolumeCurve.BOOM.decibels(100)).isCloseTo(0.0, within(1e-9));
    }
}
