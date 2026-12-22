package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders.Entry;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders.Kind;
import net.haraldkreuzer.jslimserver.core.library.entity.Folder;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.FolderRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The entries of a media folder (Perl: Queries.pm mediafolderQuery): the objects of its files and folders, and the
 * volatile tmp:// objects while a scan runs.
 */
class MusicFoldersTest {

    @TempDir
    Path music;

    private final TrackService trackService = mock(TrackService.class);
    private final TrackRepository trackRepository = mock(TrackRepository.class);
    private final FolderRepository folderRepository = mock(FolderRepository.class);
    private final LibraryFolders libraryFolders = mock(LibraryFolders.class);
    private final LibraryScan scan = mock(LibraryScan.class);
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final MusicFolders musicFolders = new MusicFolders(trackService, trackRepository, folderRepository,
            libraryFolders, scan, TestProtocols.HANDLERS, new MediaUrls(TestProtocols.HANDLERS));

    private String songUrl;
    private String subUrl;

    @BeforeEach
    void setUp() throws IOException {
        Files.createFile(music.resolve("a.flac"));
        Files.createDirectory(music.resolve("sub"));
        songUrl = FileUrls.fileURLFromPath(music.resolve("a.flac"));
        subUrl = FileUrls.fileURLFromPath(music.resolve("sub"));
        when(libraryFolders.mediaDirs()).thenReturn(List.of(music.toString()));
        when(libraryFolders.fixPath(anyString(), anyString()))
                .thenAnswer(call -> FileUrls.fileURLFromPath(Path.of(call.<String>getArgument(1), call.<String>getArgument(0))));
    }

    private ListPage<Entry> page(long folderId) {
        return musicFolders.page(MusicFolders.Query.of(folderId), ListPage.Range.ALL);
    }

    @Test
    void theTracksAndFoldersOfAFolder_asTheirObjects() {
        Folder top = folder(10, FileUrls.fileURLFromPath(music));
        Track song = new Track();
        song.setId(1L);
        song.setUrl(songUrl);
        song.setContent_type("flc");
        song.setCoverid("c0ffee");
        song.setSecs(125.0);
        when(trackService.findAndScanDirectoryTree(eq(10L), isNull(), isNull(), eq(false)))
                .thenReturn(new TrackService.DirectoryTree(top, List.of("a.flac", "sub"), 2));
        when(trackRepository.findByUrl(songUrl)).thenReturn(Optional.of(song));
        when(trackService.findOrCreateEntry(eq(songUrl))).thenReturn(song);
        when(trackService.findOrCreateEntry(eq(subUrl))).thenReturn(folder(11, subUrl));

        ListPage<Entry> page = page(10);

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).containsExactly(
                new Entry(1, "a.flac", Kind.TRACK, songUrl, "c0ffee", "2:05", "flc", "A"),
                // Perl: a 'dir' track has no cover and an empty duration
                new Entry(11, "sub", Kind.FOLDER, subUrl, null, "", "dir", "S"));
        // the folder is flushed to the database
        verify(folderRepository).save(top);
    }

    @Test
    void whileAScanRuns_theEntriesAreVolatile_andNothingIsStored() {
        when(scan.scanning()).thenReturn(true);
        RemoteTrack top = remoteTracks.updateOrCreate(FileUrls.fileURLFromPath(music).replaceFirst("^file", "tmp"));
        RemoteTrack song = remoteTracks.updateOrCreate(songUrl.replaceFirst("^file", "tmp"));
        when(trackService.findAndScanDirectoryTree(eq(top.id()), isNull(), isNull(), eq(false)))
                .thenReturn(new TrackService.DirectoryTree(top, List.of("a.flac"), 1));
        when(trackService.findOrCreateEntry(eq(song.url()))).thenReturn(song);

        ListPage<Entry> page = page(top.id());

        // the name and kind from the real file URL; the id is the RemoteTrack's
        assertThat(page.items()).containsExactly(
                new Entry(song.id(), "a.flac", Kind.TRACK, song.url(), String.valueOf(song.id()), "", null, "A"));
        verify(folderRepository, never()).save(any());
        verify(trackService, never()).findOrCreateEntry(eq(songUrl));
    }

    @Test
    void aFileWithoutAnObjectIsLeftOut() {
        Folder top = folder(10, FileUrls.fileURLFromPath(music));
        when(trackService.findAndScanDirectoryTree(eq(10L), isNull(), isNull(), eq(false)))
                .thenReturn(new TrackService.DirectoryTree(top, List.of("a.flac", "sub"), 2));
        when(trackService.findOrCreateEntry(eq(subUrl))).thenReturn(folder(11, subUrl));

        // Perl: the quick check knows the folder by its type; the song is neither in the database nor made
        assertThat(page(10).items()).extracting(Entry::name).containsExactly("sub");
    }

    private static Folder folder(long id, String url) {
        Folder folder = new Folder();
        folder.setId(id);
        folder.setUrl(url);
        return folder;
    }
}
