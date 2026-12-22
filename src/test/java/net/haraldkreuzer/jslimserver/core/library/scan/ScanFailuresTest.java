package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.PlaylistTrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ScannedFileRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

/**
 * What a scan does with a file that fails: it is rolled back whole and skipped, the scan goes on, the next scan
 * reads it again; and the state that holds for one scan (the "No Artist" name of the server's language). A private
 * in-memory H2 database and a music folder of its own with copies of files of the repository's music/ (not in git;
 * without it the tests are skipped).
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:scanfailurestest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class ScanFailuresTest {

    private static final String AUDIO = "(Hot Butter) Popcorn.mp3";
    private static final String OTHER = "(Pop Tops) Mummy Blue.mp3";

    /** A cue sheet with two tracks of AUDIO */
    private static final String CUE = """
            PERFORMER "Cue Artist"
            TITLE "Cue Album"
            FILE "(Hot Butter) Popcorn.mp3" MP3
              TRACK 01 AUDIO
                TITLE "One"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Two"
                INDEX 01 00:30:00
            """;

    /** Not a cue sheet: INDEX 01 after a new FILE, before its TRACK (Perl: CUE.pm parse gives up) */
    private static final String INVALID_CUE = """
            FILE "(Hot Butter) Popcorn.mp3" MP3
              TRACK 01 AUDIO
                INDEX 01 00:00:00
            FILE "(Hot Butter) Popcorn.mp3" MP3
                INDEX 01 00:30:00
            """;

    @Autowired LibraryScanner scanner;
    @Autowired TrackRepository tracks;
    @Autowired ScannedFileRepository scannedFiles;
    @Autowired SettingsStore settings;
    @Autowired Translations translations;
    @MockitoSpyBean PlaylistTrackRepository playlistTracks;
    @MockitoSpyBean PlaylistService playlistService;

    private Path music;
    private Path folder;
    private LibrarySettings before;
    private ServerSettings serverBefore;

    @BeforeEach
    void setUp() throws IOException {
        music = Path.of(System.getProperty("jslimserver.test.music", "music"), "70er").toAbsolutePath();
        assumeTrue(Files.isDirectory(music), "no music folder " + music);
        folder = Files.createTempDirectory("scanfailures");
        before = settings.get(LibrarySettings.AREA);
        serverBefore = settings.get(ServerSettings.AREA);
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library()
                .withFolders(List.of(folder)).withPlaylistFolder(Optional.empty())));
    }

    @AfterEach
    void tearDown() throws IOException {
        reset(playlistTracks, playlistService);
        if (before != null) settings.update(LibrarySettings.AREA, s -> before);
        if (serverBefore != null) settings.update(ServerSettings.AREA, s -> serverBefore);
        if (folder != null) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(folder);
        }
    }

    @Test
    void aCueSheetThatCannotBeRead_isLeftOut_theScanGoesOn_andReadsItNextTime() throws IOException {
        copy(AUDIO, OTHER);
        Path cue = write("album.cue", INVALID_CUE);

        scanAndWait(new ScanRequest.Everything());

        assertThat(scanner.progress().failure()).isEmpty();
        assertThat(tracks.findByUrl(url(OTHER))).isPresent();
        assertThat(tracks.findByUrl(url(cue))).isEmpty();
        assertThat(scannedFiles.findByUrl(url(cue))).isEmpty();

        write("album.cue", CUE);
        Files.setLastModifiedTime(cue, FileTime.fromMillis(System.currentTimeMillis() + 60_000));
        scanAndWait(ScanRequest.Changes.all());

        assertThat(tracks.findByUrl(url(cue))).isPresent();
        assertThat(cueTracks()).extracting(Track::getTitle).containsExactlyInAnyOrder("One", "Two");
    }

    @Test
    void aCueSheetThatFailsWhileStored_isRolledBackWhole_theScanGoesOn_andReadsItNextTime() throws IOException {
        copy(AUDIO, OTHER);
        Path cue = write("album.cue", CUE);
        String cueUrl = url(cue);
        doThrow(new DataIntegrityViolationException("test: storing the cue sheet fails"))
                .when(playlistTracks).deleteByPlaylist(argThat(p -> p != null && cueUrl.equals(p.getUrl())));

        scanAndWait(new ScanRequest.Everything());

        // nothing of the sheet is left (its playlist row and tracks are not committed on their own)
        assertThat(scanner.progress().failure()).isEmpty();
        assertThat(tracks.findByUrl(cueUrl)).isEmpty();
        assertThat(cueTracks()).isEmpty();
        assertThat(scannedFiles.findByUrl(cueUrl)).isEmpty();
        // the scan went on: the other file is there, and the file the sheet would play is a track of its own (Perl:
        // no cur row, Local::new reads it)
        assertThat(tracks.findByUrl(url(OTHER))).isPresent();
        assertThat(tracks.findByUrl(url(AUDIO))).get().extracting(Track::getAudio).isEqualTo(true);

        reset(playlistTracks);
        scanAndWait(ScanRequest.Changes.all());

        assertThat(tracks.findByUrl(cueUrl)).isPresent();
        assertThat(cueTracks()).extracting(Track::getTitle).containsExactlyInAnyOrder("One", "Two");
        assertThat(tracks.findByUrl(url(AUDIO))).get().extracting(Track::getContent_type).isEqualTo("cur");
    }

    @Test
    void aChangedCueSheetThatCannotBeRead_keepsItsTracks_itsAudioFileStaysHidden() throws IOException {
        copy(AUDIO);
        Path cue = write("album.cue", CUE);
        scanAndWait(new ScanRequest.Everything());
        assertThat(cueTracks()).hasSize(2);

        write("album.cue", INVALID_CUE);
        Files.setLastModifiedTime(cue, FileTime.fromMillis(System.currentTimeMillis() + 60_000));
        scanAndWait(ScanRequest.Changes.all());

        // Perl: Local::new skips a file whose row is cur
        assertThat(cueTracks()).extracting(Track::getTitle).containsExactlyInAnyOrder("One", "Two");
        assertThat(tracks.findByUrl(url(AUDIO))).get().extracting(Track::getContent_type).isEqualTo("cur");
    }

    @Test
    void aDeletedCueSheet_itsAudioFileIsATrackOfItsOwnAgain() throws IOException {
        // the file was read as a track before the sheet came (scanned_files knows it)
        copy(AUDIO);
        scanAndWait(new ScanRequest.Everything());
        assertThat(scannedFiles.findByUrl(url(AUDIO))).isPresent();
        Path cue = write("album.cue", CUE);
        scanAndWait(ScanRequest.Changes.all());
        assertThat(tracks.findByUrl(url(AUDIO))).get().extracting(Track::getContent_type).isEqualTo("cur");

        Files.delete(cue);
        scanAndWait(ScanRequest.Changes.all());

        assertThat(cueTracks()).isEmpty();
        Track audio = tracks.findByUrl(url(AUDIO)).orElseThrow();
        assertThat(audio.getAudio()).isTrue();
        assertThat(audio.getContent_type()).isEqualTo("mp3");
    }

    @Test
    void aPlaylistThatFailsWhileStored_isRolledBack_theOthersAreRead_andItIsReadNextTime() throws IOException {
        Path playlists = Files.createTempDirectory("scanfailures-playlists");
        try {
            copy(AUDIO, OTHER);
            settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library()
                    .withPlaylistFolder(Optional.of(playlists))));
            String good = url(Files.writeString(playlists.resolve("good.m3u"), folder.resolve(AUDIO) + "\n"));
            String bad = url(Files.writeString(playlists.resolve("bad.m3u"), folder.resolve(OTHER) + "\n"));
            String later = url(Files.writeString(playlists.resolve("later.m3u"), folder.resolve(OTHER) + "\n"));
            doThrow(new DataIntegrityViolationException("test: storing the playlist fails"))
                    .when(playlistService).setTracks(argThat(p -> p != null && bad.equals(p.getUrl())), any());

            scanAndWait(new ScanRequest.Everything());

            // the scan went on and did not fail; the playlist that failed left nothing
            assertThat(scanner.progress().failure()).isEmpty();
            assertThat(tracks.findByUrl(good)).get().extracting(Track::getContent_type).isEqualTo("ssp");
            assertThat(tracks.findByUrl(later)).isPresent();
            assertThat(tracks.findByUrl(bad)).isEmpty();
            assertThat(scanner.progress().steps()).filteredOn(step -> step.name().equals("playlist")).singleElement()
                    .satisfies(step -> assertThat(step.total()).isEqualTo(3));

            reset(playlistService);
            scanAndWait(new ScanRequest.Playlists());

            assertThat(tracks.findByUrl(bad)).get().extracting(Track::getContent_type).isEqualTo("ssp");
        } finally {
            try (Stream<Path> files = Files.list(playlists)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(playlists);
        }
    }

    @Test
    void anotherServerLanguage_aNewTrackWithoutArtistComesUnderTheNewName() throws IOException {
        Path first = write("first.mp3", "no audio at all");
        scanAndWait(new ScanRequest.Everything());
        String english = translations.serverLookup("NO_ARTIST");
        assertThat(primaryArtist(first)).isEqualTo(english);

        settings.update(ServerSettings.AREA, s -> s.withText(s.text().withLanguage("DE")));
        Path second = write("second.mp3", "no audio either");
        scanAndWait(ScanRequest.Changes.all());

        assertThat(translations.serverLookup("NO_ARTIST")).isEqualTo("Kein Interpret").isNotEqualTo(english);
        assertThat(primaryArtist(second)).isEqualTo("Kein Interpret");
        // what was scanned before keeps its name (Perl: until the library is rebuilt)
        assertThat(primaryArtist(first)).isEqualTo(english);
    }

    // =================================================================================================================

    private void copy(String... names) throws IOException {
        for (String name : names) Files.copy(music.resolve(name), folder.resolve(name));
    }

    private Path write(String name, String content) throws IOException {
        return Files.writeString(folder.resolve(name), content, StandardCharsets.UTF_8);
    }

    private String url(String name) {
        return url(folder.resolve(name));
    }

    private static String url(Path file) {
        return FileUrls.fileURLFromPath(file);
    }

    private List<Track> cueTracks() {
        return tracks.findByUrlStartingWith(url(AUDIO) + "#");
    }

    private String primaryArtist(Path file) {
        return tracks.findByUrl(url(file)).orElseThrow().getPrimaryArtist().getName();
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
