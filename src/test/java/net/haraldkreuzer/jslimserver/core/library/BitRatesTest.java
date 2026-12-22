package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** How a bitrate is shown (Perl: Slim::Schema::Track buildPrettyBitRate) */
class BitRatesTest {

    private final Translations translations = mock(Translations.class);

    BitRatesTest() {
        when(translations.serverLookup("KBPS")).thenReturn("kbps");
    }

    @Test
    void aBitrateInKbpsWithItsMode() {
        assertThat(BitRates.pretty(1_411_200f, null, translations)).hasValue("1411kbps CBR");
        assertThat(BitRates.pretty(256_000, "1", translations)).hasValue("256kbps VBR");
    }

    @Test
    void noBitrateIsNone() {
        assertThat(BitRates.pretty(null, null, translations)).isEmpty();
        assertThat(BitRates.pretty(0f, "1", translations)).isEmpty();
    }
}
