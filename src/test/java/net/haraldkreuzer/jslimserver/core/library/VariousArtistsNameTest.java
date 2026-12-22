package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The artist of compilations (Perl: variousArtistString, variousArtistsObject — the pref variousArtistsString) */
class VariousArtistsNameTest {

    private LibrarySettings library = LibrarySettings.DEFAULTS;
    private ServerSettings settings = ServerSettings.DEFAULTS;
    private final ContributorRepository contributors = mock(ContributorRepository.class);
    private ContributorService service;

    @BeforeEach
    void setUp() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenAnswer(invocation -> settings);
        when(store.get(LibrarySettings.AREA)).thenAnswer(invocation -> library);
        service = new ContributorService(contributors, null, store, TestTexts.TRANSLATIONS, new SortText(store));
    }

    private static LibrarySettings named(LibrarySettings s, String name) {
        return s.withLibrary(s.library().withVariousArtistsName(Optional.ofNullable(name)));
    }

    private static ServerSettings language(ServerSettings s, String language) {
        return s.withText(s.text().withLanguage(language));
    }

    @Test
    void theName_ofTheSetting_elseTheTextOfTheServersLanguage() {
        assertThat(service.variousArtistsName()).isEqualTo("Various Artists");
        settings = language(settings, "DE");
        assertThat(service.variousArtistsName()).isEqualTo("Diverse Interpreten");
        library = named(library, "Sampler");
        assertThat(service.variousArtistsName()).isEqualTo("Sampler");
        // blank counts as not set
        library = named(library, "  ");
        assertThat(service.variousArtistsName()).isEqualTo("Diverse Interpreten");
    }

    @Test
    void aNewName_renamesTheContributorOfTheCompilations_withoutARescan() {
        Contributor va = new Contributor();
        va.setName("Various Artists");
        when(contributors.findByName("Various Artists")).thenReturn(Optional.of(va));
        when(contributors.findByName("Sampler")).thenReturn(Optional.empty());

        LibrarySettings before = library;
        library = named(library, "Sampler");
        service.renameVariousArtists(service.variousArtistsName(before, settings),
                service.variousArtistsName(library, settings));

        assertThat(va.getName()).isEqualTo("Sampler");
        assertThat(va.getNamesort()).isEqualTo("SAMPLER");
        verify(contributors).save(va);
    }

    @Test
    void anArtistOfTheNewName_isNotMergedWith() {
        Contributor va = new Contributor();
        va.setName("Various Artists");
        when(contributors.findByName("Various Artists")).thenReturn(Optional.of(va));
        when(contributors.findByName("Sampler")).thenReturn(Optional.of(new Contributor()));

        LibrarySettings before = library;
        library = named(library, "Sampler");
        service.renameVariousArtists(service.variousArtistsName(before, settings),
                service.variousArtistsName(library, settings));

        assertThat(va.getName()).isEqualTo("Various Artists");
        verify(contributors, never()).save(any());
    }
}
