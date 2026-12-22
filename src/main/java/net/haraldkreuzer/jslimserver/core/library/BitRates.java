package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;

import java.util.Optional;

/** How a bitrate is shown */
public final class BitRates {

    private BitRates() {
    }

    /**
     * Perl: Slim::Schema::Track buildPrettyBitRate — "1411kbps CBR" (VBR if a vbr_scale is set); empty without a
     * bitrate (Perl gives 0 there, which the wire format writes, see TrackTags).
     *
     * @param bitrate bits per second
     */
    public static Optional<String> pretty(Number bitrate, String vbrScale, Translations translations) {
        if (bitrate == null || bitrate.doubleValue() == 0) return Optional.empty();
        String mode = vbrScale != null ? "VBR" : "CBR";
        return Optional.of((long) (bitrate.doubleValue() / 1000) + translations.serverLookup("KBPS") + " " + mode);
    }
}
