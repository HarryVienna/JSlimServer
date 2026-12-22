package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Slim::Utils::Misc fileURLFromPath / pathFromFileURL — escaping like URI::file (URI.pm $uric). */
class FileUrlsTest {

    @Test
    void escapesLikeUriFile(@TempDir Path dir) {
        String url = FileUrls.fileURLFromPath(dir.resolve("(ABBA) I'm [1980] a;b#c 50%.mp3"));

        // Perl: space, ', ;, # and % are escaped; ( ) [ ] stay
        assertThat(url).startsWith("file:///");
        assertThat(url).endsWith("/(ABBA)%20I%27m%20[1980]%20a%3Bb%23c%2050%25.mp3");
        assertThat(url).doesNotContain("\\").doesNotContain("/./");
    }

    @Test
    void roundTripsToTheFile(@TempDir Path dir) throws Exception {
        Path file = Files.createFile(dir.resolve("Here´s To You [à] #1.mp3"));

        String url = FileUrls.fileURLFromPath(file);

        assertThat(FileUrls.pathFromFileURL(url)).isEqualTo(file.toAbsolutePath());
        assertThat(FileUrls.pathFromFileURL("FILE://" + url.substring("file://".length())))
                .isEqualTo(file.toAbsolutePath());
        // a CUE track anchor is ignored
        assertThat(FileUrls.pathFromFileURL(url + "#0-233.013333333333")).isEqualTo(file.toAbsolutePath());
    }
}
