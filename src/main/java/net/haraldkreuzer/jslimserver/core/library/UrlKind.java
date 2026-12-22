package net.haraldkreuzer.jslimserver.core.library;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

/** What a URL of an entry is: how it plays and whether it opens (Perl: the type of an item — audio, playlist, link) */
public enum UrlKind {
    /** a track or a stream that plays as it is */
    AUDIO,
    /** a list of tracks: a playlist file, an album, artist, genre or year of the library (db:), a remote playlist */
    PLAYLIST,
    /** a menu from elsewhere to browse (an OPML feed, a radio directory) */
    LINK;

    /**
     * The kind of a type as the LMS names it (Perl: the type of an item, 'audio' if none; XMLBrowser also has link,
     * opml, outline … — all menus). Also reads the settings files: the name of the kind, and the LMS type that older
     * player.yaml files keep for a preset.
     */
    @JsonCreator
    public static UrlKind ofType(String type) {
        if (type == null || type.isEmpty()) return AUDIO;
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "audio" -> AUDIO;
            case "playlist" -> PLAYLIST;
            default -> LINK;
        };
    }

    /** The type as the LMS names it (Perl: audio, playlist, link) */
    public String type() {
        return name().toLowerCase(Locale.ROOT);
    }
}
