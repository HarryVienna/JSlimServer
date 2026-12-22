package net.haraldkreuzer.jslimserver.core.library.repository;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** Perl: the SQL built by Queries.pm yearsQuery. */
class YearRepositoryCustomImpl implements YearRepositoryCustom {

    private final JdbcTemplate jdbc;

    YearRepositoryCustomImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int countYears(YearsFilter filter) {
        LibrarySql q = build(filter);
        Integer count = jdbc.queryForObject(q.count("DISTINCT " + key(filter), ""), Integer.class, q.params());
        return count != null ? count : 0;
    }

    @Override
    public List<Long> findYears(YearsFilter filter, Long offset, Long limit) {
        LibrarySql q = build(filter);
        String sql = q.select("DISTINCT " + key(filter), "ORDER BY " + key(filter) + " DESC " + LibrarySql.limit(offset, limit));
        return jdbc.query(sql, (rs, i) -> rs.getLong(1), q.params());
    }

    /** Perl: ($hasAlbums || $libraryID) ? ('albums.year', 'albums') : ('id', 'years') */
    private static String key(YearsFilter f) {
        // Java column: albums.release_year (Perl: albums.year)
        return f.fromAlbums() ? "albums.release_year" : "id";
    }

    private LibrarySql build(YearsFilter f) {
        LibrarySql q = new LibrarySql("FROM " + (f.fromAlbums() ? "albums" : "years") + " ");
        q.where(key(f) + " != 0");
        if (f.year() != null) {
            q.where(key(f) + " = ?", f.year());
        }
        return q;
    }
}
