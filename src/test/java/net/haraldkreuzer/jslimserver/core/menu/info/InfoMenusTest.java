package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.Subject;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackSubject;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The info menus by what they are about: the id becomes the subject of the menu (Perl: the lookup of cliQuery) */
class InfoMenusTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final ArtistInfoMenu artistInfo = mock(ArtistInfoMenu.class);
    private final AlbumInfoMenu albumInfo = mock(AlbumInfoMenu.class);
    private final GenreInfoMenu genreInfo = mock(GenreInfoMenu.class);
    private final YearInfoMenu yearInfo = mock(YearInfoMenu.class);
    private final PlaylistInfoMenu playlistInfo = mock(PlaylistInfoMenu.class);
    private final FolderInfoMenu folderInfo = mock(FolderInfoMenu.class);
    private final TrackInfoMenu trackInfo = mock(TrackInfoMenu.class);
    private final StreamInfoMenu streamInfo = mock(StreamInfoMenu.class);
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final RemoteTitles remoteTitles = new RemoteTitles(remoteTracks, TestProtocols.HANDLERS, e -> { });
    private final SystemInfoMenu systemInfo = mock(SystemInfoMenu.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final TrackService trackService = mock(TrackService.class);
    private final PlayerQueries queries = mock(PlayerQueries.class);

    private final Player player = mock(Player.class);
    private final MenuContext context = new MenuContext(player, false);
    private final DisplayEntry.Folder menu = new DisplayEntry.Folder(MenuText.text("menu"), List.of());

    private InfoMenus infoMenus;

    @BeforeEach
    void setUp() {
        when(player.id()).thenReturn(ID);
        infoMenus = new InfoMenus(systemInfo, artistInfo, albumInfo, genreInfo, yearInfo, playlistInfo, folderInfo,
                trackInfo, streamInfo, catalog, trackService, queries, remoteTitles);
    }

    private static Track track(long id, String url, String contentType) {
        Track track = new Track();
        track.setId(id);
        track.setUrl(url);
        track.setContent_type(contentType);
        return track;
    }

    @Test
    void theMenuOfTheArtistOfTheId_noneForAnUnknownOne() {
        Contributor artist = new Contributor();
        when(catalog.contributor(7L)).thenReturn(Optional.of(artist));
        when(artistInfo.menu(context, artist)).thenReturn(menu);

        assertThat(infoMenus.menu(context, new Subject.Artist(7))).containsSame(menu);
        assertThat(infoMenus.menu(context, new Subject.Artist(8))).isEmpty();
    }

    @Test
    void theAlbumWithTheListItWasChosenFrom() {
        Album album = new Album();
        when(catalog.album(3L)).thenReturn(Optional.of(album));
        DisplayEntry.ListScope scope = new DisplayEntry.ListScope(5L, null, 1999, null);
        when(albumInfo.menu(context, new AlbumInfoMenu.About(album, scope))).thenReturn(menu);

        assertThat(infoMenus.menu(context, new Subject.Album(3, scope))).containsSame(menu);
        assertThat(infoMenus.menu(context, new Subject.Album(4, scope))).isEmpty();
    }

    @Test
    void genreYearAndMusicFolder() {
        Genre genre = new Genre();
        when(catalog.genre(4L)).thenReturn(Optional.of(genre));
        when(genreInfo.menu(context, genre)).thenReturn(menu);
        DisplayEntry.Folder year = new DisplayEntry.Folder(MenuText.text("year"), List.of());
        when(yearInfo.menu(context, 1999)).thenReturn(year);
        DisplayEntry.Folder folder = new DisplayEntry.Folder(MenuText.text("folder"), List.of());
        when(folderInfo.menu(context, new DisplayEntry.Playable.MusicFolder(9))).thenReturn(folder);

        assertThat(infoMenus.menu(context, new Subject.Genre(4))).containsSame(menu);
        assertThat(infoMenus.menu(context, new Subject.Genre(5))).isEmpty();
        assertThat(infoMenus.menu(context, new Subject.Year(1999))).containsSame(year);
        assertThat(infoMenus.menu(context, new Subject.MusicFolder(9))).containsSame(folder);
    }

    /** Unlike Perl (find('Playlist', $id) takes any row of the tracks): a song has no playlist info */
    @Test
    void thePlaylistOfTheId_noneForASong() {
        Track playlist = track(5, "file:///music/mix.m3u", "ssp");
        when(catalog.track(5L)).thenReturn(Optional.of(playlist));
        when(catalog.track(6L)).thenReturn(Optional.of(track(6, "file:///music/song.mp3", "mp3")));
        when(playlistInfo.menu(context, playlist)).thenReturn(menu);

        assertThat(infoMenus.menu(context, new Subject.Playlist(5))).containsSame(menu);
        assertThat(infoMenus.menu(context, new Subject.Playlist(6))).isEmpty();
    }

    @Test
    void theSystemInformation() {
        when(systemInfo.menu(context, null)).thenReturn(menu);
        assertThat(infoMenus.system(context)).isSameAs(menu);
    }

    // the track info (Perl: Slim::Menu::TrackInfo cliQuery)

    private TrackSubject subject(Long id, String url, Integer index) {
        return new TrackSubject(id != null ? OptionalLong.of(id) : OptionalLong.empty(), Optional.ofNullable(url),
                index != null ? OptionalInt.of(index) : OptionalInt.empty(), false, null);
    }

    private void menuFor(Track track) {
        when(trackInfo.menu(eq(context), any())).thenAnswer(invocation ->
                ((TrackInfoMenu.About) invocation.getArgument(1)).track() == track ? menu : null);
    }

    @Test
    void theTrackOfTheId() {
        Track track = track(1, "file:///a.mp3", "mp3");
        when(trackService.find(1L)).thenReturn(track);
        menuFor(track);

        Optional<TrackMenu> shown = infoMenus.track(context, subject(1L, null, 2));

        assertThat(shown).contains(new TrackMenu(menu, Optional.empty()));
        verify(queries, never()).queued(any(), anyInt());
    }

    @Test
    void anUnknownIdTriesTheUrl() {
        Track track = track(1, "file:///a.mp3", "mp3");
        when(trackService.findTrack("file:///a.mp3")).thenReturn(track);
        menuFor(track);

        assertThat(infoMenus.track(context, subject(9L, "file:///a.mp3", null))).contains(new TrackMenu(menu, Optional.empty()));
    }

    /** Perl: "special case-- playlist_index given but no trackId" — the entry of the queue, before the url */
    @Test
    void withoutAnIdTheEntryOfTheQueue_beforeTheUrl() {
        Track queued = track(3, "file:///q.mp3", "mp3");
        when(queries.queued(ID, 2)).thenReturn(Optional.of(new LibraryTrack(3, queued.getUrl())));
        when(trackService.find(3L)).thenReturn(queued);
        menuFor(queued);

        assertThat(infoMenus.track(context, subject(null, "file:///a.mp3", 2)))
                .contains(new TrackMenu(menu, Optional.of(queued)));
        verify(trackService, never()).findTrack(any());
    }

    /** Perl: "sometimes we get a $trackId which wouldn't return a valid track object" — the queue last */
    @Test
    void anUnknownIdWithoutUrlTheEntryOfTheQueue() {
        Track queued = track(3, "file:///q.mp3", "mp3");
        when(queries.queued(ID, 2)).thenReturn(Optional.of(new LibraryTrack(3, queued.getUrl())));
        when(trackService.find(3L)).thenReturn(queued);
        menuFor(queued);

        assertThat(infoMenus.track(context, subject(9L, null, 2))).contains(new TrackMenu(menu, Optional.of(queued)));
    }

    @Test
    void noTrack_noMenu() {
        when(queries.queued(ID, 2)).thenReturn(Optional.empty());

        assertThat(infoMenus.track(context, subject(9L, null, 2))).isEmpty();
        assertThat(infoMenus.track(context, subject(null, null, null))).isEmpty();
        // the queue only with a player
        assertThat(infoMenus.track(new MenuContext(null, false), subject(null, null, 2))).isEmpty();
    }

    @Test
    void theTrackInPlaylistContextWithItsIndexAndLibrary() {
        Track track = track(1, "file:///a.mp3", "mp3");
        when(trackService.find(1L)).thenReturn(track);
        when(trackInfo.menu(context, new TrackInfoMenu.About(track, OptionalInt.of(4), "lib"))).thenReturn(menu);

        TrackSubject subject = new TrackSubject(OptionalLong.of(1), Optional.empty(), OptionalInt.of(4), true, "lib");
        assertThat(infoMenus.track(context, subject).map(TrackMenu::menu)).containsSame(menu);
    }

    @Test
    void theStreamOfTheQueueWithWhatItsHandlerTells() {
        RemoteEntry station = new RemoteEntry("http://radio.example/live", "My Station", "http://x.org/logo.png", 0);
        remoteTitles.entered(station);
        remoteTitles.streamOpened(station.url(), "icy", "mp3", 128_000);
        remoteTitles.titleChanged(ID, station.url(), "Portishead - Roads");
        when(queries.queued(ID, 2)).thenReturn(Optional.of(station));
        when(streamInfo.menu(eq(context), any())).thenReturn(menu);

        Optional<TrackMenu> shown = infoMenus.track(context, TrackSubject.queued(2));

        RemoteTrack known = remoteTracks.fetch(station.url());
        assertThat(shown).contains(new TrackMenu(menu, Optional.of(known)));
        verify(streamInfo).menu(context, new StreamInfoMenu.About(known, "My Station", new RemoteMetadata("Portishead",
                "Roads", null, "http://x.org/logo.png", "MP3 Radio", 128_000), OptionalInt.empty()));

        // asked for by the id the queue gave: the same stream
        when(trackService.find(known.getId())).thenReturn(known);
        assertThat(infoMenus.track(context, TrackSubject.of(known.getId())).map(TrackMenu::menu)).containsSame(menu);
    }
}
