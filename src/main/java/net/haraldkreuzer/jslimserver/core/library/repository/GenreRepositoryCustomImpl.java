package net.haraldkreuzer.jslimserver.core.library.repository;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;

/** Perl: the SQL built by Queries.pm genresQuery. */
class GenreRepositoryCustomImpl implements GenreRepositoryCustom {

    private final JdbcTemplate jdbc;

    GenreRepositoryCustomImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int countGenres(GenresFilter filter) {
        LibrarySql q = build(filter);
        Integer count = jdbc.queryForObject(q.count("DISTINCT(genres.id), genres.name, genres.namesort", ""), Integer.class, q.params());
        return count != null ? count : 0;
    }

    @Override
    public List<String> genresIndex(GenresFilter filter) {
        LibrarySql q = build(filter);
        // TODO Perl: Slim::Utils::OSDetect sqlHelperClass()->collate() — locale-aware ordering in SQLite
        return jdbc.queryForList(q.select("SUBSTR(genres.namesort,1,1)", " ORDER BY genres.namesort"), String.class, q.params());
    }

    @Override
    public List<NamedRow> findGenres(GenresFilter filter, Long offset, Long limit) {
        LibrarySql q = build(filter);
        String sql = q.select("DISTINCT(genres.id), genres.name, genres.namesort",
                "ORDER BY genres.namesort, genres.id " + LibrarySql.limit(offset, limit));
        return jdbc.query(sql, (rs, i) -> new NamedRow(rs.getLong(1), rs.getString(2), rs.getString(3)), q.params());
    }

    private LibrarySql build(GenresFilter f) {
        LibrarySql q = new LibrarySql("FROM genres ");

        // Normalize and add any search parameters
        if (f.search() != null) {
            q.search("genres.namesearch", f.search());
        }

        // Manage joins
        if (f.trackId() != null) {
            q.join("JOIN genre_track ON genres.id = genre_track.genre ");
            q.where("genre_track.track = ?", f.trackId());
        } else if (f.genreIds() != null) {
            q.where("genres.id IN (" + String.join(", ", Collections.nCopies(f.genreIds().size(), "?")) + ")",
                    f.genreIds().toArray());
        } else {
            // ignore those if we have a track.
            if (f.artistId() != null) {
                // handle the case where we're asked for the VA id => return compilations
                if (f.artistId().equals(f.variousArtistsId())) {
                    q.join("JOIN genre_track ON genres.id = genre_track.genre ");
                    q.join("JOIN tracks ON genre_track.track = tracks.id ");
                    q.join("JOIN albums ON tracks.album = albums.id ");
                    q.where("albums.compilation = ?", true);
                } else {
                    q.join("JOIN genre_track ON genres.id = genre_track.genre ");
                    q.join("JOIN contributor_track ON genre_track.track = contributor_track.track ");
                    q.where("contributor_track.contributor = ?", f.artistId());
                }
            }

            if (f.albumId() != null || f.year() != null) {
                if (!q.joins("genre_track")) {
                    q.join("JOIN genre_track ON genres.id = genre_track.genre ");
                }
                if (!q.joins("tracks")) {
                    q.join("JOIN tracks ON genre_track.track = tracks.id ");
                }
                if (f.albumId() != null) {
                    q.where("tracks.album = ?", f.albumId());
                }
                if (f.year() != null) {
                    // Java column: tracks.release_year (Perl: tracks.year)
                    q.where("tracks.release_year = ?", f.year());
                }
            }
        }
        return q;
    }
}
