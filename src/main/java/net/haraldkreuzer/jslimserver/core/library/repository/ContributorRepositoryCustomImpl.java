package net.haraldkreuzer.jslimserver.core.library.repository;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;

/**
 * Perl: the SQL built by Queries.pm artistsQuery.
 */
class ContributorRepositoryCustomImpl implements ContributorRepositoryCustom {

    /** Unlike Perl: H2 needs all selected columns in the GROUP BY list (Perl: GROUP BY contributors.id) */
    private static final String COLUMNS = "contributors.id, contributors.name, contributors.namesort";
    private static final String GROUP_BY = "GROUP BY " + COLUMNS + " ";

    private final JdbcTemplate jdbc;

    ContributorRepositoryCustomImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int countArtistsMatching(ArtistsFilter filter) {
        LibrarySql q = build(filter);
        Integer count = jdbc.queryForObject(q.count(COLUMNS, GROUP_BY), Integer.class, q.params());
        return count != null ? count : 0;
    }

    @Override
    public List<String> artistsIndex(ArtistsFilter filter) {
        LibrarySql q = build(filter);
        // TODO Perl: Slim::Utils::OSDetect sqlHelperClass()->collate() — locale-aware ordering in SQLite
        // Unlike Perl: H2 needs the ORDER BY column in the GROUP BY list
        return jdbc.queryForList(q.select("SUBSTR(contributors.namesort,1,1)",
                " GROUP BY contributors.id, contributors.namesort ORDER BY contributors.namesort"), String.class, q.params());
    }

    @Override
    public List<NamedRow> findArtists(ArtistsFilter filter, Long offset, Long limit) {
        LibrarySql q = build(filter);
        // Unlike Perl: contributors.id as last key — SQLite returns equal names in the order of the ids
        String sql = q.select(COLUMNS, GROUP_BY + "ORDER BY contributors.namesort, contributors.id " + LibrarySql.limit(offset, limit));
        return jdbc.query(sql, (rs, i) -> new NamedRow(rs.getLong(1), rs.getString(2), rs.getString(3)), q.params());
    }

    @Override
    public int countCompilations(ArtistsFilter f) {
        // Java column albums.compilation is BOOLEAN (Perl: albums.compilation = 1)
        LibrarySql q = new LibrarySql("FROM albums ");
        q.where("albums.compilation = TRUE");

        if (f.trackId() == null && f.artistId() == null) {
            if (f.genreIds() != null) {
                // Adjust VA check to check for VA artists in this genre
                // Unlike Perl: Perl compares with the whole genre_id param (one genre)
                q.join("JOIN tracks ON tracks.album = albums.id ");
                q.join("JOIN genre_track ON genre_track.track = tracks.id ");
                q.where("genre_track.genre IN (" + String.join(", ", Collections.nCopies(f.genreIds().size(), "?")) + ")",
                        f.genreIds().toArray());
            }
            if (f.albumId() != null) {
                q.where("albums.id = ?", f.albumId());
            }
            if (f.year() != null) {
                q.where("albums.release_year = ?", f.year());
            }
        }

        Integer count = jdbc.queryForObject(q.select("COUNT(*)", ""), Integer.class, q.params());
        return count != null ? count : 0;
    }

    private LibrarySql build(ArtistsFilter f) {
        LibrarySql q = new LibrarySql("FROM contributors ");

        // Manage joins
        if (f.trackId() != null) {
            q.join("JOIN contributor_track ON contributor_track.contributor = contributors.id ");
            q.where("contributor_track.track = ?", f.trackId());
            return q;
        }

        if (f.artistId() != null) {
            q.where("contributors.id = ?", f.artistId());
            return q;
        }

        boolean search = f.search() != null;
        String roleList = String.join(",", f.roles().stream().map(String::valueOf).toList());

        if (f.genreIds() != null) {
            q.join("JOIN contributor_track ON contributor_track.contributor = contributors.id ");
            q.join("JOIN tracks ON tracks.id = contributor_track.track ");
            q.join("JOIN genre_track ON genre_track.track = tracks.id ");
            q.where("genre_track.genre IN (" + String.join(", ", Collections.nCopies(f.genreIds().size(), "?")) + ")",
                    f.genreIds().toArray());
        }

        if (!f.searchDefined()) {
            if (!q.joins("contributor_track")) {
                q.join("JOIN contributor_album ON contributor_album.contributor = contributors.id ");
            }
        }

        if (q.joins("contributor_track")) {
            q.where("(contributor_track.role IN (" + roleList + ") " + (search ? "OR contributors.id = ? " : "") + ") ");
        } else {
            if (!q.joins("contributor_album")) {
                q.join((search ? "LEFT " : "") + "JOIN contributor_album ON contributor_album.contributor = contributors.id ");
            }
            q.where("(contributor_album.role IN (" + roleList + ") " + (search ? "OR contributors.id = ? " : "") + ") ");
        }

        if (search) q.param(f.variousArtistsId());

        if (f.vaPref() || f.aaMerge()) {
            // Don't include artists that only appear on compilations
            if (q.joins("tracks")) {
                // If doing an artists-in-genre query, we are much better off joining through albums
                q.join("JOIN albums ON albums.id = tracks.album ");
            } else {
                if (!q.joins("contributor_album")) {
                    q.join("JOIN contributor_album ON contributor_album.contributor = contributors.id ");
                }
                q.join("JOIN albums ON contributor_album.album = albums.id ");
            }

            q.where("(albums.compilation IS NULL OR albums.compilation = FALSE"
                    + (f.vaPref() ? "" : " OR contributors.id = " + f.variousArtistsId()) + ")");
        }

        if (f.albumId() != null || f.year() != null) {
            if (!q.joins("contributor_album")) {
                q.join("JOIN contributor_album ON contributor_album.contributor = contributors.id ");
            }

            if (!q.joins("albums")) {
                q.join("JOIN albums ON contributor_album.album = albums.id ");
            }

            if (f.albumId() != null) {
                q.where("albums.id = ?", f.albumId());
            }

            if (f.year() != null) {
                // Java column: albums.release_year (Perl: albums.year)
                q.where("albums.release_year = ?", f.year());
            }
        }

        // Perl: if ( $search && !Slim::Schema->canFulltextSearch )
        if (search) {
            q.search("contributors.namesearch", f.search());
        }

        return q;
    }
}
