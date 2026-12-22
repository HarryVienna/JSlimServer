package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Where a saved playlist was left (Perl: M3U readCurTrackForM3U); the file is read by PlaylistFiles */
class SavedPlaylistPositionTest {

    private final PlaylistFiles playlistFiles = new PlaylistFiles(mock(TrackService.class),
            mock(LibraryFolders.class), TestProtocols.HANDLERS, new MediaUrls(TestProtocols.HANDLERS));
    private final SavedPlaylistPosition position = new SavedPlaylistPosition(mock(LibraryFolders.class),
            TestProtocols.HANDLERS, playlistFiles);

    @TempDir
    Path dir;

    @Test
    void theNumberOfThePlaylistsFile_zeroWithoutFile() throws IOException {
        Path m3u = dir.resolve("saved.m3u");
        Files.writeString(m3u, "#CURTRACK 3\n#EXTM3U\nfile:///a.flac\n", StandardCharsets.ISO_8859_1);

        assertThat(position.read(playlist(m3u))).isEqualTo(3);
        assertThat(position.read(playlist(dir.resolve("missing.m3u")))).isZero();
    }

    private static Track playlist(Path file) {
        Track playlist = new Track();
        playlist.setUrl(FileUrls.fileURLFromPath(file));
        return playlist;
    }
}
