package net.haraldkreuzer.jslimserver.core.library.repository;

import java.util.List;

/** Dynamic genre list queries (Perl: the SQL part of Queries.pm genresQuery). */
public interface GenreRepositoryCustom {

    /**
     * Filter of the genres query. search = LIKE patterns from SearchPatterns (null = no search),
     * genreIds = only these genres (null = any), variousArtistsId = id of the VA contributor (artistId equal to it
     * means compilations).
     */
    record GenresFilter(List<String> search, Integer year, Long artistId, Long albumId, Long trackId,
                        List<Long> genreIds, Long variousArtistsId) {
    }

    int countGenres(GenresFilter filter);

    /** First character of namesort per matching genre, ordered by namesort (input of _createIndexList) */
    List<String> genresIndex(GenresFilter filter);

    List<NamedRow> findGenres(GenresFilter filter, Long offset, Long limit);
}
