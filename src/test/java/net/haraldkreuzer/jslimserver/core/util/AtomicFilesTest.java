package net.haraldkreuzer.jslimserver.core.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Replacing a file as a whole */
class AtomicFilesTest {

    @TempDir
    Path dir;

    @Test
    void createsAndReplaces_withoutATemporaryFileLeft() throws IOException {
        Path file = dir.resolve("list.m3u");

        AtomicFiles.replace(file, "one".getBytes(StandardCharsets.UTF_8));
        AtomicFiles.replace(file, "two".getBytes(StandardCharsets.UTF_8));

        assertThat(Files.readString(file)).isEqualTo("two");
        try (var files = Files.list(dir)) {
            assertThat(files).containsExactly(file);
        }
    }

    @Test
    void aMissingDirectoryFails_andLeavesNothing() {
        Path file = dir.resolve("missing").resolve("list.m3u");

        assertThatThrownBy(() -> AtomicFiles.replace(file, new byte[]{1}))
                .isInstanceOf(IOException.class);
        assertThat(dir.resolve("missing")).doesNotExist();
    }
}
