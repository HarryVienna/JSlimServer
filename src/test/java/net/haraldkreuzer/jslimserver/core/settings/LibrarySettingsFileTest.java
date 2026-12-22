package net.haraldkreuzer.jslimserver.core.settings;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The music folders in library.yaml: only their paths (only music: no folder options per media type). */
class LibrarySettingsFileTest {

    private static final Path MUSIC = Path.of("C:\\Users\\Harald\\Music").toAbsolutePath();
    private static final Path CDS = Path.of("M:\\CDs").toAbsolutePath();

    @TempDir
    Path prefs;

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final List<SettingsStore> stores = new ArrayList<>();

    private SettingsStore store() {
        SettingsStore store = new SettingsStore(prefs, validator, event -> { });
        stores.add(store);
        return store;
    }

    @AfterEach
    void tearDown() {
        stores.forEach(SettingsStore::close);
    }

    private Path file() {
        return prefs.resolve("library.yaml");
    }

    @Test
    void theFoldersAreAListOfPaths_readAndWritten() throws IOException {
        Files.writeString(file(), "library:\n  folders:\n  - " + MUSIC + "\n  - " + CDS + "\n");

        SettingsStore store = store();
        assertThat(store.get(LibrarySettings.AREA).library().folders()).containsExactly(MUSIC, CDS);

        store.update(LibrarySettings.AREA, s -> s.withBrowse(s.browse().withItemsPerPage(20)));
        store.close();

        assertThat(Files.readString(file())).contains("  folders:\n  - " + MUSIC + "\n  - " + CDS + "\n");
        assertThat(store().get(LibrarySettings.AREA).library().folders()).containsExactly(MUSIC, CDS);
    }

    @Test
    void theFormerEntriesWithMediaTypesAreNoPaths_theFileStaysAsItIs() throws IOException {
        // an older form of the file; there is no migration of it
        SettingsStore first = store();
        first.update(LibrarySettings.AREA, s -> s.withLibrary(s.library().withFolders(List.of(MUSIC))));
        first.close();
        String written = Files.readString(file());
        String old = written.replace("  folders:\n  - " + MUSIC + "\n",
                "  folders:\n  - path: " + MUSIC + "\n    audio: false\n    video: true\n    images: true\n");
        assertThat(old).isNotEqualTo(written);
        Files.writeString(file(), old);

        // not readable: the default for this value, with a warning; no key is missing, so nothing is written
        assertThat(store().get(LibrarySettings.AREA).library().folders())
                .isEqualTo(LibrarySettings.DEFAULTS.library().folders());
        assertThat(Files.readString(file())).isEqualTo(old);
    }

    @Test
    void aRelativeFolderIsNotValid() throws IOException {
        Files.writeString(file(), "library:\n  folders:\n  - music\n");

        assertThat(store().get(LibrarySettings.AREA).library().folders())
                .isEqualTo(LibrarySettings.DEFAULTS.library().folders());
    }
}
