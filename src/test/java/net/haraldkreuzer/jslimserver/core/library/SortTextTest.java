package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The sort and search forms of names and titles (Perl: Slim::Utils::Text), the articles from the settings */
class SortTextTest {

    private static LibrarySettings withArticles(List<String> articles) {
        LibrarySettings s = LibrarySettings.DEFAULTS;
        return s.withLibrary(s.library().withIgnoredArticles(articles));
    }

    private static SortText sortText(LibrarySettings settings) {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(LibrarySettings.AREA)).thenReturn(settings);
        return new SortText(store);
    }

    @Test
    void theSortFormLeavesOutTheArticlesOfTheSettings() {
        SortText text = sortText(withArticles(List.of("Die", "Der")));

        assertThat(text.ignoreCaseArticles("Die Ärzte")).isEqualTo("ÄRZTE");
        assertThat(text.ignoreCaseArticles("The Animals")).isEqualTo("THE ANIMALS");
        assertThat(text.ignoreCaseArticles("L.A. Mix")).isEqualTo("L A MIX");
    }

    @Test
    void theDefaultsOfTheSettingsAreTheArticlesOfTheLms() {
        assertThat(sortText(LibrarySettings.DEFAULTS).ignoreCaseArticles("the animals")).isEqualTo("ANIMALS");
    }

    @Test
    void changedArticlesCountFromTheChange() {
        LibrarySettings before = LibrarySettings.DEFAULTS;
        LibrarySettings after = withArticles(List.of("Die"));
        SortText text = sortText(before);

        text.onSettings(new SettingsChanged.Global<>(LibrarySettings.AREA, before, after));

        assertThat(text.ignoreCaseArticles("Die Ärzte")).isEqualTo("ÄRZTE");
        assertThat(text.ignoreCaseArticles("The Animals")).isEqualTo("THE ANIMALS");
    }

    @Test
    void theSearchFormsKeepTheArticles() {
        assertThat(SortText.ignoreCase("The Animals", true)).isEqualTo("THE ANIMALS");
        assertThat(SearchPatterns.of("the an", false)).containsExactly("THE AN%", "% THE AN%");
        assertThat(SearchPatterns.of("the an", true)).containsExactly("%THE AN%");
    }
}
