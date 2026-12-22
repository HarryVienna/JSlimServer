package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Folder;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.FolderRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.event.EventListener;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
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
 * The scan of the music folders (Perl: Slim::Utils::Scanner::Local rescan, wipecache) on a private in-memory H2
 * database and a music folder of its own with copies of small files of the repository's music/ (not in git; without
 * it the tests are skipped).
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:libraryscannertest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class LibraryScannerTest {

    private static final List<String> FILES = List.of(
            "(Hot Butter) Popcorn.mp3", "(Simon & Garfunkel) El Condor Pasa.mp3", "(Pop Tops) Mummy Blue.mp3");

    @Autowired LibraryScanner scanner;
    @Autowired TrackRepository tracks;
    @Autowired AlbumRepository albums;
    @Autowired ContributorRepository contributors;
    @Autowired SettingsStore settings;
    @Autowired TrackService trackService;
    @Autowired FolderRepository folders;
    @Autowired Events events;
    @Autowired ArtworkCacheService artworkCache;

    private Path folder;
    private LibrarySettings.Library before;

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
        Path music = Path.of(System.getProperty("jslimserver.test.music", "music"), "70er").toAbsolutePath();
        assumeTrue(Files.isDirectory(music), "no music folder " + music);
        folder = Files.createTempDirectory("scan");
        for (String file : FILES) Files.copy(music.resolve(file), folder.resolve(file));
        before = settings.get(LibrarySettings.AREA).library();
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library()
                .withFolders(List.of(folder)).withPlaylistFolder(Optional.empty())
                // the artwork step writes too (it needs a transaction of its own)
                .withPrecacheArtwork(true)));
        scanAndWait(new ScanRequest.Everything());
        events.seen.clear();
    }

    @AfterEach
    void tearDown() throws IOException {
        if (before != null) settings.update(LibrarySettings.AREA, s -> s.withLibrary(before));
        if (folder != null) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(folder);
        }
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

    private Optional<String> url(String file) {
        return Optional.of(FileUrls.fileURLFromPath(folder.resolve(file)));
    }

    @Test
    void everything_theFilesWithTheirAlbumsAndArtists() {
        assertThat(FILES).allSatisfy(file -> assertThat(tracks.findByUrl(url(file).orElseThrow())).isPresent());
        assertThat(scanner.lastScanTime()).isPositive();
        assertThat(scanner.progress().steps()).extracting(ScanProgress.Step::name)
                .contains("discovering_directory", "directory_deleted", "directory_changed", "directory_new",
                        "precacheArtwork");
        assertThat(scanner.progress().failure()).isEmpty();
    }

    @Test
    void everything_emptiesTheArtworkCache() {
        // Perl: wipeAllData — ArtworkCache->wipe; the rendered covers of the old cover ids go with the library
        artworkCache.set("f043f743/cover_41x41_m.png", "image/png", null, "cover.jpg", new byte[] {1});
        artworkCache.set("imageproxy/http://x.org/a.png/image.png", "image/png", null, "http://x.org/a.png", new byte[] {2});

        scanAndWait(new ScanRequest.Everything());

        assertThat(artworkCache.get("f043f743/cover_41x41_m.png")).isEmpty();
        assertThat(artworkCache.get("imageproxy/http://x.org/a.png/image.png")).isEmpty();
    }

    @Test
    void changes_aDeletedFileGoes_withWhatNoTrackHasAnyMore() throws IOException {
        String popcorn = url(FILES.get(0)).orElseThrow();
        var track = tracks.findByUrl(popcorn).orElseThrow();
        long albumId = track.getAlbum().getId();
        boolean albumAlone = tracks.findByAlbumIdSorted(albumId).size() == 1;
        Files.delete(folder.resolve(FILES.get(0)));

        scanAndWait(ScanRequest.Changes.all());

        assertThat(tracks.findByUrl(popcorn)).isEmpty();
        if (albumAlone) assertThat(albums.findById(albumId)).isEmpty();
        assertThat(events.seen).contains(new LibraryEvent.TrackDeleted(track.getId(), popcorn));
        assertThat(events.seen).containsOnlyOnce(new LibraryEvent.ScanDone(1, new LibraryEvent.ScanDone.Completed()));
        assertThat(tracks.findByUrl(url(FILES.get(1)).orElseThrow())).isPresent();
    }

    @Test
    void changes_aNewFileComes_aChangedOneIsReadAgain_theOthersNot() throws IOException {
        Path music = Path.of(System.getProperty("jslimserver.test.music", "music"), "70er").toAbsolutePath();
        String added = "(Thom Pace) Maybe.mp3";
        Files.copy(music.resolve(added), folder.resolve(added));
        Path changed = folder.resolve(FILES.get(1));
        Files.setLastModifiedTime(changed, FileTime.fromMillis(System.currentTimeMillis() + 60_000));

        scanAndWait(ScanRequest.Changes.all());

        String addedUrl = url(added).orElseThrow();
        assertThat(tracks.findByUrl(addedUrl)).isPresent();
        assertThat(events.seen).anyMatch(e -> e instanceof LibraryEvent.TrackAdded a && a.url().equals(addedUrl));
        assertThat(events.seen).anyMatch(e -> e instanceof LibraryEvent.TrackChanged c
                && c.url().equals(FileUrls.fileURLFromPath(changed)));
        assertThat(events.seen).noneMatch(e -> e instanceof LibraryEvent.TrackChanged c
                && c.url().equals(url(FILES.get(2)).orElseThrow()));
    }

    @Test
    void theLastFileOfAnAlbumGoes_theAlbumAndItsArtistGoToo() throws IOException {
        Path music = Path.of(System.getProperty("jslimserver.test.music", "music"), "Spooks - S I O S O S")
                .toAbsolutePath();
        assumeTrue(Files.isDirectory(music), "no folder " + music);
        String mission = "02. The Mission.mp3";
        Files.copy(music.resolve(mission), folder.resolve(mission));
        scanAndWait(ScanRequest.Changes.all());
        var track = tracks.findByUrl(url(mission).orElseThrow()).orElseThrow();
        long albumId = track.getAlbum().getId();
        long artistId = track.getPrimaryArtist().getId();
        assertThat(tracks.findByAlbumIdSorted(albumId)).hasSize(1);

        Files.delete(folder.resolve(mission));
        scanAndWait(ScanRequest.Changes.all());

        assertThat(albums.findById(albumId)).isEmpty();
        assertThat(contributors.findById(artistId)).isEmpty();
        assertThat(tracks.findByUrl(url(FILES.get(0)).orElseThrow())).isPresent();
    }

    @Test
    void albums_aCopyInAnotherFolderIsAnotherAlbum_differentArtistsMakeACompilation() throws IOException {
        var popcorn = tracks.findByUrl(url(FILES.get(0)).orElseThrow()).orElseThrow();
        var condor = tracks.findByUrl(url(FILES.get(1)).orElseThrow()).orElseThrow();
        // Perl: _createOrUpdateAlbum — without disc information the album must have a track in the same folder;
        // mergeSingleVAAlbum — the artists of its tracks differ: a compilation of Various Artists
        assertThat(condor.getAlbum().getId()).isEqualTo(popcorn.getAlbum().getId());
        var album = albums.findById(popcorn.getAlbum().getId()).orElseThrow();
        assertThat(album.getCompilation()).isTrue();
        assertThat(album.getContributor().getName()).isEqualTo("Various Artists");

        Path copies = Files.createDirectory(folder.resolve("copies"));
        Files.copy(folder.resolve(FILES.get(0)), copies.resolve(FILES.get(0)));
        scanAndWait(ScanRequest.Changes.all());
        var copy = tracks.findByUrl(FileUrls.fileURLFromPath(copies.resolve(FILES.get(0)))).orElseThrow();
        assertThat(copy.getAlbum().getId()).isNotEqualTo(popcorn.getAlbum().getId());
        Files.delete(copies.resolve(FILES.get(0)));
        Files.delete(copies);
    }

    @Test
    void oneFolder_onlyWhatIsInIt() throws IOException {
        Files.delete(folder.resolve(FILES.get(0)));
        scanAndWait(new ScanRequest.Changes(Optional.of(folder.resolve("nothing-here"))));
        // a folder that is no music folder: nothing happens
        assertThat(tracks.findByUrl(url(FILES.get(0)).orElseThrow())).isPresent();
        scanAndWait(new ScanRequest.Changes(Optional.of(folder)));
        assertThat(tracks.findByUrl(url(FILES.get(0)).orElseThrow())).isEmpty();
    }

    @Test
    void aFolderOutsideTheMusicFolders_isNotScanned_andNothingGoes() throws IOException {
        // rescan <dir> hands every folder to the scanner (only music: no inactive folders)
        Files.delete(folder.resolve(FILES.get(0)));
        scanAndWait(new ScanRequest.Changes(Optional.of(folder.getParent())));
        assertThat(FILES).allSatisfy(file -> assertThat(tracks.findByUrl(url(file).orElseThrow())).isPresent());
    }

    @Test
    void aFolderThatIsGone_itsTracksGo() throws IOException {
        Path sub = Files.createDirectory(folder.resolve("gone"));
        Files.copy(folder.resolve(FILES.get(0)), sub.resolve(FILES.get(0)));
        scanAndWait(new ScanRequest.Changes(Optional.of(sub)));
        String url = FileUrls.fileURLFromPath(sub.resolve(FILES.get(0)));
        assertThat(tracks.findByUrl(url)).isPresent();

        Files.delete(sub.resolve(FILES.get(0)));
        Files.delete(sub);
        // Perl: Local::find finds no file there — every track under the folder is deleted
        scanAndWait(new ScanRequest.Changes(Optional.of(sub)));
        assertThat(tracks.findByUrl(url)).isEmpty();
        assertThat(tracks.findByUrl(url(FILES.get(0)).orElseThrow())).isPresent();
    }

    @Test
    void aRemovedMusicFolder_itsTracksGo_aMissingOneKeepsThem() throws IOException {
        Path second = Files.createTempDirectory("scan2");
        try {
            Files.copy(folder.resolve(FILES.get(0)), second.resolve(FILES.get(0)));
            String url = FileUrls.fileURLFromPath(second.resolve(FILES.get(0)));
            settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library().withFolders(List.of(
                    folder, second))));
            scanAndWait(ScanRequest.Changes.all());
            assertThat(tracks.findByUrl(url)).isPresent();

            // still set, but not there (a drive not mounted): its tracks stay
            Path moved = second.resolveSibling(second.getFileName() + "-away");
            Files.move(second, moved);
            scanAndWait(ScanRequest.Changes.all());
            assertThat(tracks.findByUrl(url)).isPresent();
            Files.move(moved, second);

            // no longer a music folder: its tracks go, the others stay
            events.seen.clear();
            settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library().withFolders(List.of(
                    folder))));
            scanAndWait(ScanRequest.Changes.all());
            assertThat(tracks.findByUrl(url)).isEmpty();
            assertThat(FILES).allSatisfy(file -> assertThat(tracks.findByUrl(url(file).orElseThrow())).isPresent());
            assertThat(events.seen).anyMatch(e -> e instanceof LibraryEvent.TrackDeleted d && d.url().equals(url));
            assertThat(folders.findAll()).noneMatch(f -> f.getUrl().startsWith(FileUrls.fileURLFromPath(second)));
        } finally {
            try (Stream<Path> files = Files.list(second)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(second);
        }
    }

    @Test
    void aFolderIsAFolder_notATrack_andGoesWhenItIsGone() throws IOException {
        Path sub = Files.createDirectory(folder.resolve("browsed"));
        String url = FileUrls.fileURLFromPath(sub);
        // Perl: objectForUrl of a directory makes a 'dir' track — here a Folder with an id of its own
        LibraryItem made = trackService.findOrCreateItem(url);
        assertThat(made).isInstanceOf(Folder.class);
        long id = made.id();
        assertThat(made.contentType()).isEqualTo("dir");
        assertThat(trackService.findOrCreateTrack(url)).isNull();
        assertThat(trackService.findFolder(id)).isInstanceOf(Folder.class);
        assertThat(tracks.findByUrl(url)).isEmpty();

        Files.delete(sub);
        scanAndWait(ScanRequest.Changes.all());
        assertThat(folders.findById(id)).isEmpty();
    }

    @Test
    void aRequestWhileScanningWaits_equalOnesOnce() throws IOException {
        Files.delete(folder.resolve(FILES.get(0)));
        scanner.scan(new ScanRequest.Everything());
        scanner.scan(ScanRequest.Changes.all());
        scanner.scan(ScanRequest.Changes.all());
        waitForScan();
        assertThat(tracks.findByUrl(url(FILES.get(0)).orElseThrow())).isEmpty();
        assertThat(events.seen.stream().filter(LibraryEvent.ScanDone.class::isInstance).count()).isEqualTo(2);
    }

    @Test
    void abort_theScanEnds_andSaysSo() throws InterruptedException {
        scanner.scan(new ScanRequest.Everything());
        for (int i = 0; i < 100 && scanner.progress().steps().isEmpty() && scanner.scanning(); i++) Thread.sleep(5);
        assumeTrue(scanner.abort(), "the scan was over before it could be aborted");
        waitForScan();
        assertThat(scanner.progress().failure()).contains("SCAN_ABORTED");
        assertThat(events.seen).filteredOn(LibraryEvent.ScanDone.class::isInstance).singleElement()
                .extracting(e -> ((LibraryEvent.ScanDone) e).end()).isEqualTo(new LibraryEvent.ScanDone.Aborted());
        // the next scan starts anew: its own steps, not aborted
        scanAndWait(ScanRequest.Changes.all());
        assertThat(scanner.progress().failure()).isEmpty();
        assertThat(scanner.progress().steps()).noneMatch(ScanProgress.Step::active);
        assertThat(FILES).allSatisfy(file -> assertThat(tracks.findByUrl(url(file).orElseThrow())).isPresent());
    }

    @Test
    void theLikePatternOfAFolder() {
        assertThat(LibraryCleanup.like("file:///C:/music_1/100%/")).isEqualTo("file:///C:/music\\_1/100\\%/");
    }
}
