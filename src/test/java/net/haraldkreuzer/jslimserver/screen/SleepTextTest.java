package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Perl: Client::prettySleepTime — the sleep time as the display and the popup show it */
class SleepTextTest {

    private final Player player = mock(Player.class);

    private void sleepIn(double seconds) {
        when(player.sleepTime()).thenReturn(System.currentTimeMillis() / 1000.0 + seconds);
    }

    @SuppressWarnings("unchecked")
    private void playing(double duration, double left) {
        Playback playback = mock(Playback.class);
        PlaybackEngine<Song> engine = mock(PlaybackEngine.class);
        when(engine.playingSongDuration()).thenReturn(duration);
        when(playback.engine()).thenReturn(engine);
        when(playback.playingSongLeft()).thenReturn(left);
        when(player.playback()).thenReturn(Optional.of(playback));
    }

    @Test
    void noTextWithoutASleepTimer() {
        assertThat(SleepText.of(player, TestTexts.TRANSLATIONS)).isEmpty();
    }

    @Test
    void theMinutesLeft() {
        when(player.playback()).thenReturn(Optional.empty());
        sleepIn(30 * 60);
        assertThat(SleepText.of(player, TestTexts.TRANSLATIONS)).isEqualTo("Sleeping in 30 minutes");
    }

    /** within a minute of what is left of the song: at its end */
    @Test
    void atTheEndOfTheSong() {
        playing(300, 200);
        sleepIn(190);
        assertThat(SleepText.of(player, TestTexts.TRANSLATIONS)).isEqualTo(TestTexts.TRANSLATIONS
                .text("SLEEPING_AT_END_OF_SONG"));
    }
}
