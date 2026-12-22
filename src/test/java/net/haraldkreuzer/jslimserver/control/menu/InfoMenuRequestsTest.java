package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.Subject;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackSubject;
import net.haraldkreuzer.jslimserver.core.menu.info.PlayQueueEntries;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.control.dispatch.ClientConnection;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The parameters of the info menus become their subject in the core; the follow-up requests: a connection browses
 * into the menu it asked for, never into that of another; genre, year and playlist info have none (Perl: no
 * %cachedFeed there).
 */
class InfoMenuRequestsTest {

    private final InfoMenus infoMenus = mock(InfoMenus.class);
    private final JiveMenuRenderer renderer = mock(JiveMenuRenderer.class);

    private final ClientConnection radio = new ClientConnection() { };
    private final ClientConnection squeezer = new ClientConnection() { };

    private InfoMenuRequests requests;

    @BeforeEach
    void setUp() {
        requests = new InfoMenuRequests(infoMenus, renderer);
    }

    private static DisplayEntry.Folder folder(String title) {
        return new DisplayEntry.Folder(MenuText.text(title), List.of());
    }

    private static Request request(String command, ClientConnection connection, Player player, String... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("_index", 0);
        map.put("_quantity", 100);
        for (String param : params) {
            String[] kv = param.split(":", 2);
            map.put(kv[0], kv[1]);
        }
        Request request = new Request(player, Operation.of(command, "items", true), map);
        request.setConnection(connection);
        return request;
    }

    private static Request request(String command, ClientConnection connection, String... params) {
        return request(command, connection, null, params);
    }

    private DisplayEntry.Folder albumMenu(long id) {
        DisplayEntry.Folder menu = folder("album " + id);
        when(infoMenus.menu(any(), eq(new Subject.Album(id, new DisplayEntry.ListScope(null, null, null, null)))))
                .thenReturn(Optional.of(menu));
        return menu;
    }

    @Test
    void albumInfoFollowUpGetsTheMenuOfItsOwnConnection() {
        DisplayEntry.Folder first = albumMenu(1);
        DisplayEntry.Folder second = albumMenu(2);
        requests.albuminfo(request("albuminfo", radio, "album_id:1"));
        requests.albuminfo(request("albuminfo", squeezer, "album_id:2"));

        Request radioFollowUp = request("albuminfo", radio, "item_id:3");
        requests.albuminfo(radioFollowUp);
        Request squeezerFollowUp = request("albuminfo", squeezer, "item_id:3");
        requests.albuminfo(squeezerFollowUp);

        verify(renderer).render(eq("albuminfo"), same(first), same(radioFollowUp));
        verify(renderer).render(eq("albuminfo"), same(second), same(squeezerFollowUp));
    }

