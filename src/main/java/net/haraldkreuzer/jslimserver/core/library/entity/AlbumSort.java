package net.haraldkreuzer.jslimserver.core.library.entity;

/** The orders of the albums query (Perl: the sorts albumsQuery knows) */
public enum AlbumSort {
    /**
     * the last added to the library first (Perl: new). Unlike the LMS 8.3.0, which takes the time of the files: there
     * an old album whose tags were edited is a new one (the LMS 9.0 changed it as well)
     */
    NEW,
    /** the album with the last modified file first, as after its tags were edited (Perl: changed, since LMS 9) */
    CHANGED,
    /** by title (Perl: album) */
    ALBUM,
    /** by artist, year, title (Perl: artflow) */
    ARTFLOW,
    /** by artist, title (Perl: artistalbum) */
    ARTISTALBUM,
    /** by year, title (Perl: yearalbum) */
    YEARALBUM,
    /** by year, artist, title (Perl: yearartistalbum) */
    YEARARTISTALBUM,
    /** shuffled (Perl: random) */
    RANDOM;

    /** By a time of the tracks; only the first albums are listed (Browse.newMusicLimit) */
    public boolean byTime() {
        return this == NEW || this == CHANGED;
    }

    /** Some of the albums, picked by their time or at random: no alphabet or year to jump to, no other order */
    public boolean picks() {
        return byTime() || this == RANDOM;
    }
}
