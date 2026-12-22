package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;

import java.util.List;

/** Dynamic track queries (Perl: the SQL part of Queries.pm _getTagDataForTracks). */
public interface TrackRepositoryCustom {

    /**
     * Filter of _getTagDataForTracks, with the joins the tags need.
     *
     * @param search          LIKE patterns from SearchPatterns, null = no search
     * @param genreIds        tracks of one of these genres, null = any
     * @param variousArtists  contributorId is the VA contributor: only compilations
     * @param trackIds        only these tracks (null = all)
     * @param joinGenres      tags g/p
     * @param joinContributors tags a/s, contributor_track.role must be one of roles
     * @param joinAlbums      tags l/q/J/C/X
     * @param sort            null = no ORDER BY (count only)
     * @param nameSearch      LIKE patterns on the name of the joined artist (any of them), null = none
     * @param albumSearch     LIKE patterns on the title of the album (any of them), null = none
     */
    record TagDataFilter(List<String> search, Long albumId, Long trackId, Integer year, List<Long> genreIds,
                         Long contributorId, boolean variousArtists, List<Long> trackIds,
                         boolean joinGenres, boolean joinContributors, List<Integer> roles, boolean joinAlbums,
                         TrackSort sort, List<String> nameSearch, List<String> albumSearch) {
    }

    /** One contributor_track row for tags A/S */
    record TrackContributor(long id, String name, String namesort, long track, int role) {
    }

    /** One genre_track row for tags G/P */
    record TrackGenre(long id, String name, long track) {
    }

    /** One comment for tag k */
    record TrackComment(long track, String value) {

        /**
         * Perl: Slim::Schema::Track comment — the comments of a track as one text, a slash between them, without the
         * language code "eng" of ID3; null if there is none
         */
        public static String joined(List<TrackComment> comments) {
            String comment = null;
            for (TrackComment tc : comments) {
                String c = tc.value();
                if (c == null || c.isEmpty()) continue;
                // put a slash between multiple comments.
                if (comment == null) comment = "";
                else if (!comment.isEmpty()) comment += " / ";
                comment += c.replaceFirst("(?s)^eng(.*)", "$1");
            }
            return comment;
        }
    }

    int countTagData(TagDataFilter filter);

    /** Perl: the track query of Queries.pm _getTagDataForTracks */
    List<TrackTagRow> findTagData(TagDataFilter filter, Long offset, Long limit);

    /** Perl: tag A/S query — ORDER BY contributor_track.role DESC */
    List<TrackContributor> trackContributors(List<Long> trackIds);

    /** Perl: tag G/P query — ORDER BY genres.namesort */
    List<TrackGenre> trackGenres(List<Long> trackIds);

    /** Perl: tag k query — ORDER BY id */
    List<TrackComment> trackComments(List<Long> trackIds);
    /** Perl: the order_by of _playlistXtracksCommand_parseSearchTerms */
    enum SearchSort {
        /** $albumSort: album.titlesort, me.disc, me.tracknum, me.titlesort */
        ALBUM,
        /** $albumYearSort: album.year, then $albumSort */
        ALBUM_YEAR,
        /** $trackSort: me.disc, me.tracknum, me.titlesort */
        TRACK
    }

    /**
     * The conditions of Commands.pm _playlistXtracksCommand_parseSearchTerms (a Track search with the
     * joins genreTracks/contributorTracks/album). null = no condition.
     *
     * @param trackId       me.id (Perl: track.id — the track, if the other conditions take it)
     * @param albumId       me.album
     * @param contributorId contributor.id (any role, join contributorTracks)
     * @param genreIds      genre.id IN (…) (join genreTracks)
     * @param albumYear     album.year
     * @param compilation   album.compilation: 1 or 0
     * @param titleSearch   me.titlesearch LIKE patterns (SearchPatterns)
     * @param nameSearch    contributor.namesearch LIKE patterns
     * @param albumSearch   album.titlesearch LIKE patterns
     * @param genreName     genre.name LIKE, case-insensitive (join genreTracks)
     * @param contributorName contributor.name LIKE, case-insensitive (any role, join contributorTracks)
     * @param albumTitle    album.title LIKE, case-insensitive
     * @param trackTitle    me.title LIKE, case-insensitive
     * @param joinAlbum     join album (needed for the album sorts and album.* conditions)
     */
    record TrackSearch(Long trackId, Long albumId, Long contributorId, List<Integer> roleIds, List<Long> genreIds,
                       Integer albumYear, Integer compilation, List<String> titleSearch, List<String> nameSearch,
                       List<String> albumSearch, String genreName, String contributorName, String albumTitle,
                       String trackTitle, boolean joinAlbum, SearchSort sort, Long offset, Long limit) {

        public TrackSearch(Long trackId, Long albumId, Long contributorId, List<Long> genreIds, Integer albumYear,
                           Integer compilation, List<String> titleSearch, List<String> nameSearch,
                           List<String> albumSearch, String genreName, String contributorName, String albumTitle,
                           String trackTitle, boolean joinAlbum, SearchSort sort, Long offset, Long limit) {
            this(trackId, albumId, contributorId, null, genreIds, albumYear, compilation, titleSearch, nameSearch,
                    albumSearch, genreName, contributorName, albumTitle, trackTitle, joinAlbum, sort, offset, limit);
        }
    }

    /** Perl: Slim::Schema->rs('Track')->search(\%find, \%attrs)->distinct->all — the ids in order */
    List<Long> searchTrackIds(TrackSearch search);

    /** A track with its primary artist, for the balanced shuffle (Perl: the tags 'II' of _getTagDataForTracks) */
    record TrackArtist(long trackId, Long artistId) {
    }

    /**
     * Perl: RandomPlay Mixer::getIdList for the track and year mixes — the tracks of the library that are no playlist
     * or directory (content_type not cpl, src, ssp, dir), by id.
     *
     * @param genreIds the tracks with one of these genres, null: all
     * @param year     the tracks of this year (tracks.year), null: all
     */
    List<TrackArtist> mixTracks(List<Long> genreIds, Integer year);

    /**
     * Perl: RandomPlay Mixer::getRandomYear — the years of these tracks (group by me.year), without the tracks that
     * have none, ascending
     */
    List<Integer> mixYears(List<Long> genreIds);

    /**
     * Perl: Slim::Schema::ResultSet::Playlist getPlaylists($type, $search) — the ids of the playlists with
     * one of the content types, ordered by titlesort.
     *
     * @param contentTypes tracks.content_type IN (…)
     * @param search       tracks.titlesearch LIKE patterns (SearchPatterns), null = no search
     */
    List<Long> getPlaylists(List<String> contentTypes, List<String> search);
}