    @Test
    void followUpOfAConnectionThatAskedForNoMenuIsBadParams() {
        albumMenu(1);
        requests.albuminfo(request("albuminfo", radio, "album_id:1"));

        Request other = request("albuminfo", squeezer, "item_id:3");
        requests.albuminfo(other);

        assertThat(other.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        verify(renderer, never()).render(any(), any(), same(other));
    }

    @Test
    void requestWithoutConnectionHasNoFollowUp() {
        // JSON-RPC: no connection (unlike Perl, see ClientConnection)
        albumMenu(1);
        requests.albuminfo(request("albuminfo", null, "album_id:1"));

        Request followUp = request("albuminfo", null, "item_id:3");
        requests.albuminfo(followUp);

        assertThat(followUp.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void artistAndFolderInfoFollowUpPerConnection() {
        DisplayEntry.Folder artistMenu = folder("artist");
        when(infoMenus.menu(any(), eq(new Subject.Artist(7)))).thenReturn(Optional.of(artistMenu));
        DisplayEntry.Folder folderMenu = folder("folder");
        when(infoMenus.menu(any(), eq(new Subject.MusicFolder(9)))).thenReturn(Optional.of(folderMenu));

        requests.artistinfo(request("artistinfo", radio, "artist_id:7"));
        requests.folderinfo(request("folderinfo", radio, "folder_id:9"));

        Request artistFollowUp = request("artistinfo", radio, "item_id:1");
        requests.artistinfo(artistFollowUp);
        Request folderFollowUp = request("folderinfo", radio, "item_id:1");
        requests.folderinfo(folderFollowUp);
        Request otherFolder = request("folderinfo", squeezer, "item_id:1");
        requests.folderinfo(otherFolder);

        verify(renderer).render(eq("artistinfo"), same(artistMenu), same(artistFollowUp));
        verify(renderer).render(eq("folderinfo"), same(folderMenu), same(folderFollowUp));
        assertThat(otherFolder.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void genreYearAndPlaylistInfoHaveNoFollowUp() {
        // Perl: GenreInfo, YearInfo, PlaylistInfo cliQuery — unless ($url || $id) { setStatusBadParams }
        when(infoMenus.menu(any(), eq(new Subject.Genre(4)))).thenReturn(Optional.of(folder("genre")));
        when(infoMenus.menu(any(), eq(new Subject.Year(1999)))).thenReturn(Optional.of(folder("year")));
        when(infoMenus.menu(any(), eq(new Subject.Playlist(5)))).thenReturn(Optional.of(folder("playlist")));

        requests.genreinfo(request("genreinfo", radio, "genre_id:4"));
        requests.yearinfo(request("yearinfo", radio, "year:1999"));
        requests.playlistinfo(request("playlistinfo", radio, "playlist_id:5"));

        Request genreFollowUp = request("genreinfo", radio, "item_id:1");
        requests.genreinfo(genreFollowUp);
        Request yearFollowUp = request("yearinfo", radio, "item_id:1");
        requests.yearinfo(yearFollowUp);
        Request playlistFollowUp = request("playlistinfo", radio, "item_id:1");
        requests.playlistinfo(playlistFollowUp);

        assertThat(genreFollowUp.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(yearFollowUp.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(playlistFollowUp.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    /** An id that is no number names nothing: bad params, as for an unknown one (before: albuminfo "abc" was id 0) */
    @Test
    void anIdThatIsNoNumberIsBadParams() {
        Request album = request("albuminfo", radio, "album_id:abc");
        requests.albuminfo(album);
        Request year = request("yearinfo", radio, "year:abc");
        requests.yearinfo(year);

        assertThat(album.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(year.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        verifyNoInteractions(infoMenus);
    }

    @Test
    void anUnknownSubjectIsBadParams() {
        when(infoMenus.menu(any(), any())).thenReturn(Optional.empty());
        Request request = request("genreinfo", radio, "genre_id:4");
        requests.genreinfo(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        verify(renderer, never()).render(any(), any(), any());
    }

    @Test
    void trackInfoPlaylistActsOnTheMenuOfItsOwnConnection() {
        Player player = mock(Player.class);
        DisplayEntry.Folder menu = folder("track");
        when(infoMenus.track(any(), any(TrackSubject.class))).thenReturn(Optional.of(new TrackMenu(menu, Optional.empty())));
        requests.trackinfo(request("trackinfo", radio, player, "track_id:1"));

        Request own = request("trackinfo", radio, player, "_method:add", "item_id:2");
        requests.trackinfoPlaylist(own);
        Request other = request("trackinfo", squeezer, player, "_method:add", "item_id:2");
        requests.trackinfoPlaylist(other);

        verify(renderer).render(eq("trackinfo"), same(menu), same(own));
        assertThat(other.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void trackInfo_theParametersBecomeTheSubject() {
        Player player = mock(Player.class);
        DisplayEntry.Folder menu = folder("track");
        TrackSubject subject = new TrackSubject(OptionalLong.of(1), Optional.of("file:///a.mp3"), OptionalInt.of(3),
                true, "lib");
        when(infoMenus.track(any(), eq(subject))).thenReturn(Optional.of(new TrackMenu(menu, Optional.empty())));

        Request request = request("trackinfo", radio, player, "track_id:1", "url:file:///a.mp3", "playlist_index:3",
                "context:playlist", "library_id:lib");
        requests.trackinfo(request);

        verify(renderer).render(eq("trackinfo"), same(menu), same(request), eq(0));
        assertThat(request.getParam("track_id")).isEqualTo("1");
    }

    @Test
    void trackInfoInPlaylistMenuModeReservesPlayQueueActionSlots() {
        Player player = mock(Player.class);
        DisplayEntry.Folder menu = folder("track");
        when(infoMenus.track(any(), any(TrackSubject.class))).thenReturn(Optional.of(new TrackMenu(menu, Optional.empty())));

        Request request = request("trackinfo", radio, player, "track_id:1", "playlist_index:0", "context:playlist", "menu:1");
        requests.trackinfo(request);

        verify(renderer).render(eq("trackinfo"), same(menu), same(request), eq(PlayQueueEntries.ACTION_SLOTS));
    }

    /** Perl: the track of the queue becomes the request's track (track_id and url), for the actions of the menu */
    @Test
    void trackInfo_theTrackOfTheQueueBecomesTheRequestsTrack() {
        Player player = mock(Player.class);
        Track queued = new Track();
        queued.setId(3L);
        queued.setUrl("file:///q.mp3");
        when(infoMenus.track(any(), any(TrackSubject.class)))
                .thenReturn(Optional.of(new TrackMenu(folder("track"), Optional.of(queued))));

        Request request = request("trackinfo", radio, player, "playlist_index:2");
        requests.trackinfo(request);

        assertThat(request.getParams().get("track_id")).isEqualTo(3L);
        assertThat(request.getParam("url")).isEqualTo("file:///q.mp3");
    }

    @Test
    void trackInfoWithoutATrackIsBadParams() {
        when(infoMenus.track(any(), any(TrackSubject.class))).thenReturn(Optional.empty());

        Request request = request("trackinfo", radio, mock(Player.class), "playlist_index:0");
        requests.trackinfo(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }
}
