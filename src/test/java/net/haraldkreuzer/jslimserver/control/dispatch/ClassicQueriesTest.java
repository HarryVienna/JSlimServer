package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.AlbumList;
import net.haraldkreuzer.jslimserver.core.library.ArtistList;
import net.haraldkreuzer.jslimserver.core.library.GenreList;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.junit.jupiter.api.Test;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The classic queries of the CLI */
class ClassicQueriesTest {

    private static final String A = "00:04:20:2b:05:91";
    private static final String B = "8f:a6:61:1a:0e:39";

    private static Request request(Player player, Operation operation, Map<String, Object> params) {
        return new Request(player, operation, new HashMap<>(params));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // player X — Perl: playerXQuery
    // -----------------------------------------------------------------------------------------------------------------

    private static Player player(String mac, String name, PlayerSettingsService settings) {
        Player p = mock(Player.class);
        when(p.id()).thenReturn(PlayerId.of(mac));
        PlayerSettings s = mock(PlayerSettings.class);
        when(s.name()).thenReturn(name);
        when(settings.get(PlayerSettings.AREA, PlayerId.of(mac))).thenReturn(s);
        return p;
    }

    private static Object playerX(String entity, String param) {
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        Players players = mock(Players.class);
        Player a = player(A, "Radio", settings), b = player(B, "SoftSqueeze", settings);
        when(players.all()).thenReturn(List.of(a, b));
        when(players.of(PlayerId.of(A))).thenReturn(Optional.of(a));
        when(players.of(PlayerId.of(B))).thenReturn(Optional.of(b));
        ServerQueryRequests server = new ServerQueryRequests(null, null, null, null, null, null, players, settings,
                mock(PlayerLookup.class), mock(PlayerQueries.class), null);
        Map<String, Object> params = new HashMap<>();
        if (param != null) params.put("_IDorIndex", param);
        Request r = request(null, Operation.of("player", entity, true), params);
        server.playerX(r);
        return r.getResults().get("_" + entity);
    }

    @Test
    void aPlayerByIdByIndexOrPerlsIndexOfAnyTerm() {
        assertThat(playerX("count", null)).isEqualTo(2);
        assertThat(playerX("name", B)).isEqualTo("SoftSqueeze");
        assertThat(playerX("name", "1")).isEqualTo("SoftSqueeze");
        assertThat(playerX("name", "-1")).isEqualTo("SoftSqueeze");   // Perl: $clients[-1]
        assertThat(playerX("name", "test")).isEqualTo("Radio");       // Perl: "test" is index 0
        assertThat(playerX("id", "0")).isEqualTo(A);                  // lower case like players
        assertThat(playerX("isplayer", "0")).isEqualTo(1);
        assertThat(playerX("name", "99")).isNull();                   // unknown: no answer
    }

    /** A Squeezebox Classic is a Squeezebox2 with a MAC above 00:04:20:06:00:00 (Perl: Squeezebox2 model) */
    @Test
    void aClassic_isASqueezebox3InThePlayersLoop_aSqueezebox2Elsewhere() {
        PlayerId classicId = PlayerId.of("00:04:20:0a:00:01");
        PlayerId sb2Id = PlayerId.of("00:04:20:05:00:01");
        Players players = new Players();
        Player classic = players.connect(classicId, TestDevice.silent(), DeviceProfiles.of(4, 137, classicId, ""),
                "137");
        Player sb2 = players.connect(sb2Id, TestDevice.silent(), DeviceProfiles.of(4, 137, sb2Id, ""), "137");
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        when(settings.get(PlayerSettings.AREA, classicId)).thenReturn(PlayerSettings.defaults(classic.profile()));
        when(settings.get(PlayerSettings.AREA, sb2Id)).thenReturn(PlayerSettings.defaults(sb2.profile()));
        ServerQueryRequests server = new ServerQueryRequests(null, null, null, null, null, null, players, settings,
                mock(PlayerLookup.class), mock(PlayerQueries.class), null);

        Request list = request(null, Operation.of("players", true), Map.of("_index", "0", "_quantity", "10"));
        server.players(list);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> loop = (List<Map<String, Object>>) list.getResults().get("players_loop");
        Map<String, Object> byId = new HashMap<>();
        for (Map<String, Object> entry : loop) byId.put((String) entry.get("playerid"), entry.get("model"));
        assertThat(byId).containsEntry(classicId.value(), "squeezebox3").containsEntry(sb2Id.value(), "squeezebox2");

        Request model = request(null, Operation.of("player", "model", true),
                Map.of("_IDorIndex", classicId.value()));
        server.playerX(model);
        assertThat(model.getResults().get("_model")).isEqualTo("squeezebox2");
    }

    // -----------------------------------------------------------------------------------------------------------------
    // the current song and the queue — Perl: cursonginfoQuery, playlistXQuery
    // -----------------------------------------------------------------------------------------------------------------

    private static Object playerQuery(Playback playback, Operation operation, Map<String, Object> params) {
        Player player = mock(Player.class);
        when(player.id()).thenReturn(PlayerId.of(A));
        when(player.playback()).thenReturn(Optional.ofNullable(playback));
        PlayerQueries queries = mock(PlayerQueries.class);
        PlayerQueryRequests q = new PlayerQueryRequests(queries, mock(TrackTags.class), null, null);
        Request r = request(player, operation, params);
        if (operation.getCommand().equals("playlist")) q.playlistX(r);
        else q.cursonginfo(r);
        return r.getResults().get("_" + (operation.getCommand().equals("playlist") ? operation.getSubCommand()
                : operation.getCommand()));
    }

    @Test
    void theCurrentSongsPathRemoteAndTitle_nothingForAnEmptyQueue() {
        Playback playback = mock(Playback.class);
        when(playback.count()).thenReturn(2);
        when(playback.currentIndex()).thenReturn(1);
        when(playback.item(1)).thenReturn(new RemoteEntry("http://swr3.de/live", "SWR3", null, 0));
        when(playback.currentTitle(1)).thenReturn("SWR3 – Hits");

        assertThat(playerQuery(playback, Operation.of("path", true), Map.of())).isEqualTo("http://swr3.de/live");
        assertThat(playerQuery(playback, Operation.of("remote", true), Map.of())).isEqualTo(1);
        assertThat(playerQuery(playback, Operation.of("current_title", true), Map.of())).isEqualTo("SWR3 – Hits");

        Playback empty = mock(Playback.class);
        assertThat(playerQuery(empty, Operation.of("path", true), Map.of())).isNull();
    }

    @Test
    void theQueueByIndex_outsideNothingOrZeroForPath() {
        Playback playback = mock(Playback.class);
        when(playback.count()).thenReturn(1);
        when(playback.item(0)).thenReturn(new LibraryTrack(7, "file:///a.flac"));

        assertThat(playerQuery(playback, Operation.of("playlist", "path", true), Map.of("_index", "0")))
                .isEqualTo("file:///a.flac");
        assertThat(playerQuery(playback, Operation.of("playlist", "remote", true), Map.of("_index", "0"))).isEqualTo(0);
        assertThat(playerQuery(playback, Operation.of("playlist", "path", true), Map.of("_index", "5"))).isEqualTo(0);
        assertThat(playerQuery(playback, Operation.of("playlist", "remote", true), Map.of("_index", "5"))).isNull();
        assertThat(playerQuery(playback, Operation.of("playlist", "modified", true), Map.of())).isEqualTo(0);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // search — Perl: searchQuery
    // -----------------------------------------------------------------------------------------------------------------

    @Test
    void searchGivesEachKindWithItsCount_andTheSum() {
        ArtistList artists = mock(ArtistList.class);
        AlbumList albums = mock(AlbumList.class);
        GenreList genreList = mock(GenreList.class);
        TrackList tracks = mock(TrackList.class);
        when(artists.page(any(), any())).thenReturn(new ListPage<>(List.of(new ArtistList.Artist(5, "Sneaker Pimps", null)), 1));
        when(albums.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(), 0));
        when(genreList.page(any(), any())).thenReturn(new ListPage<>(List.of(), 0));
        TrackTagRow row = mock(TrackTagRow.class);
        when(row.id()).thenReturn(9L);
        when(row.title()).thenReturn("6 Underground");
        when(row.coverid()).thenReturn("3f85");
        TrackList.Track track = mock(TrackList.Track.class);
        when(track.row()).thenReturn(row);
        when(tracks.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(track), 1));
        LibraryQueryRequests library = new LibraryQueryRequests(null, tracks, null, albums, artists, genreList, null,
                null, mock(LibraryScan.class), null);

        Request r = request(null, Operation.of("search", true),
                Map.of("_index", "0", "_quantity", "10", "term", "sneaker", "extended", "1"));
        library.search(r);

        assertThat(r.getResults()).containsEntry("contributors_count", 1).containsEntry("tracks_count", 1)
                .containsEntry("count", 2L).doesNotContainKey("albums_count").doesNotContainKey("genres_count");
        assertThat(r.renderAsArray()).containsSequence("contributor_id:5", "contributor:Sneaker Pimps")
                .containsSequence("track_id:9", "track:6 Underground", "coverid:3f85", "audio:1");

        Request bad = request(null, Operation.of("search", true), Map.of("_index", "0", "_quantity", "10"));
        library.search(bad);
        assertThat(bad.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // dispatch
    // -----------------------------------------------------------------------------------------------------------------

    @Test
    void versionAndSync() {
        ServerHost host = new ServerHost(mock(SettingsStore.class), "", 9000, Optional.empty());
        ServerQueryRequests server = new ServerQueryRequests(null, null, null, host, null, null, null, null,
                null, null, null);
        Request version = request(null, Operation.of("version", true), Map.of());
        server.version(version);
        assertThat(version.getResults()).containsEntry("_version", "8.3.0");

        Player player = mock(Player.class);
        Request sync = request(player, Operation.of("sync", true), Map.of());
        new PlayerQueryRequests(null, null, null, null).sync(sync);
        assertThat(sync.getResults()).containsEntry("_sync", "-");
    }

    @Test
    void deleteitemWithoutItemIsBadParams() {
        PlaylistRequests playlists = new PlaylistRequests(null, null, null, null, null, null,
                mock(LibraryScan.class), mock(RequestNotifier.class), TestTexts.TRANSLATIONS, null);
        Request r = request(mock(Player.class), Operation.of("playlist", "deleteitem", false), Map.of());
        playlists.playlistDeleteitem(r);
        assertThat(r.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }
}
