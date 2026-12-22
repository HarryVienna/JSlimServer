package net.haraldkreuzer.jslimserver.core.library.scan;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Perl: Slim::Schema processReplayGainTags, _createOrUpdateAlbum — a gain or peak tag as a number */
class ReplayGainTagsTest {

    @Test
    void theNumberWithoutDbAndSpaces_aCommaIsTheDecimalPoint() {
        assertThat(TrackImport.gainValue("-6.00 dB")).isEqualTo(-6.0f);
        assertThat(TrackImport.gainValue("+1.5 DB")).isEqualTo(1.5f);
        assertThat(TrackImport.gainValue("-3,25 dB")).isEqualTo(-3.25f);   // bug 6900
        assertThat(TrackImport.gainValue("0.988525")).isEqualTo(0.988525f);
    }

    @Test
    void noneOrNoNumber_isNone() {
        assertThat(TrackImport.gainValue(null)).isNull();
        assertThat(TrackImport.gainValue("loud")).isNull();                  // bug 15483
        assertThat(TrackImport.gainValue("")).isNull();
    }
}
