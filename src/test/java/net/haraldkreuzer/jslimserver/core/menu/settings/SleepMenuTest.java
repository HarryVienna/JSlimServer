package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.menu.settings.SleepMenu.Entry;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The sleep menu of a controller (Perl: Jive sleepSettingsQuery, sleepInXHash) */
class SleepMenuTest {

    private final Player player = mock(Player.class);
    private final Playback playback = mock(Playback.class);
    private final PlaybackEngine engine = mock(PlaybackEngine.class);

    {
        when(player.playback()).thenReturn(Optional.of(playback));
        when(playback.engine()).thenReturn(engine);
    }

    @Test
    void notSleepingAndNotPlaying_theSleepTimes() {
        assertThat(SleepMenu.of(player)).containsExactly(new Entry.SleepFor(15), new Entry.SleepFor(30),
                new Entry.SleepFor(45), new Entry.SleepFor(60), new Entry.SleepFor(90));
    }

    /** Perl: while sleeping first when, then cancel (sleepInXHash 0); a song with a length can be the end */
    @Test
    void sleepingWhilePlayingASong_whenThenCancelThenTheEndOfTheSong() {
        when(player.sleepMinutes()).thenReturn(30.0);
        when(player.sleepTime()).thenReturn(System.currentTimeMillis() / 1000.0 + 19 * 60 + 30);
        when(playback.isPlaying()).thenReturn(true);
        when(engine.playingSongDuration()).thenReturn(240.0);

        assertThat(SleepMenu.of(player)).containsExactly(new Entry.SleepingIn(20), new Entry.SleepFor(0),
                new Entry.EndOfSong(), new Entry.SleepFor(15), new Entry.SleepFor(30), new Entry.SleepFor(45),
                new Entry.SleepFor(60), new Entry.SleepFor(90));
    }

    /** Perl: bug 15675 — don't display 'end of song' option for radio streams */
    @Test
    void aStreamHasNoEnd() {
        when(playback.isPlaying()).thenReturn(true);
        when(engine.playingSongDuration()).thenReturn(0.0);

        assertThat(SleepMenu.of(player)).doesNotContain(new Entry.EndOfSong());
    }
}
