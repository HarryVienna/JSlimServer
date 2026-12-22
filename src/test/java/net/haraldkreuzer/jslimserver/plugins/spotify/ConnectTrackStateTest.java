package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Verifies timeline interpolation, pause freezing, track transitions and core metadata mapping. */
class ConnectTrackStateTest {

    private static final SoloistEvent.TrackInfo TRACK_A = new SoloistEvent.TrackInfo(
            "spotify:track:0cXLDTVREAj1dU3cgQnB8M",
            "Twenty Twenty-Three",
            "Thomas Azier",
            "Year In A Spiral / Twenty Twenty-Three",
            "https://i.scdn.co/image/ab67616d0000b27391e116fa1b5b3107bfd325d7",
            221_583L);

    private static final SoloistEvent.TrackInfo TRACK_B = new SoloistEvent.TrackInfo(
            "spotify:track:1X9AH2K0VyEHSLTEHZZLrx",
            "Green Breaking",
            "Clark",
            "In Camera",
            "https://i.scdn.co/image/ab67616d0000b273653cfa75cc4c15155a346986",
            230_276L);

    @Test
    void interpolatesElapsedWhilePlayingClampsAtDurationAndFreezesWhenPaused() {
        Instant t0 = Instant.ofEpochMilli(1_797_286_020_000L);
        ConnectTrackState state = ConnectTrackState.empty()
                .apply(new SoloistEvent.AuthState(true, true, "Wohnzimmer"), t0)
                .apply(new SoloistEvent.PlaybackState(
                        SoloistEvent.Status.PLAYING,
                        TRACK_A,
                        new SoloistEvent.Position(10_000L, t0.toEpochMilli(), 1.0),
                        40,
                        true,
                        true), t0);

        // 15.5 seconds later -> 25.5 s elapsed
        Instant t1 = t0.plusMillis(15_500L);
        assertThat(state.currentElapsedSeconds(t1)).isCloseTo(25.5, within(0.001));
        assertThat(state.toExternalPlaybackState(t1))
                .contains(new ExternalPlaybackState(25.5, 221.583, true));

        // Advancing past track duration clamps cleanly at track duration
        Instant wayLater = t0.plusSeconds(500);
        assertThat(state.currentElapsedSeconds(wayLater)).isCloseTo(221.583, within(0.001));

        // Pause at t1 freezes elapsed at 25.5 s even 30 seconds later
        ConnectTrackState paused = state.apply(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED), t1);
        assertThat(paused.currentElapsedSeconds(t1.plusSeconds(30))).isCloseTo(25.5, within(0.001));

