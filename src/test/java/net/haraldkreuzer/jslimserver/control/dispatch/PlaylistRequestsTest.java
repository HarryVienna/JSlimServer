package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.LibraryNames;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.queue.LibraryPlayback;
import net.haraldkreuzer.jslimserver.core.queue.SearchShuffle;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.control.dispatch.QueueItemResolver.Found;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** The LMS forms of loading, adding and inserting become the core's commands (group B2). */
class PlaylistRequestsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:ee:ee:ee");
    private static final List<QueueItem> ITEMS = List.of(new LibraryTrack(1, "file:///a.flac"));

    private final PlayerControl control = mock(PlayerControl.class);
    private final QueueItemResolver resolver = mock(QueueItemResolver.class);
    private final RequestNotifier notifier = mock(RequestNotifier.class);
    private final UrlItems urlItems = mock(UrlItems.class);
    private final LibraryTracks libraryTracks = mock(LibraryTracks.class);
    private final PlaylistService playlistService = mock(PlaylistService.class);
    private final LibraryPlayback libraryPlayback = new LibraryPlayback(libraryTracks, mock(LibraryCatalog.class),
            mock(TrackService.class), playlistService);
    private final SearchShuffle searchShuffle = mock(SearchShuffle.class);
    private final PlaylistRequests requests = new PlaylistRequests(new RequestCommands(control), resolver, urlItems,
            libraryPlayback, mock(LibraryNames.class), searchShuffle, mock(LibraryScan.class),
            notifier, TestTexts.TRANSLATIONS, mock(PlaylistPopups.class));
    private final Player client = mock(Player.class);
    private final Playback playback = mock(Playback.class);

    @BeforeEach
    void setUp() {
        when(client.id()).thenReturn(ID);
        when(client.playback()).thenReturn(Optional.of(playback));
        when(resolver.toItems(any())).thenReturn(ITEMS);
        when(resolver.itemsOf(any())).thenReturn(ITEMS);
    }

    private Request withClient(String sub, Map<String, Object> params) {
        return new Request(client, Operation.of("playlist", sub, false), new HashMap<>(params));
    }

    @Test
    void loadtracksOfASavedPlaylistLoadsItWithTheIndex() {
        Track saved = new Track();
        when(resolver.search("playlist.id=7")).thenReturn(new Found(List.of(new Track()), saved, Optional.empty()));
        Request request = withClient("loadtracks", Map.of("_what", "playlist.id=7", "_index", "2"));

        requests.playlistTracks(request);

        verify(control).executeAnnounced(ID, new PlayerCommand.Load(ITEMS, 2, saved, false, Origin.LIBRARY));
        assertThat(request.getResult("index")).isEqualTo(0);
        // the alarm sees the jump (F6)
        verify(notifier).notify(eq(client),eq(Operation.of("playlist", "jump", false)), any());
    }

    @Test
    void addtracksAnswersThePositionOfTheFirstNewEntry() {
        when(resolver.search("album.id=5")).thenReturn(new Found(List.of(new Track()), null, Optional.empty()));
        when(playback.count()).thenReturn(4);
        Request request = withClient("addtracks", Map.of("_what", "album.id=5"));

        requests.playlistTracks(request);

        verify(control).executeAnnounced(ID, new PlayerCommand.Add(ITEMS, Origin.LIBRARY));
        assertThat(request.getResult("index")).isEqualTo(4);
    }

    /** Perl: playlistXtracksCommand — the tracks of a search shuffled as the search tells */
    @Test
    void loadtracksShufflesASearchAsItTells() {
        List<TrackItem> found = List.of(new Track(), new Track());
        List<TrackItem> shuffled = List.of(new Track());
        when(resolver.search("contributor.namesearch=placebo"))
                .thenReturn(new Found(found, null, Optional.of(SearchShuffle.By.ALBUM)));
        when(searchShuffle.shuffled(found, SearchShuffle.By.ALBUM)).thenReturn(shuffled);

        requests.playlistTracks(withClient("loadtracks", Map.of("_what", "contributor.namesearch=placebo")));

        verify(resolver).itemsOf(shuffled);
    }

    /** Perl: playlistcontrolCommand — the parameters of a search become the choice of the library */
    @Test
    void playlistcontrolChoosesFromTheLibrary() {
        Track t1 = track(1);
        Track t2 = track(2);
        when(libraryTracks.of(any())).thenReturn(List.of(t1, t2));

        Request request = new Request(client, Operation.of("playlistcontrol", false), new HashMap<>(Map.of(
                "cmd", "add", "genre_id", "3,4", "artist_id", "7", "album_id", "5", "year", "2006",
                "sort", "yearalbum", "role_id", "COMPOSER")));
        requests.playlistcontrol(request);

        ArgumentCaptor<LibrarySelection> selection = ArgumentCaptor.forClass(LibrarySelection.class);
        verify(libraryTracks).of(selection.capture());
        assertThat(selection.getValue().genreIds()).containsExactly(3L, 4L);
        assertThat(selection.getValue().artistId()).isEqualTo(7L);
        assertThat(selection.getValue().albumId()).isEqualTo(5L);
        assertThat(selection.getValue().year()).isEqualTo(2006);
        assertThat(selection.getValue().roles()).containsExactly(ContributorRole.COMPOSER);
        assertThat(selection.getValue().order()).isEqualTo(LibrarySelection.Order.YEAR_FIRST);
        verify(control).executeAnnounced(ID, new PlayerCommand.Add(
                List.of(new LibraryTrack(1, "file:///1.flac"), new LibraryTrack(2, "file:///2.flac")), Origin.LIBRARY));
        assertThat(request.getResult("count")).isEqualTo(2);
    }

    /** Perl: playlistcontrolCommand playlist_name / playlist_id — its entries, read once; count is their number */
    @Test
    void playlistcontrolLoadsTheSavedPlaylistOfTheName() {
        Track saved = new Track();
        saved.setId(7L);
        saved.setTitle("Mix");
        List<LibraryItem> entries = List.of(track(1), track(2), track(3));
        when(playlistService.byTitle("Mix")).thenReturn(Optional.of(saved));
        when(playlistService.tracks(saved)).thenReturn(entries);

        Request request = new Request(client, Operation.of("playlistcontrol", false), new HashMap<>(Map.of(
                "cmd", "load", "playlist_name", "Mix")));
        requests.playlistcontrol(request);

        verify(playlistService).tracks(saved);
        verify(control).executeAnnounced(ID, new PlayerCommand.Load(
                List.of(new LibraryTrack(1, "file:///1.flac"), new LibraryTrack(2, "file:///2.flac"),
                        new LibraryTrack(3, "file:///3.flac")),
                null, saved, false, Origin.LIBRARY));
        assertThat(request.getResult("count")).isEqualTo(3);
    }

    private static Track track(long id) {
        Track t = new Track();
        t.setId(id);
        t.setUrl("file:///" + id + ".flac");
        return t;
    }

    @Test
    void addOfAnItemWithPlayIndexAddsAndJumps() {
        when(urlItems.ofItem("http://example.com/s.mp3", null, false))
                .thenReturn(new UrlItems.Item("http://example.com/s.mp3", ITEMS));
        Request request = withClient("add", Map.of("_item", "http://example.com/s.mp3", "play_index", "0"));

        requests.playlistItem(request);

        var order = inOrder(control);
        order.verify(control).executeAnnounced(ID, new PlayerCommand.Add(ITEMS, Origin.ITEM));
        order.verify(control).executeAnnounced(ID, new PlayerCommand.Jump(0, false, false));
        assertThat(request.getParamsCopy()).containsEntry("_item", "http://example.com/s.mp3");
    }

    @Test
    void playOfAnItemLoadsFromTheFirstPosition() {
        when(urlItems.ofItem(eq("/music/a.flac"), any(), anyBoolean())).thenReturn(new UrlItems.Item("/music/a.flac",
                List.of()));

        requests.playlistItem(withClient("play", Map.of("_item", "/music/a.flac", "noplay", "1")));

        verify(control).executeAnnounced(eq(ID), argThat(c -> c instanceof PlayerCommand.Load l
                && l.start() == 0 && l.noPlay() && l.origin() == Origin.ITEM && l.savedPlaylist() == null));
    }

    /** Perl: a list of items (XMLBrowser) — the first is resolved, the others go into the queue as they are */
    @Test
    void playOfAListResolvesTheFirstAndAddsTheOthers() {
        QueueItem first = new LibraryTrack(1, "file:///a.flac");
        QueueItem other = new LibraryTrack(2, "file:///b.flac");
        when(urlItems.ofItem("file:///a.flac", null, false)).thenReturn(new UrlItems.Item("a.flac", List.of(first)));
        when(resolver.toItems(List.of("file:///b.flac"))).thenReturn(List.of(other));

        requests.playlistItem(withClient("play", Map.of("_item", List.of("file:///a.flac", "file:///b.flac"))));

        verify(control).executeAnnounced(ID, new PlayerCommand.Load(List.of(first, other), 0, null, false, Origin.ITEM));
    }

    /** Perl: playlist insert — what the item stands for goes after the current song; the answer names the path */
    @Test
    void insertOfAnItemInsertsWhatItStandsFor() {
        when(urlItems.ofItem("Mix", null, true)).thenReturn(new UrlItems.Item("D:/playlists/Mix.m3u", ITEMS));
        Request request = withClient("insert", Map.of("_item", "Mix"));

        requests.playlistItem(request);

        verify(control).executeAnnounced(ID, new PlayerCommand.Insert(ITEMS, Origin.ITEM));
        assertThat(request.getParamsCopy()).containsEntry("_item", "D:/playlists/Mix.m3u");
    }

    @Test
    void playOfADbUrlLoadsWhatItNames() {
        when(urlItems.ofDbUrl("db:album.title=70's%20Collection")).thenReturn(ITEMS);
        Request request = withClient("play", Map.of("_item", "db:album.title=70's%20Collection"));

        requests.playlistItem(request);

        // Perl: playlist playtracks listRef — the library's start, not the item's position 0
        verify(control).executeAnnounced(ID, new PlayerCommand.Load(ITEMS, null, null, false, Origin.LIBRARY));
        verify(urlItems, never()).ofItem(any(), any(), anyBoolean());
    }

    @Test
    void resumeOfADbUrlDoesNothing() {
        when(urlItems.ofDbUrl("db:genre.name=Rock")).thenReturn(ITEMS);

        requests.playlistItem(withClient("resume", Map.of("_item", "db:genre.name=Rock")));

        verifyNoInteractions(control);
    }

    /** Perl: playlistXalbumCommand — the tracks of the names, then as playlist …tracks */
    @Test
    void loadalbumLoadsAddalbumAddsDeletealbumRemoves() {
        when(resolver.byNames("Rock", "Placebo", "*", null)).thenReturn(List.of(new Track()));

        requests.playlistXalbum(withClient("loadalbum", Map.of("_genre", "Rock", "_artist", "Placebo", "_album", "*")));
        requests.playlistXalbum(withClient("addalbum", Map.of("_genre", "Rock", "_artist", "Placebo", "_album", "*")));
        requests.playlistXalbum(withClient("deletealbum", Map.of("_genre", "Rock", "_artist", "Placebo", "_album", "*")));

        verify(control).executeAnnounced(ID, new PlayerCommand.Load(ITEMS, null, null, false, Origin.LIBRARY));
        verify(control).executeAnnounced(ID, new PlayerCommand.Add(ITEMS, Origin.LIBRARY));
        verify(control).executeAnnounced(ID, new PlayerCommand.Remove(ITEMS));
    }

    /** Perl: playlistDeleteitemCommand — every entry the item stands for */
    @Test
    void deleteitemRemovesWhatTheItemStandsFor() {
        when(urlItems.toRemove("file:///a.flac")).thenReturn(ITEMS);

        Request request = withClient("deleteitem", Map.of("_item", "file:///a.flac"));
        requests.playlistDeleteitem(request);

        verify(control).executeAnnounced(ID, new PlayerCommand.Remove(ITEMS));
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }
}
