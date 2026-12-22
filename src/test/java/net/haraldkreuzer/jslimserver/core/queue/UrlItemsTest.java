package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.DbUrls.DbItem;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PathContents;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What a URL plays: of a preset or an alarm (the db: URLs of favorites), an item of playlist play/add/insert … */
class UrlItemsTest {

    private final DbUrls dbUrls = mock(DbUrls.class);
    private final LibraryTracks libraryTracks = mock(LibraryTracks.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final PathContents pathContents = mock(PathContents.class);
    private final TrackService trackService = mock(TrackService.class);
    private final LibraryFolders folders = mock(LibraryFolders.class);
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final SettingsStore settings = mock(SettingsStore.class);
    private final UrlItems urlItems = new UrlItems(catalog, trackService, mock(PlaylistService.class), dbUrls,
            libraryTracks, pathContents, folders, remoteTracks, settings, TestProtocols.HANDLERS);

    {
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        // Perl: fixPath — a URL stays as it is; the music folders are not part of these tests
        when(folders.fixPath(anyString(), isNull())).thenAnswer(call -> call.getArgument(0));
    }

    private static final String CUE_TRACK = "file:///D:/music/Empire.wav#233.013333333333-440.386666666667";
    private static final String CUE_FILE = "file:///D:/music/Empire.wav";

    /** Perl: playlistXitemCommand — a track of a cue sheet plays as itself, not the whole file behind it */
    @Test
    void anItem_aTrackOfACueSheetPlaysAsItself_insertedItsFile() {
        Track track = track(7);
        track.setUrl(CUE_TRACK);
        Track file = track(8);
        file.setUrl(CUE_FILE);
        when(pathContents.urls(any())).thenReturn(List.of(CUE_FILE));
        when(trackService.findOrCreateTrack(CUE_TRACK)).thenReturn(track);
        when(trackService.findOrCreateTrack(CUE_FILE)).thenReturn(file);

        assertThat(urlItems.ofItem(CUE_TRACK, null, false).entries()).containsExactly(new LibraryTrack(7, CUE_TRACK));
        // Perl: insert scans the path
        assertThat(urlItems.ofItem(CUE_TRACK, null, true).entries()).containsExactly(new LibraryTrack(8, CUE_FILE));
    }

    /** Perl: playlistXitemCommand "correct the path" — a name of the playlist folder is its .m3u, else its .pls */
    @Test
    void anItem_aNameOfThePlaylistFolderIsItsPlaylistFile(@TempDir Path dir) throws Exception {
        Path m3u = Files.createFile(dir.resolve("Mix.m3u"));
        Path pls = Files.createFile(dir.resolve("Party.pls"));
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS.withLibrary(
                LibrarySettings.DEFAULTS.library().withPlaylistFolder(Optional.of(dir))));
        when(pathContents.urls(m3u.toString())).thenReturn(List.of("file:///1.flac"));
        when(trackService.findOrCreateTrack("file:///1.flac")).thenReturn(track(1));

        UrlItems.Item mix = urlItems.ofItem(" Mix ", null, false);

        assertThat(mix.path()).isEqualTo(m3u.toString());
        assertThat(mix.entries()).containsExactly(new LibraryTrack(1, "file:///1.flac"));
        assertThat(urlItems.ofItem("Party", null, false).path()).isEqualTo(pls.toString());
    }

    /** Perl: setTitle names the stream; a remote URL escaped again is unescaped, but not a URL in its query */
    @Test
    void anItem_aStreamWithItsTitle_unescaped() {
        when(pathContents.urls("http://radio/fm4")).thenReturn(List.of("http://radio/fm4"));
        when(trackService.findOrCreateTrack("http://radio/fm4"))
                .thenAnswer(call -> remoteTracks.updateOrCreate("http://radio/fm4"));

        assertThat(urlItems.ofItem("http://radio/fm4", "FM4", false).entries())
                .containsExactly(new RemoteEntry("http://radio/fm4", "FM4", null, 0));
        assertThat(urlItems.ofItem("http://proxy/http%3A%2F%2Fradio%2Ffm4", null, false).path())
                .isEqualTo("http://proxy/http://radio/fm4");
        assertThat(urlItems.ofItem("http://radio/play?u=http%3A%2F%2Fx", null, false).path())
                .isEqualTo("http://radio/play?u=http%3A%2F%2Fx");
    }

