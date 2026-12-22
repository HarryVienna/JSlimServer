package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * The name of the contributor of the compilations changes while a scan runs (Perl: the scanner process keeps its
 * variousArtistsObject; the server renames it later). The scan is held at its start until the settings are changed. A
 * private in-memory H2 database and a music folder of its own with copies of a compilation of the repository's music/
 * (not in git; without it the tests are skipped).
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:variousartistsscantest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class VariousArtistsScanTest {

    private static final List<String> FILES = List.of(
            "(Hot Butter) Popcorn.mp3", "(Simon & Garfunkel) El Condor Pasa.mp3", "(Pop Tops) Mummy Blue.mp3");
    private static final String LATER = "(Thom Pace) Maybe.mp3";

    @Autowired LibraryScanner scanner;
    @Autowired ContributorRepository contributors;
    @Autowired TrackRepository tracks;
    @Autowired SettingsStore settings;
    @MockitoSpyBean LibraryCleanup cleanup;

    private Path music;
    private Path folder;
    private LibrarySettings before;
    /** Armed: the next scan waits at its start until it is counted down */
    private final AtomicReference<CountDownLatch> hold = new AtomicReference<>();
    private final CountDownLatch held = new CountDownLatch(1);

    @BeforeEach
    void setUp() throws IOException {
        music = Path.of(System.getProperty("jslimserver.test.music", "music"), "70er").toAbsolutePath();
        assumeTrue(Files.isDirectory(music), "no music folder " + music);
        folder = Files.createTempDirectory("variousartists");
        for (String file : FILES) Files.copy(music.resolve(file), folder.resolve(file));
        before = settings.get(LibrarySettings.AREA);
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library()
                .withFolders(List.of(folder)).withPlaylistFolder(Optional.empty())));
        scanAndWait(new ScanRequest.Everything());
        assertThat(names()).containsExactly("Various Artists");
        doAnswer(invocation -> {
            CountDownLatch latch = hold.getAndSet(null);
            if (latch != null) {
                held.countDown();
                latch.await(30, TimeUnit.SECONDS);
            }
            return invocation.callRealMethod();
        }).when(cleanup).files(anyString());
    }

    @AfterEach
    void tearDown() throws IOException {
        reset(cleanup);
        if (before != null) settings.update(LibrarySettings.AREA, s -> before);
        if (folder != null) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(folder);
        }
    }

    @Test
    void renamedAndBackWhileTheScanRuns_oneContributor_ofTheName() throws Exception {
        CountDownLatch release = holdTheNextScan();
        Files.copy(music.resolve(LATER), folder.resolve(LATER));
        scanner.scan(ScanRequest.Changes.all());
        assertThat(held.await(30, TimeUnit.SECONDS)).as("the scan started").isTrue();

        name("P2VA");
        name(null);
        release.countDown();
        waitForScan();

        assertThat(names()).containsExactly("Various Artists");
        assertThat(albumArtist(LATER)).isEqualTo("Various Artists");
    }

    @Test
    void renamedWhileTheScanRuns_renamedWhenItEnds_noSecondOne() throws Exception {
        CountDownLatch release = holdTheNextScan();
        Files.copy(music.resolve(LATER), folder.resolve(LATER));
        scanner.scan(ScanRequest.Changes.all());
        assertThat(held.await(30, TimeUnit.SECONDS)).as("the scan started").isTrue();

        name("P2VA");
        // the scan files the compilations under the name it started with
        assertThat(names()).containsExactly("Various Artists");
        release.countDown();
        waitForScan();

        assertThat(names()).containsExactly("P2VA");
        assertThat(albumArtist(LATER)).isEqualTo("P2VA");
        assertThat(albumArtist(FILES.getFirst())).isEqualTo("P2VA");
    }

    @Test
    void renamedWhileNoScanRuns_atOnce() {
        name("P2VA");
        assertThat(names()).containsExactly("P2VA");
        name(null);
        assertThat(names()).containsExactly("Various Artists");
    }

    // =================================================================================================================

    private CountDownLatch holdTheNextScan() {
        CountDownLatch release = new CountDownLatch(1);
        hold.set(release);
        return release;
    }

    private void name(String name) {
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library()
                .withVariousArtistsName(Optional.ofNullable(name))));
    }

    /** The contributors that are, or were for a moment, the artist of the compilations */
    private List<String> names() {
        return contributors.findAll().stream().map(Contributor::getName)
                .filter(name -> name.equals("Various Artists") || name.equals("P2VA")).sorted().toList();
    }

    private String albumArtist(String file) {
        return tracks.findByUrl(FileUrls.fileURLFromPath(folder.resolve(file))).orElseThrow().getAlbum()
                .getContributor().getName();
    }

    private void scanAndWait(ScanRequest request) {
        scanner.scan(request);
        waitForScan();
    }

    private void waitForScan() {
        for (int i = 0; i < 600 && scanner.scanning(); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        assertThat(scanner.scanning()).as("the scan ends").isFalse();
    }
}
