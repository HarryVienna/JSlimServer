package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.TestProtocols;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** What a URL is, by the protocol table of the server (Perl: Slim::Music::Info typeFromPath, fileName, plainTitle …) */
class MediaUrlsTest {

    private final MediaUrls urls = new MediaUrls(TestProtocols.HANDLERS);

    @Test
    void theTypeOfARemoteUrlLeavesOutItsParameters() {
        assertThat(urls.typeFromPath("http://radio.example/stream.mp3?sid=1")).isEqualTo("mp3");
        assertThat(urls.typeFromPath("C:/music/a.flac#12.5-20")).isEqualTo("flc");
        assertThat(urls.typeFromPath("playlist:1")).isEqualTo("ssp");
        assertThat(urls.typeFromPath("C:/music/readme")).isEqualTo("unk");
    }

    @Test
    void aFolderIsADirOnlyAsALocalPath(@TempDir Path dir) throws IOException {
        Path folder = Files.createDirectory(dir.resolve("Album.flac"));

        assertThat(urls.typeFromPath(folder.toString())).isEqualTo("dir");
        assertThat(urls.typeFromPath(FileUrls.fileURLFromPath(folder))).isEqualTo("dir");
        assertThat(urls.isCUE(FileUrls.fileURLFromPath(folder.resolve("x.cue")))).isTrue();
    }

    @Test
    void aRemoteUrlIsOnlyUnescapedAsItsNameAndTitle() {
        assertThat(urls.fileName("http://radio.example/my%20station.mp3")).isEqualTo("http://radio.example/my station.mp3");
        assertThat(urls.plainTitle("http://radio.example/my_station.mp3", null))
                .isEqualTo("http://radio.example/my station.mp3");
        assertThat(urls.fileName("file:///C:/music/My%20Song.mp3")).isEqualTo("My Song.mp3");
        assertThat(urls.plainTitle("file:///C:/music/My_Song.mp3", null)).isEqualTo("My Song");
    }

    @Test
    void aFileOfTheLibraryIsAReadableLocalFileOfAKnownType(@TempDir Path dir) throws IOException {
        Path song = Files.writeString(dir.resolve("song.mp3"), "x");
        Path text = Files.writeString(dir.resolve("notes.txt"), "x");

        assertThat(urls.isFile(FileUrls.fileURLFromPath(song))).isTrue();
        assertThat(urls.isFile(text.toString())).isFalse();
        assertThat(urls.isFile("http://radio.example/song.mp3")).isFalse();
        assertThat(urls.isFragment(FileUrls.fileURLFromPath(song) + "#12.5-20")).isTrue();
        assertThat(urls.isFragment("C:/music/song.mp3#12.5-20")).isFalse();
    }
}