    /** Perl: the scanner has no handler for a db: URL — an item that names nothing plays nothing */
    @Test
    void anItem_aDbUrlIsNoPath() {
        UrlItems.Item item = urlItems.ofItem("db:album.title=Gone", null, false);

        assertThat(item.path()).isEqualTo("db:album.title=Gone");
        assertThat(item.entries()).isEmpty();
    }

    /** The server gets to know it when it comes into a queue (RemoteTitles.entered), not before */
    @Test
    void aStreamWithTheTitleAndImageOfWhereItWasChosen() {
        assertThat(urlItems.of("http://radio/swr3", "SWR3", "/logo.png"))
                .containsExactly(new RemoteEntry("http://radio/swr3", "SWR3", "/logo.png", 0));
        assertThat(remoteTracks.fetch("http://radio/swr3")).isNull();
    }

    @Test
    void toRemove_aFolderIsItsSongs(@TempDir Path folder) {
        // Perl: playlistDeleteitemCommand — isDir: scanPathOrURL of the folder
        String url = FileUrls.fileURLFromPath(folder);
        when(pathContents.urls(url)).thenReturn(List.of("file:///1.flac", "http://radio/1"));
        when(catalog.trackByUrl("file:///1.flac")).thenReturn(Optional.of(track(1)));

        assertThat(urlItems.toRemove(folder.toString()))
                .containsExactly(new LibraryTrack(1, "file:///1.flac"), RemoteEntry.of("http://radio/1"));
        assertThat(urlItems.toRemove(url)).hasSize(2);
    }

    @Test
    void toRemove_aSongOrStreamIsItself(@TempDir Path folder) throws Exception {
        Path song = Files.createFile(folder.resolve("a.mp3"));
        String url = FileUrls.fileURLFromPath(song);
        Track a = track(9);
        a.setUrl(url);
        when(catalog.trackByUrl(url)).thenReturn(Optional.of(a));

        // Unlike Perl: the path of a song is its file URL (Perl removes nothing)
        assertThat(urlItems.toRemove(song.toString())).containsExactly(new LibraryTrack(9, url));
        assertThat(urlItems.toRemove("http://radio/2")).containsExactly(RemoteEntry.of("http://radio/2"));
    }

    private static Track track(long id) {
        Track t = new Track();
        t.setId(id);
        t.setUrl("file:///" + id + ".flac");
        return t;
    }

    @Test
    void aDbUrlPlaysTheTracksOfWhatItNames() {
        LibrarySelection album = LibrarySelection.ALL.withAlbum(5L);
        when(dbUrls.resolve("db:album.title=A")).thenReturn(Optional.of(new DbItem.Tracks(album)));
        when(libraryTracks.of(album)).thenReturn(List.of(track(1), track(2)));

        assertThat(urlItems.of("db:album.title=A", "A")).containsExactly(
                new LibraryTrack(1, "file:///1.flac"), new LibraryTrack(2, "file:///2.flac"));
    }

    @Test
    void aDbUrlThatNamesNothingPlaysNothing() {
        when(dbUrls.resolve("db:album.title=Gone")).thenReturn(Optional.empty());

        assertThat(urlItems.of("db:album.title=Gone", "Gone")).isEmpty();
    }

    @Test
    void aTrackOutsideTheOtherTermsPlaysNothing() {
        LibrarySelection album = LibrarySelection.ALL.withAlbum(5L);
        when(dbUrls.resolve("db:track.id=3&album.id=5")).thenReturn(Optional.of(new DbItem.Song(track(3), album)));
        when(dbUrls.resolve("db:track.id=1&album.id=5")).thenReturn(Optional.of(new DbItem.Song(track(1), album)));
        // the track with the other terms (Perl: me.id with them)
        when(libraryTracks.of(album.withTrack(3L))).thenReturn(List.of());
        when(libraryTracks.of(album.withTrack(1L))).thenReturn(List.of(track(1)));

        assertThat(urlItems.ofDbUrl("db:track.id=3&album.id=5")).isEmpty();
        assertThat(urlItems.ofDbUrl("db:track.id=1&album.id=5")).containsExactly(new LibraryTrack(1, "file:///1.flac"));
    }
}
