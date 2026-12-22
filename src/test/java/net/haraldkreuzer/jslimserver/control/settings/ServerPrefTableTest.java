package net.haraldkreuzer.jslimserver.control.settings;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.ScanType;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.JiveAlbumSort;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import org.junit.jupiter.api.Test;


import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The LMS names of the server settings. */
class ServerPrefTableTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private static final Path MUSIC = Path.of("C:\\Users\\Harald\\Music").toAbsolutePath();
    private static final Path VIDEOS = Path.of("D:\\Users\\Harald\\Videos").toAbsolutePath();

    private static final ServerSettings SERVER = ServerSettings.DEFAULTS;
    private static final LibrarySettings LIBRARY = LibrarySettings.DEFAULTS;

    private static <T extends Record> Object read(String name, T settings) {
        return readAny(ServerPrefTable.named(name).orElseThrow(), settings);
    }

    private static <T extends Record> T write(String name, T settings, Object value) {
        return writeAny(ServerPrefTable.named(name).orElseThrow(), settings, value);
    }

    @Test
    void theDefaultsAreValid() {
        assertThat(VALIDATOR.validate(SERVER)).isEmpty();
        assertThat(VALIDATOR.validate(LIBRARY)).isEmpty();
    }

    @Test
    void everyPrefWritesBackWhatItReads() {
        for (LmsPref<?> pref : ServerPrefTable.ALL) {
            Record defaults = ((SettingsArea.Global<?>) pref.area()).defaults();
            Object lms = readAny(pref, defaults);
            assertThat(writeAny(pref, defaults, lms)).as(pref.name()).isEqualTo(defaults);
        }
    }

    @Test
    void theScheduledRescan_asPerlKeepsIt() {
        assertThat(read("rescanTime", LIBRARY)).isEqualTo("32400");
        assertThat(read("rescanType", LIBRARY)).isEqualTo("1rescan");
        LibrarySettings wipe = write("rescanType", LIBRARY, "2wipedb");
        assertThat(wipe.rescan().type()).isEqualTo(ScanType.EVERYTHING);
        LibrarySettings oneOClock = write("rescanTime", LIBRARY, "3600");
        assertThat(oneOClock.rescan().time()).isEqualTo(LocalTime.of(1, 0));
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> Object readAny(LmsPref<?> pref, T record) {
        return ((LmsPref<T>) pref).read().apply(record);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> T writeAny(LmsPref<?> pref, T record, Object value) {
        return ((LmsPref<T>) pref).write().apply(record, value);
    }

    @Test
    void whatAPlayersDisplayShows() {
        assertThat(read("showYear", SERVER)).isEqualTo("0");
        assertThat(read("displaytexttimeout", SERVER)).isEqualTo("1");
        assertThat(write("displaytexttimeout", SERVER, "2.5").text().messageDuration())
                .isEqualTo(Duration.ofMillis(2500));
        assertThat(write("showArtist", SERVER, 1).text().showArtist()).isTrue();
    }

    @Test
    void theNamesAreUnique() {
        assertThat(ServerPrefTable.ALL.stream().map(LmsPref::name).distinct()).hasSameSizeAs(ServerPrefTable.ALL);
    }

    @Test
    void flagsAreZeroOrOneAndTakePerlsTruth() {
        assertThat(read("groupdiscs", LIBRARY)).isEqualTo("1");
        for (Object no : List.of("0", "", 0))
            assertThat(write("groupdiscs", LIBRARY, no).library().groupDiscs()).as("%s", no).isFalse();
        assertThat(write("useTPE2AsAlbumArtist", LIBRARY, 1).library().tpe2AsAlbumArtist()).isTrue();
    }

    @Test
    void theNoFiltersAreTheFiltersTurnedRound() {
        assertThat(read("noGenreFilter", LIBRARY)).isEqualTo("0");
        assertThat(write("noGenreFilter", LIBRARY, "1").browse().filterAlbumsByGenre()).isFalse();
        assertThat(write("noRoleFilter", LIBRARY, "1").browse().filterAlbumsByRole()).isFalse();
    }

    @Test
    void theRolesInArtistsAreOnePrefEach() {
        LibrarySettings settings = write("composerInArtists", LIBRARY, "1");
        settings = write("bandInArtists", settings, 1);

        assertThat(settings.browse().rolesInArtists()).containsExactlyInAnyOrder(ContributorRole.COMPOSER, ContributorRole.BAND);
        assertThat(read("conductorInArtists", settings)).isEqualTo("0");
        assertThat(read("composerInArtists", write("composerInArtists", settings, "0"))).isEqualTo("0");
    }

    @Test
    void theMusicFoldersAreMediadirs_theIgnoreListsAreNoSettings() {
        LibrarySettings settings = write("mediadirs", LIBRARY, List.of(MUSIC.toString(), VIDEOS.toString()));

        assertThat(settings.library().folders()).containsExactly(MUSIC, VIDEOS);
        assertThat(read("mediadirs", settings)).isEqualTo(List.of(MUSIC.toString(), VIDEOS.toString()));

        Path more = Path.of("E:\\Music").toAbsolutePath();
        settings = write("mediadirs", settings, List.of(VIDEOS.toString(), more.toString()));
        assertThat(settings.library().folders()).containsExactly(VIDEOS, more);

        // only music, no folder options per media type: ServerPrefs answers these names itself
        assertThat(ServerPrefTable.named("ignoreInAudioScan")).isEmpty();
        assertThat(ServerPrefTable.named("ignoreInVideoScan")).isEmpty();
        assertThat(ServerPrefTable.named("ignoreInImageScan")).isEmpty();
    }

    @Test
    void aListPrefIsNotSetFromOneValue() {
        assertThatThrownBy(() -> write("mediadirs", LIBRARY, MUSIC.toString()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> write("titleFormat", SERVER, "TITLE"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void codesOfTheLms() {
        assertThat(read("jivealbumsort", LIBRARY)).isEqualTo("album");
        assertThat(write("jivealbumsort", LIBRARY, "artistalbum").browse().jiveAlbumSort())
                .isEqualTo(JiveAlbumSort.ARTIST_ALBUM);
        assertThatThrownBy(() -> write("jivealbumsort", LIBRARY, "random"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(read("defeatDestructiveTouchToPlay", LIBRARY)).isEqualTo("4");
        assertThat(write("defeatDestructiveTouchToPlay", LIBRARY, "0").browse().touchToPlay())
                .isEqualTo(TouchToPlay.REPLACE);
        assertThatThrownBy(() -> write("defeatDestructiveTouchToPlay", LIBRARY, "5"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noneAndUnlimitedAreEmpty() {
        assertThat(write("maxPlaylistLength", SERVER, "0").queue().maxLength()).isEqualTo(OptionalInt.empty());
        assertThat(read("maxPlaylistLength", write("maxPlaylistLength", SERVER, "0"))).isEqualTo("0");
        assertThat(write("playlistdir", LIBRARY, "").library().playlistFolder()).isEmpty();
        assertThat(write("skipsentinel", LIBRARY, ".noscan").library().skipMarkerFile()).contains(".noscan");
        assertThat(read("libraryname", SERVER)).isEqualTo("");
    }

    @Test
    void textsAndNumbers() {
        assertThat(read("ignoredarticles", LIBRARY)).isEqualTo("The El La Los Las Le Les");
        assertThat(write("ignoredarticles", LIBRARY, " Der  Die Das ").library().ignoredArticles())
                .containsExactly("Der", "Die", "Das");
        assertThat(read("bufferSecs", SERVER)).isEqualTo("3");
        assertThat(write("bufferSecs", SERVER, 10).streaming().buffer()).isEqualTo(Duration.ofSeconds(10));
        assertThat(write("language", SERVER, "de").text().language()).isEqualTo("DE");
        assertThatThrownBy(() -> write("itemsPerPage", LIBRARY, "many"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theServerUuidIsTheIdentity() {
        UUID uuid = UUID.fromString("1b10108f-e667-47fb-9987-fb59ee7a0fb0");
        @SuppressWarnings("unchecked")
        LmsPref<ServerSettings> pref = (LmsPref<ServerSettings>) ServerPrefTable.named("server_uuid").orElseThrow();

        ServerSettings written = pref.write().apply(SERVER, uuid.toString());
        assertThat(written.identity()).isEqualTo(new ServerSettings.Identity(Optional.empty(), uuid));
        assertThat(pref.read().apply(written)).isEqualTo(uuid.toString());
    }
}
