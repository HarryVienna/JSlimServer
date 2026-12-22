package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.TestFlac;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * After files were changed, a scan of the changes leaves the same in the database as reading them for the first time:
 * every test writes files, scans, changes them, scans the changes, and compares with the library emptied and scanned
 * anew. Files of the test, a private in-memory H2 database.
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:rescandatatest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class RescanDataTest {

    /** What the scan makes, without ids and the times of the scan; an album is known by its tracks */
    private static final List<String> TABLES = List.of("""
            select t.url, t.title, t.titlesort, t.titlesearch, t.tracknum, t.disc, t.release_year, t.content_type,
                t.file_timestamp, t.filesize, t.secs, t.bitrate, t.vbr_scale, t.samplerate, t.samplesize, t.channels,
                t.cover, t.coverid, t.replay_gain, t.replay_peak, t.tagversion, t.dlna_profile, t.album_compilation,
                t.album_discs, t.album_sort, t.album_musicbrainz_id, t.album_replay_gain, t.album_replay_peak,
                a.title album, c.name artist, w.title work
            from tracks t left join albums a on a.id = t.album left join contributors c on c.id = t.primary_artist
                left join works w on w.id = t.work order by t.url""", """
            select (select listagg(t.url, ' ') within group (order by t.url) from tracks t where t.album = a.id) tracks,
                a.title, a.titlesort, a.titlesearch, a.compilation, a.release_year, a.artwork, a.disc, a.discc,
                a.replay_gain, a.replay_peak, a.musicbrainz_id, a.outdated, c.name artist
            from albums a left join contributors c on c.id = a.contributor order by tracks""", """
            select name, namesort, namesearch, musicbrainz_id from contributors order by name""", """
            select t.url, ct.role, c.name from contributor_track ct join tracks t on t.id = ct.track
                join contributors c on c.id = ct.contributor order by t.url, ct.role, c.name""", """
            select a.title, ca.role, c.name from contributor_album ca join albums a on a.id = ca.album
                join contributors c on c.id = ca.contributor order by a.title, ca.id""", """
            select t.url, g.name, g.namesort from genres g left join genre_track gt on gt.genre = g.id
                left join tracks t on t.id = gt.track order by t.url, g.name""", """
            select id from years order by id""", """
            select t.url, c.\"VALUE\" from comments c join tracks t on t.id = c.track order by t.url, c.\"VALUE\"""", """
            select url, timestamp, filesize from scanned_files order by url""");

    /** A MusicBrainz ID but for its last digit */
    private static final String BRAINZ = "8f468f36-8c7e-4fc1-9166-50664d26712";

    @TestConfiguration
    static class Scans {

        final List<LibraryEvent.ScanDone> done = new CopyOnWriteArrayList<>();

        @EventListener
        void on(LibraryEvent.ScanDone event) {
            done.add(event);
        }
    }

    @Autowired Scans scans;
    @Autowired LibraryScanner scanner;
    @Autowired SettingsStore settings;
    @Autowired JdbcTemplate database;

    @TempDir
    Path folder;

    /** The time of the files written next: later after every scan */
    private long time = System.currentTimeMillis() - 1_000_000;

    @BeforeEach
    void theMusicFolder() {
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library().withFolders(List.of(folder))
                .withPlaylistFolder(Optional.empty()).withPrecacheArtwork(true).withGroupDiscs(false)));
    }

    private void scan(ScanRequest request) {
        int before = scans.done.size();
        scanner.scan(request);
        // ScanDone comes after the scanner is free again
        for (int i = 0; i < 3000 && (scanner.scanning() || scans.done.size() == before); i++) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        assertThat(scanner.scanning()).as("the scan ends").isFalse();
        time += 100_000;
    }

    private List<List<Map<String, Object>>> library() {
        return TABLES.stream().map(database::queryForList).toList();
    }

    /** The changes are scanned: the library is as if the files were read for the first time */
    private void rescanIsAsTheFirstScan() {
        scan(ScanRequest.Changes.all());
        List<List<Map<String, Object>>> rescanned = library();
        scan(new ScanRequest.Everything());
        List<List<Map<String, Object>>> first = library();
        for (int i = 0; i < first.size(); i++) assertThat(rescanned.get(i)).isEqualTo(first.get(i));
    }

    private void write(String name, byte[] data) throws IOException {
        Path file = folder.resolve(name);
        Files.createDirectories(file.getParent());
        Files.write(file, data);
        Files.setLastModifiedTime(file, FileTime.fromMillis(time));
    }

    /** A track of the album with its usual tags and these ("NAME=value"; "NAME=" leaves a usual one out) */
    private void track(int number, String... tags) throws IOException {
        Map<String, String> all = new LinkedHashMap<>(Map.of("TITLE", "Track " + number, "ARTIST", "Band",
                "ALBUM", "Album", "GENRE", "Rock", "DATE", "1999", "TRACKNUMBER", String.valueOf(number)));
        for (String tag : tags) {
            String[] parts = tag.split("=", 2);
            all.put(parts[0], parts[1]);
        }
        List<String> comments = new ArrayList<>();
        all.forEach((name, value) -> {
            if (!value.isEmpty()) comments.add(name + "=" + value);
        });
        write("album/" + number + ".flac", TestFlac.file(TestFlac.block(0, false, TestFlac.streaminfo(44100)),
                TestFlac.block(4, true, TestFlac.comments(comments.toArray(String[]::new)))));
    }

    private void album(String... tags) throws IOException {
        for (int number = 1; number <= 3; number++) track(number, tags);
    }

    private <T> T one(String sql, Class<T> type) {
        return database.queryForObject(sql, type);
    }

    @Test
    void otherTags() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        album("ALBUM=Renamed", "GENRE=Jazz", "DATE=2005", "COMMENT=New", "DISCNUMBER=1");

        rescanIsAsTheFirstScan();
        assertThat(one("select count(*) from albums where title = 'Renamed'", Integer.class)).isEqualTo(1);
    }

    /** What orders the albums by the last added (AlbumSort.NEW) */
    private Long added(int number) {
        return database.queryForObject("select added_time from tracks where url like ?", Long.class,
                "%/" + number + ".flac");
    }

    @Test
    void aFileWithOtherTagsStaysAsOld_aNewFileIsAddedNow() throws IOException {
        track(1);
        long written = time / 1000;
        long start = System.currentTimeMillis() / 1000;
        scan(new ScanRequest.Everything());
        // the library is built: as old as its file
        assertThat(added(1)).isEqualTo(written);

        track(1, "GENRE=Jazz");
        track(2);
        scan(ScanRequest.Changes.all());
        assertThat(added(1)).isEqualTo(written);
        assertThat(added(2)).isGreaterThanOrEqualTo(start);

        // the library built anew knows it still
        long second = added(2);
        scan(new ScanRequest.Everything());
        assertThat(added(1)).isEqualTo(written);
        assertThat(added(2)).isEqualTo(second);
    }

    /** Its tags were edited before the library was built */
    @Test
    void aFileOlderThanItsLastChangeIsAsOldAsItsCreation() throws IOException {
        track(1);
        Path file = folder.resolve("album/1.flac");
        FileTime created = FileTime.fromMillis((time / 1000 - 50_000) * 1000);
        Files.setAttribute(file, "creationTime", created);
        Files.setLastModifiedTime(file, FileTime.fromMillis(time));
        assumeTrue(Files.readAttributes(file, BasicFileAttributes.class).creationTime().equals(created),
                "the file system keeps the creation");

        scan(new ScanRequest.Everything());
        assertThat(added(1)).isEqualTo(created.toMillis() / 1000);
    }

    @Test
    void aSheetIsAsOldAsItsFile_alsoWhenItIsReadAgain() throws IOException {
        track(1, "DISCNUMBER=1");
        long written = time / 1000;
        sheet("PERFORMER \"Band\"");
        scan(new ScanRequest.Everything());
        String cuts = "select distinct added_time from tracks where url like '%.flac#%'";
        assertThat(database.queryForList(cuts, Long.class)).containsExactly(written);

        sheet("PERFORMER \"Other\"");
        scan(ScanRequest.Changes.all());
        assertThat(database.queryForList(cuts, Long.class)).containsExactly(written);
    }

    @Test
    void aScanOfTheChangesInAnEmptyLibraryBuildsIt() throws IOException {
        track(1);
        long written = time / 1000;
        for (String table : List.of("genre_track", "genres")) database.update("delete from " + table);
        database.update("delete from scanned_files");
        scan(ScanRequest.Changes.all());
        assertThat(added(1)).isEqualTo(written);
    }

    @Test
    void aTrackWithoutItsNumber() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        track(2, "TRACKNUMBER=");

        rescanIsAsTheFirstScan();
        assertThat(one("select tracknum from tracks where title = 'Track 2'", Integer.class)).isNull();
    }

    @Test
    void aTrackWithoutItsAlbum_isInNoAlbum() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        track(2, "ALBUM=");

        rescanIsAsTheFirstScan();
        assertThat(one("select a.title from tracks t join albums a on a.id = t.album where t.title = 'Track 2'",
                String.class)).isEqualTo(one("select title from albums where title <> 'Album'", String.class));
        // and it stays there when it changes again
        track(2, "ALBUM=", "GENRE=Jazz");
        rescanIsAsTheFirstScan();
    }

    @Test
    void onlyTheTitleIsLeft() throws IOException {
        album("COMMENT=Text", "COMPOSER=Composer", "WORK=Work", "DISCNUMBER=1", "DISCTOTAL=2",
                "REPLAYGAIN_TRACK_GAIN=-6.50 dB", "REPLAYGAIN_ALBUM_GAIN=-5.00 dB");
        scan(new ScanRequest.Everything());
        album("ARTIST=", "ALBUM=", "GENRE=", "DATE=", "TRACKNUMBER=");

        rescanIsAsTheFirstScan();
    }

    /** The artist of the album, and whether it is a compilation */
    private void theAlbumIsBy(String artist, boolean compilation) {
        assertThat(database.queryForMap("""
                select c.name artist, a.compilation from albums a join contributors c on c.id = a.contributor"""))
                .containsEntry("artist", artist).containsEntry("compilation", compilation);
    }

    private List<String> contributors() {
        return database.queryForList("select name from contributors order by name", String.class);
    }

    @Test
    void aGuest_whereverItsTrackIs_makesACompilation() throws IOException {
        for (int guest = 1; guest <= 3; guest++) {
            album();
            track(guest, "ARTIST=Guest");
            scan(new ScanRequest.Everything());
            theAlbumIsBy("Various Artists", true);
        }
    }

    @Test
    void anotherArtistOnOneTrack_andCorrectedAgain() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        theAlbumIsBy("Band", false);

        track(2, "ARTIST=Guest");
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Various Artists", true);

        track(2);
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Band", false);
        assertThat(contributors()).containsExactly("Band");
    }

    @Test
    void anotherArtistOnAllTracks() throws IOException {
        album("COMPOSER=Composer");
        scan(new ScanRequest.Everything());
        album("ARTIST=Group", "COMPOSER=Other");

        rescanIsAsTheFirstScan();
        theAlbumIsBy("Group", false);
        assertThat(contributors()).containsExactly("Group", "Other");
    }

    @Test
    void theTrackOfTheGuestIsDeleted() throws IOException {
        album();
        track(2, "ARTIST=Guest");
        scan(new ScanRequest.Everything());
        Files.delete(folder.resolve("album/2.flac"));

        rescanIsAsTheFirstScan();
        theAlbumIsBy("Band", false);
        assertThat(contributors()).containsExactly("Band");
    }

    @Test
    void theTrackOfAGuestIsAdded() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        track(4, "ARTIST=Guest");

        rescanIsAsTheFirstScan();
        theAlbumIsBy("Various Artists", true);
    }

    @Test
    void theAlbumArtistStays_whoeverPlaysATrack() throws IOException {
        album("ALBUMARTIST=Band");
        scan(new ScanRequest.Everything());
        track(2, "ALBUMARTIST=Band", "ARTIST=Band feat. Guest");

        rescanIsAsTheFirstScan();
        theAlbumIsBy("Band", false);
    }

    @Test
    void anAlbumArtistIsAdded_andTakenAway() throws IOException {
        for (int number = 1; number <= 3; number++) track(number, "ARTIST=Artist " + number);
        scan(new ScanRequest.Everything());
        theAlbumIsBy("Various Artists", true);

        for (int number = 1; number <= 3; number++) track(number, "ARTIST=Artist " + number, "ALBUMARTIST=Band");
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Band", false);

        for (int number = 1; number <= 3; number++) track(number, "ARTIST=Artist " + number);
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Various Artists", true);
    }

    @Test
    void theCompilationTag() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        album("COMPILATION=1");
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Various Artists", true);

        album();
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Band", false);
    }

    @Test
    void theYearOfOneTrack() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        track(2, "DATE=2005");

        rescanIsAsTheFirstScan();
        assertThat(one("select release_year from albums", Integer.class)).isEqualTo(1999);
    }

    @Test
    void aDiscIsDeleted() throws IOException {
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library().withGroupDiscs(true)));
        for (int number = 1; number <= 4; number++) track(number, "DISCNUMBER=" + (number + 1) / 2);
        scan(new ScanRequest.Everything());
        assertThat(one("select discc from albums", Integer.class)).isEqualTo(2);
        Files.delete(folder.resolve("album/3.flac"));
        Files.delete(folder.resolve("album/4.flac"));

        rescanIsAsTheFirstScan();
        assertThat(one("select disc from albums", Integer.class)).isEqualTo(1);
    }

    @Test
    void whatTheTracksSayOfTheAlbum() throws IOException {
        album("ALBUMSORT=Sort", "MUSICBRAINZ_ALBUMID=" + BRAINZ + 1, "REPLAYGAIN_ALBUM_GAIN=-5.00 dB", "DISCTOTAL=3");
        scan(new ScanRequest.Everything());
        track(3);
        rescanIsAsTheFirstScan();
        album();
        rescanIsAsTheFirstScan();
        assertThat(one("select replay_gain from albums", Float.class)).isNull();
    }

    @Test
    void tracksAreAdded_toAnAlbumWithDiscNumbers() throws IOException {
        album("DISCNUMBER=1");
        scan(new ScanRequest.Everything());
        track(4, "DISCNUMBER=1", "ARTIST=Guest");
        rescanIsAsTheFirstScan();
        track(5, "DISCNUMBER=1", "ARTIST=Third");
        rescanIsAsTheFirstScan();
        theAlbumIsBy("Various Artists", true);
    }

    @Test
    void theDiscNumberOfAllTracks_andOfOne() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        album("DISCNUMBER=1");
        track(4, "DISCNUMBER=1");
        rescanIsAsTheFirstScan();
        assertThat(one("select count(*) from albums", Integer.class)).isEqualTo(1);

        track(2, "DISCNUMBER=2");
        rescanIsAsTheFirstScan();
        assertThat(one("select count(*) from albums", Integer.class)).isEqualTo(2);
    }

    @Test
    void theCaseOfTheTitleOfOneTrack() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        track(2, "ALBUM=ALBUM");
        rescanIsAsTheFirstScan();
    }

    @Test
    void twoAlbumsOfATitleInOneFolder_keepTheirTracks() throws IOException {
        for (int number = 1; number <= 6; number++) track(number, "MUSICBRAINZ_ALBUMID=" + BRAINZ + number % 2);
        scan(new ScanRequest.Everything());
        assertThat(one("select count(*) from albums", Integer.class)).isEqualTo(2);
        track(3, "MUSICBRAINZ_ALBUMID=" + BRAINZ + 1, "GENRE=Jazz");
        track(7, "MUSICBRAINZ_ALBUMID=" + BRAINZ + 1);
        rescanIsAsTheFirstScan();
    }

    @Test
    void anAlbumKeepsItsId_whenItsTagsChange() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        long id = one("select id from albums", Long.class);
        album("GENRE=Jazz", "DATE=2005", "ARTIST=Group", "DISCNUMBER=1");
        scan(ScanRequest.Changes.all());
        assertThat(one("select id from albums", Long.class)).isEqualTo(id);
    }

    private void image(String name, int size) throws IOException {
        write("album/" + name, new byte[size]);
    }

    private List<String> coverIds() {
        return database.queryForList("""
                select coverid from tracks union all select artwork from albums""", String.class);
    }

    @Test
    void anImageIsAdded_changed_andDeleted() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        image("cover.jpg", 100);
        rescanIsAsTheFirstScan();
        List<String> first = coverIds();
        assertThat(first).hasSize(4).doesNotContainNull().containsOnly(first.getFirst());

        image("cover.jpg", 200);
        rescanIsAsTheFirstScan();
        assertThat(coverIds()).doesNotContainNull().doesNotContain(first.getFirst());

        Files.delete(folder.resolve("album/cover.jpg"));
        rescanIsAsTheFirstScan();
        assertThat(coverIds()).containsOnlyNulls();
    }

    @Test
    void aBetterImageIsAdded() throws IOException {
        album();
        image("back.jpg", 100);
        scan(new ScanRequest.Everything());
        image("folder.jpg", 200);

        rescanIsAsTheFirstScan();
        assertThat(one("select distinct cover from tracks", String.class)).endsWith("folder.jpg");
    }

    @Test
    void thePictureInTheFilesWins_andGoes() throws IOException {
        image("cover.jpg", 100);
        for (int number = 1; number <= 3; number++) trackWithPicture(number);
        scan(new ScanRequest.Everything());
        assertThat(one("select distinct cover from tracks", String.class)).isEqualTo("50");

        track(2);
        rescanIsAsTheFirstScan();
        album();
        rescanIsAsTheFirstScan();
        assertThat(one("select distinct cover from tracks", String.class)).endsWith("cover.jpg");
    }

    private void trackWithPicture(int number) throws IOException {
        write("album/" + number + ".flac", TestFlac.file(TestFlac.block(0, false, TestFlac.streaminfo(44100)),
                TestFlac.block(6, false, TestFlac.picture(3, 50)),
                TestFlac.block(4, true, TestFlac.comments("TITLE=Track " + number, "ARTIST=Band", "ALBUM=Album"))));
    }

    @Test
    void anImageIsAddedBesideACueSheet_andDeleted() throws IOException {
        write("album/disc.flac", TestFlac.file(TestFlac.block(0, true, TestFlac.streaminfo(44100))));
        write("album/disc.cue", """
                PERFORMER "Band"
                TITLE "Album"
                FILE "disc.flac" WAVE
                  TRACK 01 AUDIO
                    TITLE "One"
                    INDEX 01 00:00:00
                  TRACK 02 AUDIO
                    TITLE "Two"
                    INDEX 01 00:00:20
                """.getBytes(StandardCharsets.UTF_8));
        scan(new ScanRequest.Everything());
        assertThat(one("select count(*) from tracks where album is not null", Integer.class)).isEqualTo(2);
        image("cover.jpg", 100);
        rescanIsAsTheFirstScan();
        assertThat(one("select count(*) from tracks where coverid is not null", Integer.class)).isEqualTo(2);

        Files.delete(folder.resolve("album/cover.jpg"));
        rescanIsAsTheFirstScan();
        assertThat(one("select count(*) from tracks where coverid is not null", Integer.class)).isZero();
    }

    @Test
    void theMusicFolderIsNotThere_theCoversStay() throws IOException {
        Path music = Files.createDirectory(folder.resolve("music"));
        settings.update(LibrarySettings.AREA, s -> s.withLibrary(s.library().withFolders(List.of(music))));
        write("music/1.flac", TestFlac.file(TestFlac.block(0, false, TestFlac.streaminfo(44100)),
                TestFlac.block(4, true, TestFlac.comments("TITLE=One", "ARTIST=Band", "ALBUM=Album"))));
        write("music/cover.jpg", new byte[100]);
        scan(new ScanRequest.Everything());
        List<String> before = coverIds();
        assertThat(before).hasSize(2).doesNotContainNull();

        Files.move(music, folder.resolve("away"));
        scan(ScanRequest.Changes.all());
        assertThat(coverIds()).isEqualTo(before);
    }

    @Test
    void nothingChanged_noChange() throws IOException {
        album();
        image("cover.jpg", 100);
        scan(new ScanRequest.Everything());
        List<List<Map<String, Object>>> before = library();

        scan(ScanRequest.Changes.all());
        assertThat(library()).isEqualTo(before);
        assertThat(scans.done.getLast().changes()).isZero();
    }

    @Test
    void aFileThatCannotBeReadAnyMore() throws IOException {
        album("COMMENT=Text", "DISCNUMBER=1");
        scan(new ScanRequest.Everything());
        write("album/2.flac", new byte[2000]);

        rescanIsAsTheFirstScan();
    }

    /** The albums with the number of their tracks, by the name of their artist */
    private List<String> albums() {
        return database.queryForList("""
                select c.name || ': ' || a.title || ' ' || count(*) from tracks t join albums a on a.id = t.album
                    join contributors c on c.id = a.contributor group by a.id, a.title, c.name
                order by c.name, a.title""",
                String.class);
    }

    @Test
    void twoArtistsWithAnAlbumOfTheSameTitle_inOneFolder() throws IOException {
        for (String disc : List.of("DISCNUMBER=1", "DISCNUMBER=")) {
            for (int number = 1; number <= 2; number++) {
                track(number, "ALBUM=Hits", "ARTIST=ABBA", "ALBUMARTIST=ABBA", disc);
                track(number + 2, "ALBUM=Other", "ARTIST=Band", "ALBUMARTIST=Band", disc);
                track(number + 4, "ALBUM=Hits", "ARTIST=Queen", "ALBUMARTIST=Queen", disc);
            }
            scan(new ScanRequest.Everything());
            assertThat(albums()).containsExactly("ABBA: Hits 2", "Band: Other 2", "Queen: Hits 2");

            track(5, "ALBUM=Hits", "ARTIST=Queen", "ALBUMARTIST=Queen", "GENRE=Jazz", disc);
            track(7, "ALBUM=Hits", "ARTIST=ABBA", "ALBUMARTIST=ABBA", disc);
            rescanIsAsTheFirstScan();
            assertThat(albums()).containsExactly("ABBA: Hits 3", "Band: Other 2", "Queen: Hits 2");
            Files.delete(folder.resolve("album/7.flac"));
        }
    }

    @Test
    void theOnlyTrackOfAYearLosesItsAlbum_theYearGoes() throws IOException {
        album();
        track(2, "DATE=2005");
        scan(new ScanRequest.Everything());
        track(2, "DATE=2005", "ALBUM=");

        rescanIsAsTheFirstScan();
        assertThat(database.queryForList("select id from years", Integer.class)).containsExactly(1999);
    }

    private void sheet(String... commands) throws IOException {
        write("album/disc.cue", (String.join("\n", commands) + """

                TITLE "Sheet"
                FILE "1.flac" WAVE
                  TRACK 01 AUDIO
                    TITLE "One"
                    PERFORMER "First"
                    INDEX 01 00:00:00
                  TRACK 02 AUDIO
                    TITLE "Two"
                    PERFORMER "Second"
                    INDEX 01 00:00:20
                """).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aSheetWithoutAnArtist_keepsItsAlbum_whenItChanges() throws IOException {
        write("album/1.flac", TestFlac.file(TestFlac.block(0, true, TestFlac.streaminfo(44100))));
        sheet("REM GENRE Rock");
        scan(new ScanRequest.Everything());
        theAlbumIsBy("Various Artists", true);
        long id = one("select id from albums", Long.class);

        sheet("REM GENRE Jazz");
        scan(ScanRequest.Changes.all());
        assertThat(one("select id from albums", Long.class)).isEqualTo(id);
        sheet("REM GENRE Pop", "REM DATE 2001");
        rescanIsAsTheFirstScan();
    }

    @Test
    void whatASheetSaysOfItsAlbum_andWhatItsFileAdds() throws IOException {
        track(1, "DISCTOTAL=3", "DATE=1999", "REPLAYGAIN_ALBUM_PEAK=0.5");
        sheet("PERFORMER \"Band\"", "REM DISCNUMBER 2", "REM REPLAYGAIN_ALBUM_GAIN -5.00 dB");
        scan(new ScanRequest.Everything());

        assertThat(database.queryForMap("""
                select title, disc, discc, release_year, replay_gain, replay_peak from albums"""))
                .containsEntry("title", "Sheet").containsEntry("disc", 2).containsEntry("discc", 3)
                .containsEntry("release_year", 1999).containsEntry("replay_gain", -5f)
                .containsEntry("replay_peak", 0.5f);
        assertThat(database.queryForList("""
                select g.name from genres g join genre_track gt on gt.genre = g.id""", String.class))
                .containsExactly("Rock", "Rock");
    }

    @Test
    void aSheetIsAddedBesideItsFile_andDeletedAgain() throws IOException {
        track(1, "DISCNUMBER=1", "COMMENT=Text", "REPLAYGAIN_TRACK_GAIN=-6.50 dB");
        image("cover.jpg", 100);
        scan(new ScanRequest.Everything());
        sheet("PERFORMER \"Band\"");
        rescanIsAsTheFirstScan();
        assertThat(albums()).containsExactly("Band: Sheet 2");

        Files.delete(folder.resolve("album/disc.cue"));
        rescanIsAsTheFirstScan();
        assertThat(albums()).containsExactly("Band: Album 1");
    }

    private int changes() {
        return scans.done.getLast().changes();
    }

    @Test
    void aNewFileIsOneChange_withAnImage_andAnImageAloneIsOneForItsAlbum() throws IOException {
        scan(new ScanRequest.Everything());
        image("cover.jpg", 100);
        album();
        scan(ScanRequest.Changes.all());
        assertThat(changes()).isEqualTo(3);

        image("cover.jpg", 200);
        scan(ScanRequest.Changes.all());
        assertThat(changes()).isEqualTo(1);
    }

    @Test
    void onlyTheCoversOfTheScannedFolderAreLookedAt() throws IOException {
        album();
        write("second/1.flac", Files.readAllBytes(folder.resolve("album/1.flac")));
        scan(new ScanRequest.Everything());
        image("cover.jpg", 100);

        scan(new ScanRequest.Playlists());
        scan(new ScanRequest.Changes(Optional.of(folder.resolve("second"))));
        assertThat(coverIds()).containsOnlyNulls();

        scan(new ScanRequest.Changes(Optional.of(folder.resolve("album"))));
        assertThat(one("select count(*) from tracks where coverid is not null", Integer.class)).isEqualTo(3);
        rescanIsAsTheFirstScan();
    }

    @Test
    void anAlbumWithoutTracksIsLeft_aScanWithoutChangesRemovesIt() throws IOException {
        album();
        scan(new ScanRequest.Everything());
        database.update("insert into albums (title, outdated) values ('Left', true)");

        scan(ScanRequest.Changes.all());
        assertThat(changes()).isZero();
        assertThat(albums()).hasSize(1);
        assertThat(one("select count(*) from albums", Integer.class)).isEqualTo(1);
    }
}
