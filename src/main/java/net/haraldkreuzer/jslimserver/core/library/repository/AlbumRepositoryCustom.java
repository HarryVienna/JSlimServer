package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Dynamic album list queries (Perl: the SQL part of Queries.pm albumsQuery). */
public interface AlbumRepositoryCustom {

    /**
     * Filter of the albums query, with the decisions Queries.albumsQuery takes from params and prefs.
     *
     * @param search            LIKE patterns from SearchPatterns, null = no search
     * @param contributorId     the artist to join via contributor_album (null, also for the VA id)
     * @param joinContributorAlbum Perl: contributor_album is joined (artist_id or role_id given)
     * @param roles             role ids the contributor_album row must have (empty = any)
     * @param latestAlbumIds    sort NEW, CHANGED: only these album ids (Perl: id list from the new-albums cache), null = all
     * @param genreIds          the album has a track of one of these genres, null = any
     * @param compilation       null = any, true = compilations (Perl: $compilation == 1), false = no compilations
     * @param joinArtist        tag 'a': contributors must be joined for the artist name
     */
    record AlbumsFilter(Long trackId, Long albumId, List<String> search, Long contributorId,
                        boolean joinContributorAlbum, List<Integer> roles, AlbumSort sort, List<Long> latestAlbumIds,
                        Integer year, List<Long> genreIds, Boolean compilation, boolean joinArtist) {
    }

    /**
     * One album row. Columns of joined tables (contributor name/namesort) come from the first joined
     * row of the album, like SQLite's bare columns with GROUP BY albums.id.
     */
    record AlbumRow(long id, String title, String titlesort, Integer disc, Integer discc, Integer year,
                    String artwork, Boolean compilation, Float replayGain, Long contributor,
                    String contributorName, String contributorNamesort) {
    }

    /** One of the artists of an album (tags aa/SS) */
    record AlbumContributor(long id, String name) {
    }

    /** @param limit Perl: $countsql .= ' LIMIT ' . $limit (null = none) */
    int countAlbums(AlbumsFilter filter, Long limit);

    /** Page key per album (first letter or year), in the order of the sort (input of _createIndexList) */
    List<String> albumsIndex(AlbumsFilter filter);

    List<AlbumRow> findAlbums(AlbumsFilter filter, Long offset, Long limit);

    /**
     * Perl: SELECT tracks.album FROM tracks WHERE tracks.album > 0 GROUP BY tracks.album
     * ORDER BY tracks.timestamp DESC — up to {@code limit} album ids, the latest first.
     *
     * @param sort by which time: NEW — the first of its tracks was added; CHANGED — the last of its files was modified
     */
    List<Long> latestAlbumIds(AlbumSort sort, int limit);

    /**
     * Perl: $contributorSql — the contributors of each album with one of the roles, batched in one query per chunk.
     *
     * @param byContributor Perl: role_id given — one entry per contributor ordered by role,
     *                      otherwise only the contributors of the highest role
     */
    Map<Long, List<AlbumContributor>> albumContributors(Collection<Long> albumIds, List<Integer> roles,
                                                        boolean byContributor);
}
