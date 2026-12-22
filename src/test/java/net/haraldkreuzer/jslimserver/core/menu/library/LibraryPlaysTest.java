package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.queue.LibraryPlayback;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.library.PathContents;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What an entry of My Music puts into the queue (Perl: XMLBrowser playItem with the actions of the feeds). */
class LibraryPlaysTest {

    private final LibraryTracks libraryTracks = mock(LibraryTracks.class);
    private final PathContents pathContents = mock(PathContents.class);
    private final UrlItems urlItems = mock(UrlItems.class);
    private final TrackService trackService = mock(TrackService.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final List<LibraryPlays.Observer> observers = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final ObjectProvider<LibraryPlays.Observer> observerProvider = mock(ObjectProvider.class);
    private final LibraryPlayback libraryPlayback = new LibraryPlayback(libraryTracks, mock(LibraryCatalog.class),
            trackService, mock(PlaylistService.class));
    private final LibraryPlays plays = new LibraryPlays(libraryPlayback, trackService, urlItems, mock(MyMusic.class),
            pathContents, TestProtocols.HANDLERS, control, observerProvider);

    /** with the real UrlItems: what a URL plays (streams are no tracks of the library) */
    private final LibraryPlays withUrlItems = new LibraryPlays(libraryPlayback, trackService,
            new UrlItems(mock(LibraryCatalog.class), trackService, mock(PlaylistService.class), mock(DbUrls.class),
                    libraryTracks, pathContents, null, new RemoteTracks(), null, TestProtocols.HANDLERS),
            mock(MyMusic.class), pathContents, TestProtocols.HANDLERS, control, observerProvider);

    {
        when(observerProvider.orderedStream()).thenAnswer(inv -> observers.stream());
    }

    @Test
    void aStreamPlaysWithTheTitleAndTheImageOfItsEntry() {
        // Perl setRemoteMetadata($url, {title, cover}) before playlist play $url
        BrowseNode.UrlEntry station = new BrowseNode.UrlEntry(MenuText.text("SWR3"), "http://radio/swr3", UrlKind.AUDIO,
                new Image.Url("http://logos/swr3.png"));

        LibraryPlays.QueueChange change = withUrlItems.of(station, "SWR3");

        assertThat(change.items()).containsExactly(new RemoteEntry("http://radio/swr3", "SWR3",
                "http://logos/swr3.png", 0));
        assertThat(change.command(Placement.PLAY)).isEqualTo(new PlayerCommand.Load(change.items(), 0, null, false,
                PlayerCommand.Origin.ITEM));
        assertThat(change.choiceOrigin()).isEqualTo(new LibraryPlays.ChoiceOrigin.Url("http://radio/swr3", "SWR3"));
    }

    @Test
    void executeRunsCommandOnPlayerControlAndNotifiesObservers() {
        Player player = mock(Player.class);
        when(player.id()).thenReturn(PlayerId.of("00:04:20:01:02:03"));
        List<String> calls = new ArrayList<>();
        observers.add(new LibraryPlays.Observer() {
            @Override
            public void starting(Player p, Placement pl, LibraryPlays.ChoiceOrigin origin) {
                calls.add("start:" + pl);
            }

            @Override
            public void executed(Player p, Placement pl, LibraryPlays.ChoiceOrigin origin, int count) {
                calls.add("done:" + pl + ":" + count);
            }

            @Override
            public void skipped(Player p, Placement pl, LibraryPlays.ChoiceOrigin origin) {
                calls.add("skip:" + pl);
            }
        });
        LibraryPlays.QueueChange change = new LibraryPlays.QueueChange(
                List.of(new LibraryTrack(1, "file:///1.flac")), 0, null, PlayerCommand.Origin.LIBRARY,
                new LibraryPlays.ChoiceOrigin.Library(LibraryFilter.NONE.withAlbum(5L), TrackSort.ALBUMTRACK, 0));

        when(control.execute(player.id(), change.command(Placement.PLAY))).thenReturn(true);
        assertThat(plays.execute(player, change, Placement.PLAY)).isTrue();

        when(control.execute(player.id(), change.command(Placement.END))).thenReturn(false);
        assertThat(plays.execute(player, change, Placement.END)).isFalse();

        assertThat(calls).containsExactly("start:PLAY", "done:PLAY:1", "start:END", "skip:END");
    }

    @Test
    void playAllGivesEachStreamItsTitleAndImage_theListsIfItHasNone() {
        BrowseNode.UrlEntry withLogo = new BrowseNode.UrlEntry(MenuText.text("One"), "http://radio/1", UrlKind.AUDIO,
                new Image.Url("http://logos/1.png"));
        BrowseNode.UrlEntry withoutLogo = new BrowseNode.UrlEntry(MenuText.text("Two"), "http://radio/2", UrlKind.AUDIO,
                null);

        LibraryPlays.QueueChange change = withUrlItems.ofAll(List.of(new LibraryPlays.Choice(withLogo, "One"),
                new LibraryPlays.Choice(withoutLogo, "Two")), 1, "html/images/favorites.png");

        assertThat(change.items()).containsExactly(
                new RemoteEntry("http://radio/1", "One", "http://logos/1.png", 0),
                new RemoteEntry("http://radio/2", "Two", "html/images/favorites.png", 0));
        // Perl: playlist loadtracks listref … $playIndex
        assertThat(change.command(Placement.PLAY)).isEqualTo(new PlayerCommand.Load(change.items(), 1, null, false,
                PlayerCommand.Origin.LIBRARY));
    }

    @Test
    void aFavoriteOfTheLibraryPlaysWhatItsDbUrlNames_notAPath() {
        String url = "db:album.title=Album&contributor.name=Band";
        List<QueueItem> tracks = List.of(new LibraryTrack(1, "file:///1.flac"), new LibraryTrack(2, "file:///2.flac"));
        when(urlItems.of(url, "My album", null)).thenReturn(tracks);

        BrowseNode.UrlEntry favorite = new BrowseNode.UrlEntry(MenuText.text("My album"), url, UrlKind.AUDIO, null);

        assertThat(plays.of(favorite, "My album").items()).isEqualTo(tracks);
        assertThat(plays.ofAll(List.of(new LibraryPlays.Choice(favorite, "My album")), null, null).items())
                .isEqualTo(tracks);
        verifyNoInteractions(pathContents);
    }

    @Test
    void playAllOfSongsTakesTheirObjects() {
        Track song = track(4);
        when(trackService.findOrCreateTrack("file:///4.flac")).thenReturn(song);
        TrackEntry entry = new TrackEntry(MenuText.text("Four"), null, null, 4, "file:///4.flac", 0, null, true);

        assertThat(withUrlItems.ofAll(List.of(new LibraryPlays.Choice(entry, "Four")), null, null).items())
                .containsExactly(new LibraryTrack(4, "file:///4.flac"));
    }

    private static Track track(long id) {
        Track t = new Track();
        t.setId(id);
        t.setUrl("file:///" + id + ".flac");
        return t;
    }

    private static LibraryList list(LibraryFilter scope) {
        return new LibraryList(null, scope, range -> new ListPage<>(List.of(), 0), count -> List.of(), Optional::empty);
    }

    @Test
    void anAlbumOfAnArtistPlaysTheTracksOfTheAlbumWithTheArtistOfTheList() {
        when(libraryTracks.of(any())).thenReturn(List.of(track(1), track(2)));
        LibraryFilter ofArtist = LibraryFilter.NONE.withArtist(9L);
        MenuItem album = new LibraryEntry(MenuText.text("Meds"), null, null, "M",
                new LibraryObject.Album(5, "Meds", 2006, "Placebo"), null, null);

        LibraryPlays.QueueChange change = plays.of(new LibraryRef.Albums(ofArtist, null, null), list(ofArtist),
                List.of(album), album, Placement.END, true).orElseThrow();

        ArgumentCaptor<LibrarySelection> selection = ArgumentCaptor.forClass(LibrarySelection.class);
        verify(libraryTracks).of(selection.capture());
        assertThat(selection.getValue().albumId()).isEqualTo(5L);
        assertThat(selection.getValue().artistId()).isEqualTo(9L);
        assertThat(change.items()).containsExactly(new LibraryTrack(1, "file:///1.flac"),
                new LibraryTrack(2, "file:///2.flac"));
        assertThat(change.command(Placement.END)).isInstanceOf(PlayerCommand.Add.class);
    }

    @Test
    void aTrackOfAListPlaysTheWholeListFromItWithPlayTrackAlbum() {
        when(libraryTracks.of(any())).thenReturn(List.of(track(1), track(2), track(3)));
        LibraryFilter ofAlbum = LibraryFilter.NONE.withAlbum(5L);
        LibraryRef.Tracks ref = new LibraryRef.Tracks(ofAlbum, TrackSort.TRACKNUM, null);
        TrackEntry second = new TrackEntry(MenuText.text("Infra-Red"), null, null, 2, "file:///2.flac", 1, null, true);

        LibraryPlays.QueueChange all = plays.of(ref, list(ofAlbum), List.of(second), second, Placement.PLAY, true)
                .orElseThrow();
        assertThat(all.items()).hasSize(3);
        assertThat(all.start()).isEqualTo(1);
        assertThat(((PlayerCommand.Load) all.command(Placement.PLAY)).start()).isEqualTo(1);

        // without playtrackalbum, and for add, the track alone
        LibraryPlays.QueueChange alone = plays.of(ref, list(ofAlbum), List.of(second), second, Placement.PLAY, false)
                .orElseThrow();
        assertThat(alone.items()).containsExactly(new LibraryTrack(2, "file:///2.flac"));
        assertThat(plays.of(ref, list(ofAlbum), List.of(second), second, Placement.END, true).orElseThrow().items())
                .containsExactly(new LibraryTrack(2, "file:///2.flac"));
    }

    @Test
    void aCueSheetInAFolderPlaysNothing() {
        MenuItem cue = new LibraryEntry(MenuText.text("Empire.cue"), null, null, "E",
                new LibraryObject.Playlist(7, "Empire.cue", "file:///Empire.cue", false, true), null, null);
        LibraryFilter none = LibraryFilter.NONE;
        assertThat(plays.of(new LibraryRef.Folder(none), list(none), List.of(cue), cue, Placement.PLAY, true)).isEmpty();
    }

    @Test
    void aFileOfAFolderPlaysAsItsUrlFromTheStart() {
        when(pathContents.urls(anyString())).thenReturn(List.of("file:///4.flac"));
        when(trackService.findOrCreateTrack("file:///4.flac")).thenReturn(track(4));
        TrackEntry file = new TrackEntry(MenuText.text("song.flac"), null, null, 4, "file:///4.flac", null, "S", false);
        LibraryFilter none = LibraryFilter.NONE;

        LibraryPlays.QueueChange change = plays.of(new LibraryRef.Folder(none), list(none), List.of(file), file,
                Placement.PLAY, false).orElseThrow();
        assertThat(change.origin()).isEqualTo(PlayerCommand.Origin.ITEM);
        assertThat(change.start()).isZero();
        assertThat(change.items()).containsExactly(new LibraryTrack(4, "file:///4.flac"));
    }

    @Test
    void playingNothingClearsTheQueue() {
        LibraryPlays.QueueChange none = new LibraryPlays.QueueChange(List.of(), null, null,
                PlayerCommand.Origin.LIBRARY);
        assertThat(none.command(Placement.PLAY)).isInstanceOf(PlayerCommand.Clear.class);
        assertThat(none.command(Placement.END)).isInstanceOf(PlayerCommand.Add.class);
    }
}
