package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Perl: Slim::Player::ReplayGain fetchGainMode, preventClipping, trackAlbumMatch */
class ReplayGainTest {

    private static final double REMOTE = -5;

    private static Album album(long id, Float gain, Float peak) {
        Album album = mock(Album.class);
        when(album.getId()).thenReturn(id);
        when(album.getReplayGain()).thenReturn(gain);
        when(album.getReplayPeak()).thenReturn(peak);
        return album;
    }

    private static Track track(Album album, int tracknum, Float gain, Float peak) {
        Track track = mock(Track.class);
        when(track.getAlbum()).thenReturn(album);
        when(track.getTracknum()).thenReturn(tracknum);
        when(track.getReplayGain()).thenReturn(gain);
        when(track.getReplayPeak()).thenReturn(peak);
        return track;
    }

    private static Song song(Track track, int index) {
        Song song = mock(Song.class);
        when(song.getTrack()).thenReturn(track);
        when(song.getIndex()).thenReturn(index);
        return song;
    }

    private static IntFunction<Track> queue(List<Track> tracks) {
        return index -> index >= 0 && index < tracks.size() ? tracks.get(index) : null;
    }

    private final Album meds = album(7, -6.5f, null);
    private final Track second = track(meds, 2, -4.0f, null);
    private final Track third = track(meds, 3, -8.0f, null);
    private final Track other = track(album(9, -2.0f, null), 5, -3.0f, null);

    @Test
    void off_isNone_trackAndAlbumModesTakeTheirTag() {
        Song song = song(second, 0);
        IntFunction<Track> q = queue(List.of(second));
        assertThat(ReplayGain.gain(ReplayGain.OFF, REMOTE, song, q, 1, 0)).isNull();
        assertThat(ReplayGain.gain(ReplayGain.TRACK, REMOTE, song, q, 1, 0)).isCloseTo(-4.0, within(1e-6));
        assertThat(ReplayGain.gain(ReplayGain.ALBUM, REMOTE, song, q, 1, 0)).isCloseTo(-6.5, within(1e-6));
    }

    @Test
    void smart_albumGainWhileTheAlbumPlaysInOrder_elseTheTrackGain() {
        // Meds 2, Meds 3: neighbours of one album in order
        assertThat(ReplayGain.gain(ReplayGain.SMART, REMOTE, song(second, 0), queue(List.of(second, third)), 2, 0))
                .isCloseTo(-6.5, within(1e-6));
        // Meds 2 between other albums: its own gain
        assertThat(ReplayGain.gain(ReplayGain.SMART, REMOTE, song(second, 1), queue(List.of(other, second, other)), 3, 0))
                .isCloseTo(-4.0, within(1e-6));
        // repeat one song: no neighbour counts
        assertThat(ReplayGain.gain(ReplayGain.SMART, REMOTE, song(second, 0), queue(List.of(second, third)), 2, 1))
                .isCloseTo(-4.0, within(1e-6));
    }

    @Test
    void smart_overTheEndOfTheQueueOnlyWithRepeat() {
        // Meds 3 last, Meds 2 first: around the end only with repeat all
        IntFunction<Track> q = queue(List.of(second, other, third));
        assertThat(ReplayGain.albumMatch(2, 1, q, 3, 0)).isFalse();
        assertThat(ReplayGain.albumMatch(0, -1, q, 3, 2)).isFalse();   // Meds 2 after Meds 3: numbers go down
        assertThat(ReplayGain.albumMatch(2, -1, q, 3, 2)).isFalse();   // other before Meds 3
    }

    /** The transition lies before the song: only the song before it counts */
    @Test
    void smartTransition_noneWithinAnAlbum_oneIntoTheNextAlbum() {
        IntFunction<Track> q = queue(List.of(other, second, third));
        assertThat(ReplayGain.suppressTransition(1, q, 3, 0)).isFalse();  // into Meds, which goes on after it
        assertThat(ReplayGain.suppressTransition(2, q, 3, 0)).isTrue();
        assertThat(ReplayGain.suppressTransition(0, queue(List.of(other)), 1, 0)).isTrue();
    }

    @Test
    void aRemoteStreamGetsThePref_theGainIsCutSoThePeakDoesNotClip() {
        Song radio = mock(Song.class);
        when(radio.isRemote()).thenReturn(true);
        assertThat(ReplayGain.gain(ReplayGain.TRACK, REMOTE, radio, queue(List.of()), 1, 0)).isEqualTo(-5.0);

        // +6 dB with a peak of 0.9: only up to the peak, about +0.92 dB
        Track loud = track(meds, 1, 6.0f, 0.9f);
        assertThat(ReplayGain.gain(ReplayGain.TRACK, REMOTE, song(loud, 0), queue(List.of(loud)), 1, 0))
                .isCloseTo(-20 * Math.log10(0.9), within(1e-4));
    }
}
