package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * What the file of a track says about its album, besides the album's title and artist; each null without the tag. The
 * album itself is made from all its tracks (AlbumSummary).
 *
 * @param compilation   COMPILATION: it is one, or it is none
 * @param discs         DISCC, the number of discs
 * @param sort          ALBUMSORT
 * @param musicbrainzId MUSICBRAINZ_ALBUM_ID
 * @param replayGain    REPLAYGAIN_ALBUM_GAIN
 * @param replayPeak    REPLAYGAIN_ALBUM_PEAK
 */
@Embeddable
public record AlbumTags(
        @Column(name = "album_compilation") Boolean compilation,
        @Column(name = "album_discs") Integer discs,
        @Column(name = "album_sort") String sort,
        @Column(name = "album_musicbrainz_id", length = 40) String musicbrainzId,
        @Column(name = "album_replay_gain") Float replayGain,
        @Column(name = "album_replay_peak") Float replayPeak) {

    /** A file that says nothing about its album */
    public static final AlbumTags NONE = new AlbumTags(null, null, null, null, null, null);
}
