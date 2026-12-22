package net.haraldkreuzer.jslimserver.core.library.repository;

import java.util.List;

/** Dynamic artist list queries (Perl: the SQL part of Queries.pm artistsQuery). */
public interface ContributorRepositoryCustom {

    /**
     * Filter of the artists query, with the decisions Queries.artistsQuery takes from params and prefs.
     *
     * @param roles            role ids to match in contributor_album / contributor_track
     * @param genreIds         the artist has a track of one of these genres, null = any
     * @param searchDefined    Perl: defined $search (decides the contributor_album join)
     * @param search           LIKE patterns from SearchPatterns, null if search is false
     * @param aaMerge          role ALBUMARTIST without unified list: drop artists that only appear on compilations
     * @param vaPref           variousArtistAutoIdentification with unified list
     * @param variousArtistsId id of the VA contributor (may be null)
     */
    record ArtistsFilter(Long trackId, Long artistId, List<Integer> roles, List<Long> genreIds,
                         boolean searchDefined, List<String> search, boolean aaMerge, boolean vaPref,
                         Long variousArtistsId, Long albumId, Integer year) {
    }

    int countArtistsMatching(ArtistsFilter filter);

    /** First character of namesort per matching artist, ordered by namesort (input of _createIndexList) */
    List<String> artistsIndex(ArtistsFilter filter);

    List<NamedRow> findArtists(ArtistsFilter filter, Long offset, Long limit);

    /** Perl: $sql_va — number of compilation albums matching the genre/album/year part of the filter */
    int countCompilations(ArtistsFilter filter);
}