        // Seek via position_sync while playing jumps immediately and resumes interpolating
        Instant t2 = t1.plusSeconds(30);
        ConnectTrackState seeked = paused
                .apply(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING), t2)
                .apply(new SoloistEvent.PositionSync(new SoloistEvent.Position(69_000L, t2.toEpochMilli(), 1.0)), t2);
        assertThat(seeked.currentElapsedSeconds(t2.plusSeconds(5))).isCloseTo(74.0, within(0.001));
    }

    @Test
    void trackChangeResetsPositionAndMapsMetadata() {
        Instant t0 = Instant.ofEpochMilli(1_797_286_020_000L);
        ConnectTrackState playingA = ConnectTrackState.empty()
                .apply(new SoloistEvent.PlaybackState(
                        SoloistEvent.Status.PLAYING,
                        TRACK_A,
                        new SoloistEvent.Position(120_000L, t0.toEpochMilli(), 1.0),
                        50,
                        true,
                        true), t0);

        Instant t1 = t0.plusSeconds(10);
        ConnectTrackState playingB = playingA.apply(new SoloistEvent.TrackChanged(TRACK_B), t1);

        assertThat(playingB.currentPositionMs(t1)).isZero();
        assertThat(playingB.currentElapsedSeconds(t1.plusSeconds(4))).isCloseTo(4.0, within(0.001));
        assertThat(playingB.toRemoteMetadata()).contains(new RemoteMetadata(
                "Clark",
                "Green Breaking",
                "In Camera",
                TRACK_B.coverUrl(),
                "Spotify Connect",
                null));
    }

    @Test
    void deviceDeactivationFreezesTimelineWithoutLosingTrackMetadata() {
        Instant t0 = Instant.ofEpochMilli(1_797_286_020_000L);
        ConnectTrackState state = ConnectTrackState.empty()
                .apply(new SoloistEvent.PlaybackState(
                        SoloistEvent.Status.PLAYING,
                        TRACK_A,
                        new SoloistEvent.Position(20_000L, t0.toEpochMilli(), 1.0),
                        40,
                        true,
                        true), t0);

        // Volume events leave the playback snapshot untouched
        assertThat(state.apply(new SoloistEvent.VolumeChanged(72), t0.plusSeconds(2))).isSameAs(state);

        ConnectTrackState inactive = state.apply(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"), t0.plusSeconds(10));
        assertThat(inactive.active()).isFalse();
        assertThat(inactive.status()).isEqualTo(SoloistEvent.Status.STOPPED);
        assertThat(inactive.currentElapsedSeconds(t0.plusSeconds(60))).isCloseTo(30.0, within(0.001));
    }

    @Test
    void ignoresForeignBroadcastsWhileInactiveKeepingOwnTrackAndStoppedStatus() {
        Instant t0 = Instant.ofEpochMilli(1_797_286_020_000L);
        ConnectTrackState playingA = ConnectTrackState.empty()
                .apply(new SoloistEvent.PlaybackState(
                        SoloistEvent.Status.PLAYING,
                        TRACK_A,
                        new SoloistEvent.Position(15_000L, t0.toEpochMilli(), 1.0),
                        100,
                        true,
                        true), t0);

        Instant t1 = t0.plusSeconds(10);
        // Deactivated directly via PlaybackState(is_active=false) carrying another device's track
        ConnectTrackState inactive = playingA.apply(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING,
                TRACK_B,
                new SoloistEvent.Position(2_000L, t1.toEpochMilli(), 1.0),
                100,
                false,
                true), t1);

        assertThat(inactive.active()).isFalse();
        assertThat(inactive.status()).isEqualTo(SoloistEvent.Status.STOPPED);
        assertThat(inactive.track()).isEqualTo(TRACK_A);
        assertThat(inactive.currentElapsedSeconds(t1.plusSeconds(30))).isCloseTo(25.0, within(0.001));

        // Subsequent foreign broadcasts while inactive must not overwrite track, context, position or status
        Instant t2 = t1.plusSeconds(5);
        ConnectTrackState afterForeign = inactive
                .apply(new SoloistEvent.TrackChanged(TRACK_B), t2)
                .apply(new SoloistEvent.ContextChanged(new SoloistEvent.ContextInfo(
                        "spotify:playlist:foreign", "playlist", "Foreign", null)), t2)
                .apply(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING), t2)
                .apply(new SoloistEvent.PositionSync(new SoloistEvent.Position(99_000L, t2.toEpochMilli(), 1.0)), t2)
                .apply(new SoloistEvent.PlaybackState(
                        SoloistEvent.Status.PLAYING,
                        TRACK_B,
                        new SoloistEvent.Position(99_000L, t2.toEpochMilli(), 1.0),
                        100,
                        false,
                        true), t2);

        assertThat(afterForeign.active()).isFalse();
        assertThat(afterForeign.status()).isEqualTo(SoloistEvent.Status.STOPPED);
        assertThat(afterForeign.track()).isEqualTo(TRACK_A);
        assertThat(afterForeign.context()).isNull();
        assertThat(afterForeign.currentElapsedSeconds(t2.plusSeconds(30))).isCloseTo(25.0, within(0.001));
    }

    @Test
    void bookmarkPrefersActivePlaylistContextWithTrackCoverFallback() {
        Instant t0 = Instant.ofEpochMilli(1_797_286_020_000L);
        var playlist = new SoloistEvent.ContextInfo(
                "spotify:playlist:37i9dQZEVXcUELAUJj45OP", "playlist", "Discover Weekly", null);

        ConnectTrackState withPlaylist = ConnectTrackState.empty()
                .apply(new SoloistEvent.PlaybackState(
                        SoloistEvent.Status.PLAYING, TRACK_B, playlist,
                        new SoloistEvent.Position(0L, t0.toEpochMilli(), 1.0), 40, true, true), t0);

        assertThat(withPlaylist.toBookmark()).contains(new ProtocolHandler.Bookmark(
                "spotify:playlist:37i9dQZEVXcUELAUJj45OP", "Discover Weekly", TRACK_B.coverUrl()));

        // A subsequent playback_state snapshot without context clears the previous playlist instead of keeping it stale
        ConnectTrackState clearedContext = withPlaylist.apply(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, TRACK_A, null,
                new SoloistEvent.Position(0L, t0.plusSeconds(5).toEpochMilli(), 1.0), 40, true, true), t0.plusSeconds(5));
        assertThat(clearedContext.context()).isNull();
        assertThat(clearedContext.toBookmark()).contains(new ProtocolHandler.Bookmark(
                TRACK_A.uri(), TRACK_A.title(), TRACK_A.coverUrl()));

        // Non-playable contexts (Liked Songs, artist radio, podcast show) fall back to the playing track/episode URI
        for (String nonPlayableUri : java.util.List.of(
                "spotify:user:alice:collection",
                "spotify:station:track:123",
                "spotify:show:456",
                "spotify:artist:789")) {
            ConnectTrackState nonPlayable = withPlaylist.apply(new SoloistEvent.ContextChanged(
                    new SoloistEvent.ContextInfo(nonPlayableUri, "collection", "Special", null)), t0);
            assertThat(nonPlayable.toBookmark()).contains(new ProtocolHandler.Bookmark(
                    TRACK_B.uri(), TRACK_B.title(), TRACK_B.coverUrl()));
        }

        // Legacy user-owned playlist URIs remain bookmarkable as context
        ConnectTrackState userPlaylist = withPlaylist.apply(new SoloistEvent.ContextChanged(
                new SoloistEvent.ContextInfo("spotify:user:alice:playlist:abc123", "playlist", "Alice's Mix", null)), t0);
        assertThat(userPlaylist.toBookmark()).contains(new ProtocolHandler.Bookmark(
                "spotify:user:alice:playlist:abc123", "Alice's Mix", TRACK_B.coverUrl()));
    }
}
