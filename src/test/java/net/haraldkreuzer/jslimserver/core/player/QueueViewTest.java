package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether a touch on a track asks instead of replacing the queue (Perl: XMLBrowser _defeatDestructiveTouchToPlay) */
class QueueViewTest {

    private static final QueueView ONE_TRACK_PLAYING = new QueueView(1, 0, true, true);
    private static final QueueView TWO_TRACKS_PLAYING = new QueueView(2, 0, true, true);
    private static final QueueView TWO_TRACKS_STOPPED = new QueueView(2, 0, false, true);
    /** a radio station or a playlist without a duration */
    private static final QueueView STATION_PLAYING = new QueueView(1, 0, true, false);

    @Test
    void replace_neverProtects() {
        assertThat(TWO_TRACKS_PLAYING.protectsOnTouch(TouchToPlay.REPLACE)).isFalse();
        assertThat(QueueView.EMPTY.protectsOnTouch(TouchToPlay.REPLACE)).isFalse();
    }

    @Test
    void protect_alwaysProtects_alsoAnEmptyQueue() {
        assertThat(QueueView.EMPTY.protectsOnTouch(TouchToPlay.PROTECT)).isTrue();
        assertThat(STATION_PLAYING.protectsOnTouch(TouchToPlay.PROTECT)).isTrue();
    }

    /** Perl: 2 — the queue has more than one entry, playing or not */
    @Test
    void longQueue_moreThanOneEntry() {
        assertThat(TWO_TRACKS_STOPPED.protectsOnTouch(TouchToPlay.PROTECT_LONG_QUEUE)).isTrue();
        assertThat(ONE_TRACK_PLAYING.protectsOnTouch(TouchToPlay.PROTECT_LONG_QUEUE)).isFalse();
    }

    /** Perl: 3 — more than one entry, and it plays */
    @Test
    void whilePlayingLongQueue_moreThanOneEntryAndPlaying() {
        assertThat(TWO_TRACKS_PLAYING.protectsOnTouch(TouchToPlay.PROTECT_WHILE_PLAYING_LONG_QUEUE)).isTrue();
        assertThat(TWO_TRACKS_STOPPED.protectsOnTouch(TouchToPlay.PROTECT_WHILE_PLAYING_LONG_QUEUE)).isFalse();
        assertThat(ONE_TRACK_PLAYING.protectsOnTouch(TouchToPlay.PROTECT_WHILE_PLAYING_LONG_QUEUE)).isFalse();
    }

    /** Perl: 4, the default — it plays a track with an end; a station plays the touched track at once */
    @Test
    void unlessRadio_aPlayingTrackWithAnEnd_whateverTheLength() {
        assertThat(ONE_TRACK_PLAYING.protectsOnTouch(TouchToPlay.PROTECT_UNLESS_RADIO)).isTrue();
        assertThat(STATION_PLAYING.protectsOnTouch(TouchToPlay.PROTECT_UNLESS_RADIO)).isFalse();
        assertThat(TWO_TRACKS_STOPPED.protectsOnTouch(TouchToPlay.PROTECT_UNLESS_RADIO)).isFalse();
    }

    /** a player without a queue (unknown, before its HELO) has nothing to protect, unless the mode always protects */
    @Test
    void theEmptyQueue_onlyAlwaysProtects() {
        for (TouchToPlay mode : TouchToPlay.values()) {
            assertThat(QueueView.EMPTY.protectsOnTouch(mode)).as(mode.name()).isEqualTo(mode == TouchToPlay.PROTECT);
        }
    }
}
