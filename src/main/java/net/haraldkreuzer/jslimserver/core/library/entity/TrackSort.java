package net.haraldkreuzer.jslimserver.core.library.entity;

/** Perl: the $order_by of titlesQuery */
public enum TrackSort {
    /** tracks.titlesort */
    TITLE,
    /** tracks.disc, tracks.tracknum, tracks.titlesort */
    TRACKNUM,
    /** albums.titlesort, tracks.disc, tracks.tracknum, tracks.titlesort */
    ALBUMTRACK
}
