package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The keys and Perl types of the player part of the status answer (Perl: statusQuery); Request writes floating point
 * values as Perl does (0.0 as 0). The playlist_loop of the status and the saved playlist of the player.
 */
class PlayerQueryRequestsTest {

    private static PlayerStatus status(PlayerStatus.Mode mode, PlayerStatus.Song song, PlayerStatus.Sleep sleep, int tracks) {
        return new PlayerStatus("test", true, "192.168.0.43:3483", true, true, 100, mode, false, song, sleep,
                new PlayerStatus.Mixer(30, null, null, null, null, true, false, false, false),
                0, 1, null, null, tracks, 1, 1792614280.5, null, false, false, false);
    }

    private static Map<String, Object> answer(PlayerStatus s) {
        Request request = new Request(null, Operation.of("status", true), Map.of());
        new PlayerQueryRequests(null, null, null, null).addStatus(request, s);
        return request.getResults();
    }

    @Test
    void stoppedWithTheLastSongStillShowsItsTimeAndDuration() {
        Map<String, Object> r = answer(status(PlayerStatus.Mode.STOP,
                new PlayerStatus.Song(false, null, 0, 175.386, true), null, 11));

        assertThat(r).containsEntry("mode", "stop").containsEntry("rate", 1)
                .containsEntry("can_seek", 1)
                .containsEntry("playlist_cur_index", 1).containsEntry("playlist_tracks", 11)
                .containsEntry("mixer volume", 30).containsEntry("playlist mode", "off")
                .doesNotContainKey("remote");
        assertThat(((Number) r.get("duration")).doubleValue()).isEqualTo(175.386);
        assertThat(((Number) r.get("time")).doubleValue()).isZero();
    }

    @Test
    void sleepInSecondsAndTheTimeLeft() {
        Map<String, Object> r = answer(status(PlayerStatus.Mode.PLAY, null, new PlayerStatus.Sleep(15, 898.9), 0));

        assertThat(((Number) r.get("sleep")).doubleValue()).isEqualTo(900);   // 15 minutes * 60
        assertThat(((Number) r.get("will_sleep_in")).doubleValue()).isEqualTo(898.9);
        assertThat(r).doesNotContainKey("time")
                .doesNotContainKey("playlist_cur_index");
    }

    @Test
    void aRemoteStreamHasItsTitleAndCannotSeek() {
        Map<String, Object> r = answer(status(PlayerStatus.Mode.PLAY,
                new PlayerStatus.Song(true, "SWR3", 8.2, 0, false), null, 1));

        assertThat(r).containsEntry("remote", 1).containsEntry("current_title", "SWR3")
                .doesNotContainKey("duration").doesNotContainKey("can_seek").containsEntry("playlist_cur_index", 1);
    }

    // the playlist_loop (Perl: statusQuery from "if ($songCount > 0)")

    private final TrackTags trackTags = mock(TrackTags.class);
    private final Playback playback = mock(Playback.class);

    private static PlayerStatus queue(int tracks, int currentIndex) {
        return new PlayerStatus("test", true, "192.168.0.43:3483", true, true, 100, PlayerStatus.Mode.PLAY, false,
                null, null, new PlayerStatus.Mixer(30, null, null, null, null, true, false, false, false),
                0, 0, null, null, tracks, currentIndex, 1792614280.5, null, false, false, false);
    }

    /** the queue of library tracks with these seconds, ids from 10 */
    private void queueOf(Double... secs) {
        when(playback.canPredictFuture()).thenReturn(true);
        Map<Long, TrackList.Track> data = new LinkedHashMap<>();
        for (int i = 0; i < secs.length; i++) {
            long id = 10 + i;
            Track track = new Track();
            track.setId(id);
            track.setRemote(false);
            when(playback.item(i)).thenReturn(new LibraryTrack(id, "file:///" + id + ".flac"));
            when(playback.track(i, true)).thenReturn(track);
            TrackTagRow row = mock(TrackTagRow.class);
            when(row.secs()).thenReturn(secs[i]);
            data.put(id, new TrackList.Track(row, Map.of(), List.of(), List.of()));
        }
        when(trackTags.tracks(any(), anyString())).thenAnswer(call -> {
            Map<Long, TrackList.Track> asked = new LinkedHashMap<>();
            for (Long id : (List<Long>) call.getArgument(0)) asked.put(id, data.get(id));
            return asked;
        });
    }

    private Request loop(PlayerStatus status, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        Request request = new Request(null, Operation.of("status", true), map);
        new PlayerQueryRequests(null, trackTags, null, null).addPlaylistLoop(request, status, playback);
        return request;
    }

    /** tags:DD — only the duration of the queue: the sum of the seconds; a track without them counts nothing */
    @Test
    void theDurationOfTheQueueIsTheSumOfTheSeconds() {
        queueOf(100.5, 200.0, null);

        Request request = loop(queue(3, 0), "_index", "0", "_quantity", "10", "tags", "DD");

        assertThat(((Number) request.getResults().get("playlist duration")).doubleValue()).isEqualTo(300.5);
        verify(trackTags, never()).songData(any(), anyString());
    }

    /** _index:- — from the current song on, then from the start (Perl: wrap around the playlist), in one query */
    @Test
    void fromTheCurrentSongOnThenFromTheStart_theWrapInOneQuery() {
        queueOf(100.0, 200.0, 300.0);

        loop(queue(3, 2), "_index", "-", "_quantity", "3", "tags", "a");

        verify(trackTags).addSong(any(), eq("playlist_loop"), eq(0), any(), eq("a"), eq("playlist index"), eq(2));
        verify(trackTags).addSong(any(), eq("playlist_loop"), eq(1), any(), eq("a"), eq("playlist index"), eq(0));
        verify(trackTags).addSong(any(), eq("playlist_loop"), eq(2), any(), eq("a"), eq("playlist index"), eq(1));
        verify(trackTags).tracks(List.of(12L), "a");
        verify(trackTags).tracks(List.of(10L, 11L), "a");
        verify(trackTags, times(2)).tracks(any(), anyString());
    }

    /** Perl: playlistPlaylistsinfoQuery — the saved playlist loaded on the player */
    @Test
    void theSavedPlaylistOfThePlayer() {
        Track playlist = new Track();
        playlist.setId(5L);
        playlist.setTitle("Mix");
        playlist.setUrl("file:///playlists/mix.m3u");
        when(playback.loaded()).thenReturn(playlist);
        when(playback.modified()).thenReturn(true);
        Player player = mock(Player.class);
        when(player.playback()).thenReturn(Optional.of(playback));

        Request request = new Request(player, Operation.of("playlist", "playlistsinfo", true), Map.of());
        new PlayerQueryRequests(null, null, null, null).playlistsinfo(request);

        assertThat(request.getResults()).containsEntry("id", 5L).containsEntry("name", "Mix")
                .containsEntry("modified", 1).containsEntry("url", "file:///playlists/mix.m3u");
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }
}
