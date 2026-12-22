package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Folder;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for {@link LibraryPlayback} — the core's unified resolver from library targets to queue items. */
class LibraryPlaybackTest {

    private final LibraryTracks libraryTracks = mock(LibraryTracks.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final TrackService trackService = mock(TrackService.class);
    private final PlaylistService playlists = mock(PlaylistService.class);
    private final LibraryPlayback playback = new LibraryPlayback(libraryTracks, catalog, trackService, playlists);

    private static Track track(long id) {
        Track t = new Track();
        t.setId(id);
        t.setUrl("file:///music/" + id + ".flac");
        return t;
    }

    @Test
    void resolveSavedPlaylistIncludesLocalAndRemoteEntries() {
        Track saved = track(99);
        saved.setTitle("Mix");
        Track local = track(1);
        RemoteTrack radio = new RemoteTracks().updateOrCreate("http://radio.example/stream");
        radio.describe("Radio", null);
        when(playlists.byTitle("Mix")).thenReturn(Optional.of(saved));
        when(playlists.tracks(saved)).thenReturn(List.of(local, radio));

        LibraryPlayback.Resolved resolved = playback.resolve(new LibraryPlayback.Target.SavedPlaylist(null, "Mix"));

        assertThat(resolved.savedPlaylist()).isSameAs(saved);
        assertThat(resolved.tracks()).containsExactly(local, radio);
        assertThat(resolved.items()).containsExactly(
                new LibraryTrack(1, "file:///music/1.flac"),
                new RemoteEntry("http://radio.example/stream", "Radio", null, 0));
    }

    @Test
    void resolveTracksReturnsTracksInRequestedOrder() {
        Track t2 = track(2);
        Track t1 = track(1);
        when(trackService.find(List.of(2L, 1L))).thenReturn(List.of(t2, t1));

        LibraryPlayback.Resolved resolved = playback.resolve(new LibraryPlayback.Target.Tracks(List.of(2L, 1L)));

        assertThat(resolved.savedPlaylist()).isNull();
        assertThat(resolved.items()).containsExactly(
                new LibraryTrack(2, "file:///music/2.flac"),
                new LibraryTrack(1, "file:///music/1.flac"));
    }

    @Test
    void resolveFilterPassesRolesAndSortOrderIntoLibrarySelection() {
        Track t = track(5);
        when(libraryTracks.of(any())).thenReturn(List.of(t));
        LibraryFilter filter = LibraryFilter.NONE.withArtist(10L).withRoles(List.of(ContributorRole.COMPOSER));

        LibraryPlayback.Resolved resolved = playback.resolveFilter(filter, TrackSort.TRACKNUM);

        ArgumentCaptor<LibrarySelection> captor = ArgumentCaptor.forClass(LibrarySelection.class);
        verify(libraryTracks).of(captor.capture());
        assertThat(captor.getValue().artistId()).isEqualTo(10L);
        assertThat(captor.getValue().roles()).containsExactly(ContributorRole.COMPOSER);
        assertThat(captor.getValue().order()).isEqualTo(LibrarySelection.Order.TRACKS);
        assertThat(resolved.items()).containsExactly(new LibraryTrack(5, "file:///music/5.flac"));
    }

    @Test
    void folderReturnsOnlyDirectoryEntries() {
        Folder dir = new Folder();
        dir.setId(12L);
        dir.setUrl("file:///music/dir");
        dir.setTitle("dir");
        Track audio = track(13);
        audio.setContent_type("flc");
        when(trackService.findFolder(12L)).thenReturn(dir);
        when(trackService.findFolder(13L)).thenReturn(audio);

        assertThat(playback.folder(12L)).contains(dir);
        assertThat(playback.folder(13L)).isEmpty();
    }

    @Test
    void sortOrderMapsLmsSortNames() {
        assertThat(LibraryPlayback.sortOrder(null)).isEqualTo(LibrarySelection.Order.ALBUMS);
        assertThat(LibraryPlayback.sortOrder("yearalbum")).isEqualTo(LibrarySelection.Order.YEAR_FIRST);
        assertThat(LibraryPlayback.sortOrder("artflow")).isEqualTo(LibrarySelection.Order.YEAR_FIRST);
        assertThat(LibraryPlayback.sortOrder("albumtrack")).isEqualTo(LibrarySelection.Order.ALBUMS);
        assertThat(LibraryPlayback.sortOrder("changed")).isEqualTo(LibrarySelection.Order.ALBUMS);
        assertThat(LibraryPlayback.sortOrder("title")).isEqualTo(LibrarySelection.Order.TRACKS);
    }
}
