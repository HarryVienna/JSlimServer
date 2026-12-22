package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Language;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The language of Accept-Language (Perl: Slim::Web::JSONRPC handleURI) */
class AcceptLanguageTest {

    private static final Set<Language> KNOWN = Set.of(Language.EN, new Language("DE"), new Language("ZH_CN"));

    @Test
    void squeezePlaySendsTheBareCode() {
        assertThat(AcceptLanguage.of("DE", KNOWN)).isEqualTo(new Language("DE"));
        assertThat(AcceptLanguage.of("de", KNOWN)).isEqualTo(new Language("DE"));
    }

    @Test
    void theHighestQualityWins() {
        assertThat(AcceptLanguage.of("en;q=0.5, de;q=0.9", KNOWN)).isEqualTo(new Language("DE"));
        assertThat(AcceptLanguage.of("fr, de;q=0.9", KNOWN)).isEqualTo(new Language("FR"));
    }

    @Test
    void aLocaleBecomesItsLanguageUnlessTheServerKnowsIt() {
        assertThat(AcceptLanguage.of("de-AT,de;q=0.9", KNOWN)).isEqualTo(new Language("DE"));
        assertThat(AcceptLanguage.of("zh-CN", KNOWN)).isEqualTo(new Language("ZH_CN"));
    }

    @Test
    void noHeader() {
        assertThat(AcceptLanguage.of(null, KNOWN)).isNull();
        assertThat(AcceptLanguage.of(" ", KNOWN)).isNull();
    }
}
