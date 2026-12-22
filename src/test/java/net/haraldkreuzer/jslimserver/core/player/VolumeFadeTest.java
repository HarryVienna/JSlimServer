package net.haraldkreuzer.jslimserver.core.player;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** The volume of a fade by the time since its start (Perl: _fadeVolumeUpdate) */
class VolumeFadeTest {

    private static final double START = 1_000;

    @Test
    void upFromSilenceToTheStoredVolumeOverTheTime() {
        VolumeFade up = new VolumeFade(0, 40, START, 2, null);   // 20 s

        assertThat(up.volumeAt(START + 5).getAsDouble()).isCloseTo(10.0, within(1e-9));
        assertThat(up.volumeAt(START + 10).getAsDouble()).isCloseTo(20.0, within(1e-9));
        // a late timer: the volume follows the time; past the end the fade has reached its volume
        assertThat(up.volumeAt(START + 40)).isEmpty();
    }

    @Test
    void downToSilence() {
        VolumeFade down = new VolumeFade(40, 0, START, -20, null);   // 2 s

        assertThat(down.volumeAt(START + 1).getAsDouble()).isCloseTo(20.0, within(1e-9));
        assertThat(down.volumeAt(START + 2.5)).isEmpty();
    }

    @Test
    void withoutARateTheFadeEndsAtOnce() {
        assertThat(new VolumeFade(0, 40, START, 0, null).volumeAt(START)).isEmpty();
    }
}
