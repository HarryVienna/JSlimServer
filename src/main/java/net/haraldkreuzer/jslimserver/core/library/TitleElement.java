package net.haraldkreuzer.jslimserver.core.library;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A word a title format replaces by a value of the track (Perl: the keys of Slim::Music::TitleFormatter
 * %parsedFormats). The columns of the track a user would name are elements as they are; the internal ones (ids, search
 * and sort keys of the scanner, times as epoch seconds, cover cache) are not, a format naming them keeps the word.
 */
public enum TitleElement {

    // the columns of the track (Perl: Slim::Schema::Track attributes, in upper case)
    TITLE, TITLESORT, TRACKNUM, YEAR, SECS, SAMPLERATE, SAMPLESIZE, CHANNELS, FILESIZE, CONTENT_TYPE, URL, LOSSLESS,
    REMOTE, VBR_SCALE, TAGVERSION, DLNA_PROFILE, REPLAY_GAIN, REPLAY_PEAK, MUSICBRAINZ_ID, LYRICS,

    // the columns the formatter shows in its own way
    /** the bitrate as "320kbps CBR" */
    BITRATE,
    /** the disc number, not for the only disc of an album */
    DISC,

    // the other elements
    /** the name of the content type ("FLAC") */
    CT,
    /** the album, not "No Album" */
    ALBUM,
    ALBUMSORT,
    /** the number of discs of the album, only if it has several */
    DISCC,
    /** the artists, joined with " & ", not "No Artist" */
    ARTIST,
    ARTISTSORT,
    COMPOSER, CONDUCTOR, BAND,
    /** the genre, not "No Genre" */
    GENRE,
    COMMENT,
    /** the length as "4:05" */
    DURATION,
    /** the parts of the path of the file: drive, folder, name without extension, extension, name */
    VOLUME, PATH, FILE, EXT, FILE_EXT("FILE.EXT"),
    /** now, in the formats of the server */
    LONGDATE, SHORTDATE, CURRTIME,
    /** the words in the language of the server */
    FROM, BY;

    private static final Map<String, TitleElement> BY_TOKEN = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(TitleElement::token, Function.identity()));

    private final String token;

    TitleElement() {
        this.token = name();
    }

    TitleElement(String token) {
        this.token = token;
    }

    /** The word in a format */
    public String token() {
        return token;
    }

    /** The element this word names, null for any other word */
    public static TitleElement of(String token) {
        return BY_TOKEN.get(token);
    }
}
