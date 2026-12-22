package net.haraldkreuzer.jslimserver.core.i18n;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.UrlResource;

import java.net.MalformedURLException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The texts in all languages (Perl: Slim::Utils::Strings) */
class TranslationsTest {

    private final AtomicReference<ServerSettings> server = new AtomicReference<>(ServerSettings.DEFAULTS);
    private final Translations translations = new Translations(store());

    private SettingsStore store() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenAnswer(invocation -> server.get());
        return store;
    }

    private void language(String code) {
        server.set(server.get().withText(server.get().text().withLanguage(code)));
    }

    @Test
    void theServersLanguageTakesEffectAtOnce() {
        assertThat(translations.language()).isEqualTo(Language.EN);
        assertThat(translations.text("PLAYING")).isEqualTo("Now Playing");
        language("DE");
        assertThat(translations.language()).isEqualTo(Language.of("de"));
        assertThat(translations.text("PLAYING")).isEqualTo("Aktueller Titel");
    }

    @Test
    void anExplicitLanguage() {
        assertThat(translations.text(Language.of("DE"), "PLAYING")).isEqualTo("Aktueller Titel");
        assertThat(translations.text(Language.EN, "PLAYING")).isEqualTo("Now Playing");
    }

    @Test
    void aTokenWithoutTheLanguageHasItsEnglishText() {
        // Perl: storeString with the failsafe language
        assertThat(translations.text(Language.of("XX"), "PLAYING")).isEqualTo("Now Playing");
        assertThat(translations.exists(Language.of("XX"), "PLAYING")).isTrue();
    }

    @Test
    void aMissingToken() {
        // Perl: getString returns the token, string undef; lower case tokens never exist
        assertThat(translations.text("NO_SUCH_TOKEN_AT_ALL")).isEqualTo("NO_SUCH_TOKEN_AT_ALL");
        assertThat(translations.lookup("NO_SUCH_TOKEN_AT_ALL")).isNull();
        assertThat(translations.exists("NO_SUCH_TOKEN_AT_ALL")).isFalse();
        assertThat(translations.text("Playing")).isEqualTo("Playing");
    }

    @Test
    void tokensAreNotCaseSensitiveForLookup() {
        assertThat(translations.lookup("playing")).isEqualTo("Now Playing");
    }

    @Test
    void arguments() {
        assertThat(translations.text("PRESET", 3)).isEqualTo(String.format(translations.text("PRESET"), 3));
    }

    @Test
    void workInTheLanguageOfAClient() {
        // Perl: languageOverride for the time of a request; Slim::Utils::Strings::string stays the server's
        AtomicReference<String> during = new AtomicReference<>();
        translations.inLanguage(Language.of("DE"), () -> during.set(translations.language().code() + " "
                + translations.text("PLAYING") + " / " + translations.serverLookup("PLAYING")));
        assertThat(during.get()).isEqualTo("DE Aktueller Titel / Now Playing");
        assertThat(translations.language()).isEqualTo(Language.EN);
        assertThat(translations.text("PLAYING")).isEqualTo("Now Playing");
    }

    @Test
    void theLanguagesOfTheTexts() {
        assertThat(translations.languages()).contains(Language.EN, Language.of("DE"), Language.of("FR"));
    }

    @Test
    void thousandsWithTheSeparatorOfTheLanguage() {
        // Perl: Slim::Utils::Misc::delimitThousands
        assertThat(translations.delimitThousands(0)).isEqualTo("0");
        assertThat(translations.delimitThousands(999)).isEqualTo("999");
        assertThat(translations.delimitThousands(1234)).isEqualTo("1,234");
        assertThat(translations.delimitThousands(1234567)).isEqualTo("1,234,567");
        assertThat(translations.delimitThousands(-1234567)).isEqualTo("-1,234,567");
        language("DE");
        assertThat(translations.delimitThousands(1234567)).isEqualTo("1.234.567");
    }

    /** src/test/resources/strings/plugins/testplugin: its own text counts, a text of the core it brings along does not */
    @Test
    void aPluginDefinesOnlyItsOwnTexts() {
        Translations en = TestTexts.TRANSLATIONS;
        assertThat(en.text("PLUGIN_TESTPLUGIN_HELLO")).isEqualTo("Hello");
        assertThat(en.text("ALBUM")).isEqualTo("Album");
        assertThat(en.text("PLUGIN_RADIOBROWSER_MENU")).isEqualTo("Radio");
    }

    @Test
    void theTextsOfAPlugin_byTheirPrefix() {
        assertThat(Translations.ownsToken("radiobrowser", "PLUGIN_RADIOBROWSER_MENU")).isTrue();
        assertThat(Translations.ownsToken("audioscrobbler", "SETUP_PLUGIN_AUDIOSCROBBLER_ACCOUNTS")).isTrue();
        assertThat(Translations.ownsToken("audioscrobbler", "PLUGIN_AUDIOSCROBBLER")).isTrue();
        assertThat(Translations.ownsToken("radiobrowser", "ALBUM")).isFalse();
        assertThat(Translations.ownsToken("radiobrowser", "PLUGIN_AUDIOSCROBBLER_MODULE_NAME")).isFalse();
        assertThat(Translations.ownsToken("radio", "PLUGIN_RADIOBROWSER_MENU")).isFalse();
    }

    /** The plugin of a file by its path, also in a jar of its own */
    @Test
    void thePluginOfAFile_alsoInAJar() throws MalformedURLException {
        assertThat(Translations.pluginOf(new UrlResource(
                "jar:file:/plugins/weather.jar!/strings/plugins/weather/strings.txt"))).isEqualTo("weather");
        assertThat(Translations.pluginOf(new UrlResource("file:/x/classes/strings/core/favorites.txt"))).isNull();
        assertThat(Translations.pluginOf(new ByteArrayResource(new byte[0]))).isNull();
    }
}
