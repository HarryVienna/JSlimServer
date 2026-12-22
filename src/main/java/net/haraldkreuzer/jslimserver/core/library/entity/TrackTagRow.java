package net.haraldkreuzer.jslimserver.core.library.entity;

/**
 * A track of the tag data query: its columns, and those of the joined tables (null if not joined: genre with
 * joinGenres, contributor with joinContributors, album with joinAlbums). The joined columns come from the first
 * joined row (Perl: SQLite bare columns with GROUP BY tracks.id).
 */
public record TrackTagRow(long id, String title, String titlesort, Long album, Double secs, Integer tracknum,
                   Integer year, String contentType, Float bitrate, String vbrScale, Long filesize, String cover,
                   Long timestamp, Long addedTime, Long updatedTime, Integer samplerate, Integer channels,
                   Integer samplesize, String url, String lyrics, Boolean remote, String coverid,
                   Float replayGain, Integer disc, Long primaryArtist,
                   String genreName, Long genreId, String contributorName, Long contributorId,
                   String albumTitle, String albumTitlesort, Integer albumDiscc, String albumArtwork,
                   Boolean albumCompilation, Float albumReplayGain, String tagversion, String dlnaProfile) {

    /** Without tag version and DLNA profile */
    public TrackTagRow(long id, String title, String titlesort, Long album, Double secs, Integer tracknum,
                       Integer year, String contentType, Float bitrate, String vbrScale, Long filesize, String cover,
                       Long timestamp, Long addedTime, Long updatedTime, Integer samplerate, Integer channels,
                       Integer samplesize, String url, String lyrics, Boolean remote, String coverid,
                       Float replayGain, Integer disc, Long primaryArtist,
                       String genreName, Long genreId, String contributorName, Long contributorId,
                       String albumTitle, String albumTitlesort, Integer albumDiscc, String albumArtwork,
                       Boolean albumCompilation, Float albumReplayGain) {
        this(id, title, titlesort, album, secs, tracknum, year, contentType, bitrate, vbrScale, filesize, cover,
                timestamp, addedTime, updatedTime, samplerate, channels, samplesize, url, lyrics, remote, coverid,
                replayGain, disc, primaryArtist, genreName, genreId, contributorName, contributorId, albumTitle,
                albumTitlesort, albumDiscc, albumArtwork, albumCompilation, albumReplayGain, null, null);
    }
}
