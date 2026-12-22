package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** songinfo — the data of one track, found by the core's TrackService (Perl: Queries.pm songinfoQuery) */
class LibraryQueryRequestsTest {

    private final TrackTags trackTags = mock(TrackTags.class);
    private final PlaylistService playlistService = mock(PlaylistService.class);
    private final TrackService trackService = mock(TrackService.class);
    private final LibraryQueryRequests library = new LibraryQueryRequests(trackTags, null, playlistService, null, null,
            null, null, null, mock(LibraryScan.class), trackService);

    private static Request request(Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("_index", "0");
        map.put("_quantity", "10");
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(null, Operation.of("songinfo", true), map);
    }

    private Track teardrop() {
        Track track = new Track();
        track.setId(7L);
        track.setUrl("file:///music/teardrop.flac");
        TrackList.Track data = mock(TrackList.Track.class);
        when(trackTags.tracks(List.of(7L), "at")).thenReturn(Map.of(7L, data));
        Map<String, Object> hash = new LinkedHashMap<>();
        hash.put("id", 7L);
        hash.put("title", "Teardrop");
        when(trackTags.songData(data, "at")).thenReturn(hash);
        return track;
    }

    @Test
    void theTrackOfTheId() {
        Track teardrop = teardrop();
        when(trackService.find(7)).thenReturn(teardrop);

        Request request = request("track_id", "7", "tags", "at");
        library.songinfo(request);

        assertThat(request.renderAsArray()).containsSequence("id:7", "title:Teardrop");
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }

    @Test
    void theTrackOfTheUrl() {
        Track teardrop = teardrop();
        when(trackService.findTrack("file:///music/teardrop.flac")).thenReturn(teardrop);

        Request request = request("url", "file:///music/teardrop.flac", "tags", "at");
        library.songinfo(request);

        assertThat(request.renderAsArray()).containsSequence("id:7", "title:Teardrop");
    }

    /** TODO Perl: a remote URL that is not in the library (objectForUrl gives a RemoteTrack) — no data yet */
    @Test
    void aRemoteUrlOrAnUnknownIdHasNoData() {
        when(trackService.findTrack("http://gm.example/fm4.mp3"))
                .thenReturn(mock(TrackItem.class));

        Request remote = request("url", "http://gm.example/fm4.mp3", "tags", "at");
        library.songinfo(remote);
        Request unknown = request("track_id", "8", "tags", "at");
        library.songinfo(unknown);
        Request noNumber = request("track_id", "abc", "tags", "at");
        library.songinfo(noNumber);

        assertThat(remote.getResults()).doesNotContainKey("songinfo_loop");
        assertThat(unknown.getResults()).doesNotContainKey("songinfo_loop");
        assertThat(noNumber.getStatus()).isEqualTo(RequestStatus.DONE);
        verify(trackTags, never()).tracks(any(), anyString());
    }

    @Test
    void withoutTrackIdAndUrl_badParams() {
        Request request = request("tags", "at");
        library.songinfo(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        verifyNoInteractions(trackService);
    }

    @Test
    void playlistsTracksIncludesRemoteTracksAlongsideLibraryTracks() {
        Track playlist = new Track();
        playlist.setId(50L);
        playlist.setTitle("Mix");
        Track local = new Track();
        local.setId(7L);
        local.setUrl("file:///music/teardrop.flac");
        RemoteTrack remote = new RemoteTracks().updateOrCreate("http://radio.example/swr3.mp3");
        remote.describe("SWR3", null);

        when(playlistService.find(50L)).thenReturn(Optional.of(playlist));
        when(playlistService.tracks(playlist)).thenReturn(List.of(remote, local));

        TrackList.Track localData = mock(TrackList.Track.class);
        when(trackTags.tracks(List.of(7L), "ux")).thenReturn(Map.of(7L, localData));
        Map<String, Object> remoteHash = new LinkedHashMap<>();
        remoteHash.put("id", String.valueOf(remote.getId()));
        remoteHash.put("title", "SWR3");
        remoteHash.put("url", "http://radio.example/swr3.mp3");
        remoteHash.put("remote", 1);
        when(trackTags.remoteSongData(RemoteEntry.of(remote), "ux")).thenReturn(remoteHash);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", "0");
        params.put("_quantity", "10");
        params.put("playlist_id", "50");
        params.put("tags", "ux");
        Request req = new Request(null, Operation.of("playlists", true), params);

        library.playlistsTracks(req);

        assertThat(req.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(req.getResults()).containsEntry("count", 2);
        verify(trackTags).add(req, "playlisttracks_loop", 0, remoteHash, "playlist index", "0");
        verify(trackTags).addSong(req, "playlisttracks_loop", 1, localData, "u", "playlist index", 1L);
    }
}
