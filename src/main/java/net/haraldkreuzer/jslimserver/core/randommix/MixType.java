package net.haraldkreuzer.jslimserver.core.randommix;

import java.util.Arrays;
import java.util.Optional;

/**
 * The kinds of Random Mix (Perl: Slim::Plugin::RandomPlay @mixTypes): a mix of tracks, of whole albums, of all the
 * tracks of artists, or of the tracks of a year.
 */
public enum MixType {

    TRACK("track", "RANDOMMIX_TRACK"),
    CONTRIBUTOR("contributor", "RANDOMMIX_CONTRIBUTOR"),
    ALBUM("album", "RANDOMMIX_ALBUM"),
    YEAR("year", "RANDOMMIX_YEAR");

    /** The name in a randomplay:// URL (Perl: the type of ProtocolHandler::overridePlayback) */
    private final String urlName;
    /** The name of the mix (Song Mix, Artist Mix …) */
    private final String token;

    MixType(String urlName, String token) {
        this.urlName = urlName;
        this.token = token;
    }

    public String urlName() {
        return urlName;
    }

    public String token() {
        return token;
    }

    /** The name of one of its choices, an album, artist or year (Perl: PLUGIN_RANDOM_<TYPE>_ITEM) */
    public String itemToken() {
        return token + "_ITEM";
    }

    /**
     * Perl: $type =~ /track|year/ — the mix keeps a number of tracks ahead of the playing one; the others add one
     * album or artist when the last one has played
     */
    public boolean byTracks() {
        return this == TRACK || this == YEAR;
    }

    /** The kind named in a randomplay:// URL */
    public static Optional<MixType> ofUrlName(String name) {
        return Arrays.stream(values()).filter(type -> type.urlName.equalsIgnoreCase(name)).findFirst();
    }
}
