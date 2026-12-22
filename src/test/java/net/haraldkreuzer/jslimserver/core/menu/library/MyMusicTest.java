package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.AlbumList;
import net.haraldkreuzer.jslimserver.core.library.ArtistList;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import net.haraldkreuzer.jslimserver.core.library.GenreList;
import net.haraldkreuzer.jslimserver.core.library.IndexBar;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.PlaylistList;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.YearList;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What the lists of My Music show (Perl: the feeds of Slim::Menu::BrowseLibrary). */
class MyMusicTest {

    private final AlbumList albums = mock(AlbumList.class);
    private final ArtistList artists = mock(ArtistList.class);
    private final TrackList tracks = mock(TrackList.class);
    private final LibraryFolders libraryFolders = mock(LibraryFolders.class);
    private final PlaylistService playlists = mock(PlaylistService.class);
    private LibrarySettings settings = LibrarySettings.DEFAULTS;
    private final MyMusic myMusic;

    private static final MenuContext NO_PLAYER = new MenuContext(null, true);
    private static final ListPage.Range ALL = new ListPage.Range(0L, 200L);

    MyMusicTest() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(LibrarySettings.AREA)).thenAnswer(invocation -> settings);
        ContributorService contributors = mock(ContributorService.class);
        when(contributors.rolesInArtists()).thenReturn(List.of());
        when(libraryFolders.mediaDirs()).thenReturn(List.of("C:/music"));
        when(artists.index(any())).thenReturn(IndexBar.of(List.of()));
        when(albums.index(any(), any())).thenReturn(Optional.empty());
        myMusic = new MyMusic(albums, artists, mock(GenreList.class), mock(YearList.class), tracks,
                mock(PlaylistList.class), playlists, mock(MusicFolders.class), contributors, store,
                mock(PlayerSettingsService.class), libraryFolders, new MediaUrls(TestProtocols.HANDLERS));
    }

    private static String text(MenuText t) {
        return switch (t) {
            case MenuText.Literal l -> l.text();
            case MenuText.Token k -> k.key();
            default -> t.toString();
        };
    }

    private List<BrowseNode> entries(LibraryRef ref) {
        return myMusic.open(ref, NO_PLAYER).page(ALL).items();
    }

    private void twoArtists() {
        when(artists.page(any(), any())).thenReturn(new ListPage<>(List.of(
                new ArtistList.Artist(1, "Kasabian", "K"), new ArtistList.Artist(2, "Muse", "M")), 2));
    }

    @Test
    void theAlbumArtistsEndWithAllAlbumsThatAlsoListTheArtistsWithoutAlbums() {
        twoArtists();
        LibraryFilter albumArtists = LibraryFilter.NONE.withRoles(List.of(ContributorRole.ALBUMARTIST));

        List<BrowseNode> items = entries(new LibraryRef.Artists(albumArtists, null));

        assertThat(items).hasSize(3);
        LibraryEntry kasabian = (LibraryEntry) items.getFirst();
        assertThat(kasabian.object()).isEqualTo(new LibraryObject.Artist(1, "Kasabian"));
        assertThat(kasabian.sortKey()).isEqualTo("K");
        assertThat(kasabian.opens()).isEqualTo(new LibraryRef.Albums(albumArtists.withArtist(1L), null, null));
        assertThat(kasabian.plays()).isEqualTo(new LibraryRef.Tracks(albumArtists.withArtist(1L), TrackSort.ALBUMTRACK, null));

        LibraryEntry all = (LibraryEntry) items.get(2);
        assertThat(text(all.title())).isEqualTo("ALL_ALBUMS");
        assertThat(all.opens().filter().onlineArtists()).isTrue();
    }

    @Test
    void aSearchOfArtistsEndsWithTheSongsOfTheArtistsFound() {
        twoArtists();
        List<BrowseNode> items = entries(new LibraryRef.Artists(LibraryFilter.NONE, "the beatles"));

        LibraryEntry allSongs = (LibraryEntry) items.get(2);
        assertThat(allSongs.object()).isInstanceOf(LibraryObject.AllSongsFound.class);
        assertThat(((LibraryObject.AllSongsFound) allSongs.object()).found()).isEqualTo(2);
        LibraryRef.Tracks songs = (LibraryRef.Tracks) allSongs.plays();
        // Perl: (searchStringSplit($search))[0] — the search is one term, at the start of a word of the name
        assertThat(songs.search()).isEqualTo(new LibraryRef.TrackSearch.Patterns(LibraryRef.SearchField.ARTIST,
                List.of("THE BEATLES%", "% THE BEATLES%")));
    }

    private AlbumList.Album album(long id, String title, List<Named> artistsOfAlbum) {
        return new AlbumList.Album(id, title, title, 2006, "ab9d3250", null, null, false, null, 9L, "Placebo", "M",
                artistsOfAlbum);
    }

    @Test
    void anAlbumShowsItsArtistsOnlyWhenTheListIsNotOfOneArtist() {
        when(albums.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(
                album(5, "Meds", List.of(new Named(9, "Placebo"), new Named(10, "Alison Mosshart")))), 1));

        LibraryEntry meds = (LibraryEntry) entries(new LibraryRef.Albums(LibraryFilter.NONE, null, null)).getFirst();
        assertThat(text(meds.line2())).isEqualTo("Placebo, Alison Mosshart");
        assertThat(meds.image()).isEqualTo(new Image.Cover("ab9d3250"));
        // the LMS plays a track of the album with sort:albumtrack
        assertThat(meds.opens()).isEqualTo(new LibraryRef.Tracks(LibraryFilter.NONE.withAlbum(5L), TrackSort.ALBUMTRACK,
                null));

        LibraryEntry ofArtist = (LibraryEntry) entries(new LibraryRef.Albums(LibraryFilter.NONE.withArtist(9L), null,
                null)).getFirst();
        assertThat(ofArtist.line2()).isNull();
    }

    @Test
    void theAlbumsOfAFilterEndWithAllSongsButNotTheNewOnes() {
        when(albums.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(album(5, "Meds", null),
                album(6, "Empire", null)), 2));
        LibraryFilter ofYear = LibraryFilter.NONE.withYear(2006);

        List<BrowseNode> items = entries(new LibraryRef.Albums(ofYear, null, null));
        assertThat(items).hasSize(3);
        assertThat(((LibraryEntry) items.get(2)).object()).isEqualTo(new LibraryObject.AllSongs());

        assertThat(entries(new LibraryRef.Albums(ofYear, AlbumSort.NEW, null))).hasSize(2);
        assertThat(entries(new LibraryRef.Albums(LibraryFilter.NONE, null, null))).hasSize(2);
    }

    private static TrackTagRow row(long id, String title, String artist, String album, String coverid) {
        return new TrackTagRow(id, title, title, 30L, 200.0, 1, 2006, "flc", null, null, 1000L, "1", null, null, null,
                44100, 2, 16, "file:///" + id + ".flac", null, false, coverid, null, null, null, null, null, artist, 9L,
                album, album, null, coverid, false, null);
    }

    @Test
    void aTrackOfAListOverAlbumsShowsArtistAndAlbumAndItsCover() {
        Map<ContributorRole, List<Named>> credits = new LinkedHashMap<>();
        credits.put(ContributorRole.ALBUMARTIST, List.of(new Named(1, "Various Artists")));
        credits.put(ContributorRole.ARTIST, List.of(new Named(9, "Placebo")));
        when(tracks.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(
                new TrackList.Track(row(7, "Meds", "Placebo", "Meds", "ab9d3250"), credits, List.of(), List.of())), 1));

        TrackEntry meds = (TrackEntry) entries(new LibraryRef.Tracks(LibraryFilter.NONE.withYear(2006),
                TrackSort.ALBUMTRACK, null)).getFirst();

        // the artist beside the album artist is the track artist (Perl: bug 17340, tag A)
        assertThat(text(meds.line2())).isEqualTo("Placebo - Meds");
        assertThat(meds.image()).isEqualTo(new Image.Cover("ab9d3250"));
        assertThat(meds.listIndex()).isZero();
        assertThat(meds.url()).isEqualTo("file:///7.flac");
    }

    /** Unlike Perl (a regex on the joined ids): the album artist 19 is not the artist 9 */
    @Test
    void theAlbumArtistStandsForTheArtistOnlyWithTheSameId() {
        Map<ContributorRole, List<Named>> credits = new LinkedHashMap<>();
        credits.put(ContributorRole.ALBUMARTIST, List.of(new Named(19, "Various Artists")));
        when(tracks.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(
                new TrackList.Track(row(7, "Meds", "Placebo", "Meds", "ab9d3250"), credits, List.of(), List.of())), 1));

        TrackEntry meds = (TrackEntry) entries(new LibraryRef.Tracks(LibraryFilter.NONE.withYear(2006),
                TrackSort.ALBUMTRACK, null)).getFirst();
        assertThat(text(meds.line2())).isEqualTo("Placebo - Meds");
    }

    /** Perl: _playlistTracks — play_index counts every entry of the playlist, also a stream not listed here */
    @Test
    void aStreamInAPlaylistKeepsThePlayIndexOfTheTracksAfterIt() {
        Track playlist = new Track();
        playlist.setId(50L);
        Track meds = new Track();
        meds.setId(7L);
        when(playlists.find(50L)).thenReturn(Optional.of(playlist));
        when(playlists.tracks(playlist)).thenReturn(List.of(mock(LibraryItem.class), meds));
        when(tracks.all(any(), any(), any())).thenReturn(List.of(
                new TrackList.Track(row(7, "Meds", "Placebo", "Meds", "ab9d3250"), Map.of(), List.of(), List.of())));

        List<BrowseNode> items = entries(new LibraryRef.PlaylistTracks(LibraryFilter.NONE.withPlaylist(50L), false));
        assertThat(items).hasSize(1);
        assertThat(((TrackEntry) items.getFirst()).listIndex()).isEqualTo(1);
    }

    @Test
    void aRemoteTrackInAPlaylistIsListedWithItsTitleAndPlayIndex() {
        Track playlist = new Track();
        playlist.setId(51L);
        Track meds = new Track();
        meds.setId(7L);
        RemoteTrack radio = new RemoteTracks().updateOrCreate("http://radio.example/swr3.mp3");
        radio.describe("SWR3", "http://radio.example/logo.png");
        when(playlists.find(51L)).thenReturn(Optional.of(playlist));
        when(playlists.tracks(playlist)).thenReturn(List.of(radio, meds));
        when(tracks.all(any(), any(), any())).thenReturn(List.of(
                new TrackList.Track(row(7, "Meds", "Placebo", "Meds", "ab9d3250"), Map.of(), List.of(), List.of())));

        List<BrowseNode> items = entries(new LibraryRef.PlaylistTracks(LibraryFilter.NONE.withPlaylist(51L), false));
        assertThat(items).hasSize(2);
        TrackEntry streamEntry = (TrackEntry) items.getFirst();
        assertThat(text(streamEntry.title())).isEqualTo("SWR3");
        assertThat(streamEntry.url()).isEqualTo("http://radio.example/swr3.mp3");
        assertThat(streamEntry.image()).isEqualTo(new Image.Url("http://radio.example/logo.png"));
        assertThat(streamEntry.listIndex()).isZero();
        assertThat(((TrackEntry) items.get(1)).listIndex()).isEqualTo(1);
    }

    @Test
    void theTracksOfAnAlbumHaveNoSecondLine() {
        when(tracks.page(any(), any(), any(), any())).thenReturn(new ListPage<>(List.of(
                new TrackList.Track(row(7, "Meds", "Placebo", "Meds", "ab9d3250"), Map.of(), List.of(), List.of())), 1));

        TrackEntry meds = (TrackEntry) entries(new LibraryRef.Tracks(LibraryFilter.NONE.withAlbum(5L),
                TrackSort.TRACKNUM, null)).getFirst();
        assertThat(meds.line2()).isNull();
        assertThat(meds.image()).isNull();
    }

    @Test
    void tracksWithoutAnyConditionAreAnInvalidRequest() {
        LibraryList list = myMusic.open(new LibraryRef.Tracks(LibraryFilter.NONE, null, null), NO_PLAYER);
        assertThat(text(list.title())).startsWith("Invalid request");
        assertThat(list.paged()).isFalse();
        assertThat(list.page(ALL).items()).isEmpty();
    }

    @Test
    void theSearchOffersArtistsAlbumsSongsAndPlaylists() {
        LibraryList list = myMusic.open(new LibraryRef.Search(LibraryFilter.NONE), NO_PLAYER);
        assertThat(text(list.title())).isEqualTo("SEARCH");
        assertThat(list.page(ALL).items()).extracting(i -> ((BrowseNode.LibrarySearch) i).recent())
                .containsExactly("ARTISTS", "ALBUMS", "SONGS", "PLAYLISTS");
        assertThat(MyMusic.searched(new LibraryRef.Tracks(LibraryFilter.NONE, null, null), "love"))
                .isEqualTo(new LibraryRef.Tracks(LibraryFilter.NONE, null, new LibraryRef.TrackSearch.Words("love")));
    }

    @Test
    void theNodesFollowTheUnifiedArtistsList() {
        assertThat(myMusic.nodes(NO_PLAYER)).extracting(MyMusic.Node::id).contains("myMusicArtistsAlbumArtists",
                "myMusicArtistsAllArtists", "myMusicMusicFolder").doesNotContain("myMusicArtists");

        settings = settings.withBrowse(settings.browse().withUnifiedArtistsList(true));
        assertThat(myMusic.nodes(NO_PLAYER)).extracting(MyMusic.Node::id).contains("myMusicArtists")
                .doesNotContain("myMusicArtistsAlbumArtists");
        assertThat(myMusic.registeredNodes()).hasSize(10);
    }

    @Test
    void theSongsOfASearchWithinWordsTakeThePatternOfTheSubstring() {
        when(artists.page(any(), any())).thenReturn(new ListPage<>(List.of(
                new ArtistList.Artist(1, "The Byrds", "B"), new ArtistList.Artist(2, "The Knack", "K")), 2));
        settings = settings.withBrowse(settings.browse().withSearchSubstring(true));
        LibraryEntry allSongs = (LibraryEntry) entries(new LibraryRef.Artists(LibraryFilter.NONE, "the")).get(2);
        assertThat(((LibraryRef.Tracks) allSongs.plays()).search())
                .isEqualTo(new LibraryRef.TrackSearch.Patterns(LibraryRef.SearchField.ARTIST, List.of("%THE%")));
    }
}
