package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylists.Edit;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.PlaylistFiles;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Editing the tracks of a saved playlist (Perl: Commands.pm playlistsEditCommand); deleting and renaming one tells the
 * players (playlistsDeleteCommand, playlistsRenameCommand).
 */
class SavedPlaylistsTest {

    private final TrackService trackService = mock(TrackService.class);
    private final PlaylistService playlistService = mock(PlaylistService.class);
    private final LibraryFolders folders = mock(LibraryFolders.class);
    private final PlaylistFiles files = mock(PlaylistFiles.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final SavedPlaylistPosition position = mock(SavedPlaylistPosition.class);
    private final SavedPlaylists savedPlaylists = new SavedPlaylists(trackService, playlistService,
            position, folders, files, TestTexts.TRANSLATIONS, events, sortText());
    private final Track playlist = new Track();

    private static SortText sortText() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(store.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        return new SortText(store);
    }

    SavedPlaylistsTest() {
        playlist.setId(7L);
        playlist.setTitle("test");
        playlist.setContent_type("ssp");
        playlist.setUrl("file:///playlists/test.m3u");
        when(playlistService.tracks(playlist)).thenReturn(List.of(track("a"), track("b"), track("c"), track("d")));
    }

    private static Track track(String name) {
        Track track = new Track();
        track.setId((long) name.charAt(0));
        track.setUrl("file:///music/" + name + ".flac");
        track.setTitle(name);
        return track;
    }

    /** The titles of the tracks the playlist is saved with */
    @SuppressWarnings("unchecked")
    private List<String> after(Edit edit) {
        savedPlaylists.edit(playlist, edit);
        ArgumentCaptor<List<LibraryItem>> tracks = ArgumentCaptor.forClass(List.class);
        verify(playlistService).setTracks(eq(playlist), tracks.capture());
        verify(files).writeList(anyList(), eq(playlist.getUrl()), anyInt());
        return tracks.getValue().stream().map(LibraryItem::title).toList();
    }

    @Test
    void upAndDownSwapWithTheNeighbour() {
        assertThat(after(new Edit.Up(2))).containsExactly("a", "c", "b", "d");
    }

    @Test
    void downSwapsWithTheNext() {
        assertThat(after(new Edit.Down(0))).containsExactly("b", "a", "c", "d");
    }

    @Test
    void moveTakesTheEntryToTheNewPosition() {
        assertThat(after(new Edit.Move(0, 2))).containsExactly("b", "c", "a", "d");
        verify(playlistService, never()).setTracks(eq(playlist), eq(List.of()));
    }

    @Test
    void moveToTheEnd() {
        assertThat(after(new Edit.Move(1, 3))).containsExactly("a", "c", "d", "b");
    }

    @Test
    void deleteRemovesTheEntry() {
        assertThat(after(new Edit.Delete(1))).containsExactly("a", "c", "d");
    }

    /** The #CURTRACK the file is written with, when the playlist was left at the position */
    private int positionAfter(int left, Edit edit) {
        clearInvocations(files);
        when(position.read(playlist)).thenReturn(left);
        savedPlaylists.edit(playlist, edit);
        ArgumentCaptor<Integer> written = ArgumentCaptor.forClass(Integer.class);
        verify(files).writeList(anyList(), eq(playlist.getUrl()), written.capture());
        return written.getValue();
    }

    @Test
    void thePositionStaysAtItsTrack() {
        assertThat(positionAfter(2, new Edit.Delete(0))).isEqualTo(1);
        assertThat(positionAfter(2, new Edit.Delete(3))).isEqualTo(2);
        assertThat(positionAfter(2, new Edit.Up(2))).isEqualTo(1);
        assertThat(positionAfter(2, new Edit.Up(3))).isEqualTo(3);
        assertThat(positionAfter(2, new Edit.Down(2))).isEqualTo(3);
        assertThat(positionAfter(2, new Edit.Down(1))).isEqualTo(1);
        assertThat(positionAfter(2, new Edit.Move(0, 3))).isEqualTo(1);
        assertThat(positionAfter(2, new Edit.Move(3, 0))).isEqualTo(3);
        assertThat(positionAfter(2, new Edit.Move(2, 0))).isEqualTo(0);
        assertThat(positionAfter(2, new Edit.Move(0, 1))).isEqualTo(2);
    }

    @Test
    void ofADeletedTrackThePositionGoesToTheNext_atTheEndToTheLast() {
        assertThat(positionAfter(2, new Edit.Delete(2))).isEqualTo(2);
        assertThat(positionAfter(3, new Edit.Delete(3))).isEqualTo(2);
    }

    /** The players with the playlist loaded have another order now, unless the entry came at the end */
    @Test
    void aReorderedPlaylistTellsThePlayers_anAddedEntryDoesNot() {
        when(trackService.updateOrCreate("file:///music/e.flac")).thenReturn(track("e"));
        assertThat(positionAfter(2, new Edit.Add("file:///music/e.flac", null))).isEqualTo(2);
        verify(events, never()).publishEvent(any(Object.class));

        savedPlaylists.edit(playlist, new Edit.Move(0, 3));
        verify(events).publishEvent(new LibraryEvent.SavedPlaylistReordered(7L));
    }

    @Test
    void upOfTheFirstAndDownOfTheLastChangeNothing() {
        savedPlaylists.edit(playlist, new Edit.Up(0));
        savedPlaylists.edit(playlist, new Edit.Down(3));
        savedPlaylists.edit(playlist, new Edit.Move(2, 2));
        verify(playlistService, never()).setTracks(any(), anyList());
    }

    @Test
    void deleteBeyondTheEndStillWritesTheList() {
        // Perl: splice beyond the end removes nothing, the playlist is saved anyway
        assertThat(after(new Edit.Delete(9))).containsExactly("a", "b", "c", "d");
    }

    /**
     * Perl: playlistZapCommand — updateOrCreate of the playlist, appendTracks (also a track it has already), the file
     * written with #CURTRACK
     */
    @Test
    @SuppressWarnings("unchecked")
    void zappedEntriesAreAppendedToThePlaylistOfTheName() {
        when(folders.playlistDir()).thenReturn("/playlists");
        when(trackService.updateOrCreate("file:///music/a.flac")).thenReturn(track("a"));
        when(trackService.updateOrCreatePlaylist(any(), eq("Zapped Songs"), eq("ssp"))).thenReturn(playlist);

        savedPlaylists.append("Zapped Songs", "file:///music/a.flac", 2);

        ArgumentCaptor<List<LibraryItem>> tracks = ArgumentCaptor.forClass(List.class);
        verify(playlistService).setTracks(eq(playlist), tracks.capture());
        assertThat(tracks.getValue()).extracting(LibraryItem::title).containsExactly("a", "b", "c", "d", "a");
        verify(files).writeM3u(anyList(), eq(playlist.path()), eq(Optional.of(2)));
    }

    @Test
    void withoutAPlaylistFolderNothingIsZapped() {
        savedPlaylists.append("Zapped Songs", "file:///music/a.flac", 0);
        verify(trackService, never()).updateOrCreatePlaylist(any(), any(), any());
        verify(playlistService, never()).setTracks(any(), anyList());
    }

    @Test
    void withoutAPlaylistFolderSaveAndCreateDoNothing() {
        assertThat(savedPlaylists.save("My List", List.of(track("a")), 0))
                .isEqualTo(new SavedPlaylists.Saved(null, false));
        assertThat(savedPlaylists.create("My List"))
                .isEqualTo(new SavedPlaylists.Created(null, null));
        verify(trackService, never()).updateOrCreatePlaylist(any(), any(), any());
    }

    @Test
    void deletingAPlaylistTellsThePlayers() {
        savedPlaylists.delete(playlist);
        verify(events).publishEvent(new LibraryEvent.SavedPlaylistDeleted(7L));
        verify(trackService).delete(playlist);
    }

    /** Perl: playlistsRenameCommand — a playlist of the new name goes through playlists delete */
    @Test
    void renamingOverAnotherPlaylistDeletesItAndTellsThePlayersTheNewName() {
        Track other = new Track();
        other.setId(8L);
        other.setTitle("new");
        other.setContent_type("ssp");
        other.setUrl("file:///playlists/new.m3u");
        Track renamed = new Track();
        renamed.setId(7L);
        renamed.setTitle("new");
        renamed.setContent_type("ssp");
        renamed.setUrl("file:///playlists/new.m3u");
        when(folders.playlistDir()).thenReturn("/playlists");
        when(trackService.findTrack(any())).thenReturn(other);
        when(playlistService.find(8L)).thenReturn(Optional.of(other));
        when(trackService.renamePlaylist(eq(playlist), any(), eq("new"))).thenReturn(renamed);

        SavedPlaylists.Renamed result = savedPlaylists.rename(playlist, "new", false);

        assertThat(result.existingId()).isEqualTo(8L);
        InOrder order = inOrder(events);
        order.verify(events).publishEvent(new LibraryEvent.SavedPlaylistDeleted(8L));
        order.verify(events).publishEvent(new LibraryEvent.SavedPlaylistRenamed(renamed));
    }

    @Test
    void aDryRunTellsNobody() {
        when(folders.playlistDir()).thenReturn("/playlists");
        savedPlaylists.rename(playlist, "new", true);
        verify(events, never()).publishEvent(any(Object.class));
    }
}
