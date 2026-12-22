package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.playlist.M3uFormat;
import net.haraldkreuzer.jslimserver.TestProtocols;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Writing saved playlist files: the whole list, the #CURTRACK number and deleting, one writer per file (Perl: M3U write,
 * readCurTrackForM3U, writeCurTrackForM3U)
 */
class PlaylistFilesTest {

    /** Remote URLs the library does not know: written as plain lines, no track lookup needed */
    private static final List<String> URLS = IntStream.range(0, 50).mapToObj(i -> "http://radio/" + i).toList();
    private static final RemoteTracks REMOTE = new RemoteTracks();
    private static final List<RemoteTrack> STREAMS = URLS.stream().map(REMOTE::updateOrCreate).toList();

    private final PlaylistFiles files = new PlaylistFiles(mock(TrackService.class), mock(LibraryFolders.class),
            TestProtocols.HANDLERS, new MediaUrls(TestProtocols.HANDLERS));

    @TempDir
    Path dir;

    @Test
    void readCurTrack_ofTheFirstLine_zeroWithoutCommentOrFile() throws IOException {
        assertThat(files.readCurTrack(write("#CURTRACK 3\n#EXTM3U\nfile:///a.flac\n"))).isEqualTo(3);
        assertThat(files.readCurTrack(write("#EXTM3U\nfile:///a.flac\n"))).isZero();
        assertThat(files.readCurTrack(dir.resolve("missing.m3u"))).isZero();
    }

    @Test
    void writeCurTrack_replacesOnlyTheNumber() throws IOException {
        Path m3u = write("#CURTRACK 0\n#EXTM3U\nfile:///a.flac\n");

        files.writeCurTrack(m3u, 2);

        String nl = System.lineSeparator();
        assertThat(Files.readString(m3u, StandardCharsets.ISO_8859_1))
                .isEqualTo("#CURTRACK 2" + nl + "#EXTM3U" + nl + "file:///a.flac" + nl);
        assertThat(files.readCurTrack(m3u)).isEqualTo(2);
    }

    @Test
    void writeCurTrack_ofAMissingFile_createsNothing() {
        Path m3u = dir.resolve("deleted.m3u");

        files.writeCurTrack(m3u, 2);

        assertThat(m3u).doesNotExist();
    }

    @Test
    void writeM3u_utf8WithBom_andAFileThatCannotBeWrittenStays() throws IOException {
        Path m3u = dir.resolve("list.m3u");

        assertThat(files.writeM3u(STREAMS.subList(0, 1), m3u.toString(), Optional.of(0))).contains("");
        assertThat(Files.readAllBytes(m3u)).startsWith(0xEF, 0xBB, 0xBF);
        assertThat(files.readCurTrack(m3u)).isZero();

        assertThat(m3u.toFile().setReadOnly()).isTrue();
        try {
            assertThat(files.writeM3u(STREAMS, m3u.toString(), Optional.of(5))).isEmpty();
            assertThat(files.readCurTrack(m3u)).isZero();
        } finally {
            assertThat(m3u.toFile().setWritable(true)).isTrue();
        }
    }

    @Test
    void delete_tellsWhetherThereWasAFile() throws IOException {
        Path m3u = write("#EXTM3U\n");

        assertThat(files.delete(m3u)).isTrue();
        assertThat(m3u).doesNotExist();
        assertThat(files.delete(m3u)).isFalse();
    }

    /**
     * Two players write the same saved playlist at the same time: one the #CURTRACK of each new song, the other the
     * whole list (playlist save). Whatever a reader sees in between is a whole file, no temporary file is left, and
     * a reader of another process (here: reading the file directly) does not make a save fail.
     */
    @Test
    void concurrentWriters_leaveAValidFile() throws Exception {
        Path m3u = dir.resolve("shared.m3u");
        files.writeM3u(STREAMS, m3u.toString(), Optional.of(0));

        AtomicBoolean writing = new AtomicBoolean(true);
        AtomicInteger reads = new AtomicInteger();
        try (var threads = Executors.newFixedThreadPool(3)) {
            CompletableFuture<Void> curTrack = CompletableFuture.runAsync(() -> {
                for (int i = 0; i < 300; i++) files.writeCurTrack(m3u, i % STREAMS.size());
            }, threads);
            CompletableFuture<Void> save = CompletableFuture.runAsync(() -> {
                for (int i = 0; i < 100; i++) {
                    assertThat(files.writeM3u(STREAMS, m3u.toString(), Optional.of(i % STREAMS.size()))).isPresent();
                }
            }, threads);
            CompletableFuture<Void> reader = CompletableFuture.runAsync(() -> {
                while (writing.get()) {
                    byte[] bytes;
                    try {
                        bytes = Files.readAllBytes(m3u);
                    } catch (IOException e) {
                        continue; // Windows: the file is being replaced right now
                    }
                    assertValid(bytes);
                    reads.incrementAndGet();
                }
            }, threads);

            try {
                CompletableFuture.allOf(curTrack, save).get();
            } finally {
                writing.set(false);
            }
            reader.get();
        }

        assertValid(Files.readAllBytes(m3u));
        assertThat(reads.get()).isPositive();
        try (var left = Files.list(dir)) {
            assertThat(left).containsExactly(m3u);
        }
    }

    private static void assertValid(byte[] bytes) {
        assertThat(bytes).startsWith(0xEF, 0xBB, 0xBF);
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        assertThat(text).startsWith("ï»¿#CURTRACK ").endsWith("\n");
        assertThat(M3uFormat.read(bytes, StandardCharsets.UTF_8))
                .extracting(M3uFormat.Entry::location).containsExactlyElementsOf(URLS);
    }

    private Path write(String content) throws IOException {
        Path file = Files.createTempFile(dir, "saved", ".m3u");
        Files.writeString(file, content, StandardCharsets.ISO_8859_1);
        return file;
    }
}
