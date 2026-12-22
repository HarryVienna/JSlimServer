package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.ScannedFileRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Cue sheets across scans: the audio files they play, a sheet that changes. A private in-memory H2 database and a
 * music folder of its own with copies of files of the repository's music/ (not in git; without it the tests are
 * skipped).
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:cuesheetscantest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class CueSheetScanTest {

    private static final String A = "(Hot Butter) Popcorn.mp3";
    private static final String B = "(Pop Tops) Mummy Blue.mp3";

    @Autowired LibraryScanner scanner;
    @Autowired TrackRepository tracks;
    @Autowired ScannedFileRepository scannedFiles;
    @Autowired SettingsStore settings;
    @Autowired Events events;
    @Autowired JdbcTemplate jdbc;

    private Path music;
    private Path folder;
    private LibrarySettings before;

    /** The library events of a scan */
    static class Events {
        final List<LibraryEvent> seen = new CopyOnWriteArrayList<>();

        @EventListener
        void on(LibraryEvent event) {
            seen.add(event);
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        Events events() {
            return new Events();
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        music = Path.of(System.getProperty("jslimserver.test.music", "music"), "70er").toAbsolutePath();
        assumeTrue(Files.isDirectory(music), "no music folder " + music);
        folder = Files.createTempDirectory("cuesheets");
        before = settings.get(LibrarySettings.AREA);
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library()
                .withFolders(List.of(folder)).withPlaylistFolder(Optional.empty())));
    }

    @AfterEach
    void tearDown() throws IOException {
        if (before != null) settings.update(LibrarySettings.AREA, s -> before);
        if (folder != null) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(folder);
        }
    }

    // =================================================================================================================
    // The audio file a sheet plays
    // =================================================================================================================

    @Test
    void aSheetAndItsFile_unchanged_nothingCountsAsChanged() throws IOException {
        copy(A);
        sheet(A, "Cue Album");
        scanAndWait(new ScanRequest.Everything());
        assertThat(scannedFiles.findByUrl(url(A))).as("the file the sheet plays is remembered").isPresent();
        events.seen.clear();

        scanAndWait(ScanRequest.Changes.all());

        assertThat(changedStepTotal()).isZero();
        assertThat(events.seen).containsExactly(new LibraryEvent.ScanDone(0, new LibraryEvent.ScanDone.Completed()));
    }

    @Test
    void theFileASheetPlaysChanges_theSheetIsReadAgain_thenNothingMore() throws IOException {
        copy(A);
        sheet(A, "Cue Album");
        scanAndWait(new ScanRequest.Everything());
        long read = tracks.findByUrl(url("album.cue")).orElseThrow().getUpdatedTime();
        Files.setLastModifiedTime(folder.resolve(A), FileTime.fromMillis(System.currentTimeMillis() + 120_000));
        sleepASecond();

        scanAndWait(ScanRequest.Changes.all());

        assertThat(changedStepTotal()).isEqualTo(1);
        assertThat(tracks.findByUrl(url("album.cue")).orElseThrow().getUpdatedTime()).isGreaterThan(read);
        assertThat(cueTracks(A)).extracting(Track::getTimestamp)
                .containsOnly(Files.getLastModifiedTime(folder.resolve(A)).toMillis() / 1000);

        scanAndWait(ScanRequest.Changes.all());
        assertThat(changedStepTotal()).isZero();
    }

    // =================================================================================================================
    // A sheet that changes
    // =================================================================================================================

    @Test
    void aSheetPlaysAnotherFile_itsOldTracksGo_theOldFileIsATrackAgainInTheSameScan() throws IOException {
        copy(A, B);
        sheet(A, "Cue Album");
        scanAndWait(new ScanRequest.Everything());
        assertThat(cueTracks(A)).extracting(Track::getTitle).containsExactlyInAnyOrder("One", "Two");

        sheet(B, "Cue Album B");
        Files.setLastModifiedTime(folder.resolve("album.cue"), FileTime.fromMillis(System.currentTimeMillis() + 60_000));
        scanAndWait(ScanRequest.Changes.all());

        assertThat(cueTracks(A)).isEmpty();
        assertThat(cueTracks(B)).extracting(Track::getTitle).containsExactlyInAnyOrder("One", "Two");
        assertThat(cueTracks(B)).extracting(t -> t.getAlbum().getTitle()).containsOnly("Cue Album B");
        Track a = tracks.findByUrl(url(A)).orElseThrow();
        assertThat(a.getContent_type()).isEqualTo("mp3");
        assertThat(a.getAudio()).isTrue();
        assertThat(a.getAlbum()).isNotNull();
        assertThat(tracks.findByUrl(url(B))).get().extracting(Track::getContent_type).isEqualTo("cur");
        assertThat(tracks.findAll()).noneMatch(t -> t.getAlbum() != null && "Cue Album".equals(t.getAlbum().getTitle()));
    }

    @Test
    void aFileThatWasATrack_takenByASheet_keepsNoAlbumOrArtist() throws IOException {
        copy(A);
        scanAndWait(new ScanRequest.Everything());
        assertThat(tracks.findByUrl(url(A))).get().extracting(Track::getAlbum).isNotNull();

        sheet(A, "Cue Album");
        scanAndWait(ScanRequest.Changes.all());

        Track a = tracks.findByUrl(url(A)).orElseThrow();
        assertThat(a.getContent_type()).isEqualTo("cur");
        assertThat(a.getAlbum()).isNull();
        assertThat(a.getPrimaryArtist()).isNull();
        // the file's album had no other track: it is gone, only the sheet's album is left
        assertThat(tracks.findAll()).filteredOn(t -> t.getAlbum() != null)
                .extracting(t -> t.getAlbum().getTitle()).containsOnly("Cue Album");
    }

    // =================================================================================================================
    // What the file is
    // =================================================================================================================

    @Test
    void aSheetOnALosslessFile_theFileAndItsTracksAreLossless() throws IOException {
        dsf("dsd.dsf", 60);
        sheet("dsd.dsf", "DSD Album");

        scanAndWait(new ScanRequest.Everything());

        assertThat(tracks.findByUrl(url("dsd.dsf"))).get().extracting(Track::getLossless).isEqualTo(true);
        assertThat(cueTracks("dsd.dsf")).hasSize(2).allSatisfy(track -> {
            assertThat(track.getContent_type()).isEqualTo("dsf");
            assertThat(track.getLossless()).isTrue();
        });
    }

    // =================================================================================================================

    @Test
    void theGenreOfASheetChanges_itsTracksHaveTheNewOneOnly_theOldOneGoes() throws IOException {
        copy(A);
        sheet(A, "Cue Album", "Rock");
        scanAndWait(new ScanRequest.Everything());
        assertThat(genresOf(A)).containsOnly("Rock");

        sheet(A, "Cue Album", "Jazz");
        Files.setLastModifiedTime(folder.resolve("album.cue"), FileTime.fromMillis(System.currentTimeMillis() + 60_000));
        scanAndWait(ScanRequest.Changes.all());

        assertThat(genresOf(A)).containsExactly("Jazz", "Jazz");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM genres WHERE name = 'Rock'", Integer.class)).isZero();
    }

    private void copy(String... names) throws IOException {
        for (String name : names) Files.copy(music.resolve(name), folder.resolve(name));
    }

    /** A silent DSF file (DSD64, stereo) of that many seconds, without tags */
    private void dsf(String name, int seconds) throws IOException {
        int rate = 2822400;
        byte[] audio = new byte[2 * 4096 * 4];
        ByteBuffer b = ByteBuffer.allocate(92 + audio.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("DSD ".getBytes(StandardCharsets.US_ASCII)).putLong(28).putLong(92 + audio.length).putLong(0);
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putLong(52).putInt(1).putInt(0).putInt(2).putInt(2)
                .putInt(rate).putInt(1).putLong((long) rate * seconds).putInt(4096).putInt(0);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putLong(12 + audio.length).put(audio);
        Files.write(folder.resolve(name), b.array());
    }

    /** album.cue with two tracks of the file */
    private Path sheet(String file, String album) throws IOException {
        return sheet(file, album, null);
    }

    /** album.cue with two tracks of the file, and the genre of the sheet (none: null) */
    private Path sheet(String file, String album, String genre) throws IOException {
        return Files.writeString(folder.resolve("album.cue"), (genre != null ? "REM GENRE \"" + genre + "\"\n" : "") + """
                PERFORMER "Cue Artist"
                TITLE "%s"
                FILE "%s" MP3
                  TRACK 01 AUDIO
                    TITLE "One"
                    INDEX 01 00:00:00
                  TRACK 02 AUDIO
                    TITLE "Two"
                    INDEX 01 00:30:00
                """.formatted(album, file), StandardCharsets.UTF_8);
    }

    private String url(String name) {
        return FileUrls.fileURLFromPath(folder.resolve(name));
    }

    /** The genres of the tracks of the sheet on the file, one row per track and genre */
    private List<String> genresOf(String file) {
        return jdbc.queryForList("SELECT g.name FROM genres g JOIN genre_track gt ON gt.genre = g.id"
                + " JOIN tracks t ON t.id = gt.track WHERE t.url LIKE ?", String.class, url(file) + "#%");
    }

    private List<Track> cueTracks(String file) {
        return tracks.findByUrlStartingWith(url(file) + "#");
    }

    /** The files the last scan counted as changed in the folder */
    private long changedStepTotal() {
        return scanner.progress().steps().stream().filter(step -> step.name().equals("directory_changed"))
                .mapToLong(ScanProgress.Step::total).sum();
    }

    private static void sleepASecond() {
        try {
            Thread.sleep(1100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void scanAndWait(ScanRequest request) {
        scanner.scan(request);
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
