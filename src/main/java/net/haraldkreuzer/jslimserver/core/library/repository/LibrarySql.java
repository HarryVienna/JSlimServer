package net.haraldkreuzer.jslimserver.core.library.repository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A library query built step by step like the Perl library queries (Slim::Control::Queries):
 * the FROM part with its joins, the WHERE conditions and their bind parameters.
 */
final class LibrarySql {

    private String from;
    private final List<String> where = new ArrayList<>();
    private final List<Object> params = new ArrayList<>();

    LibrarySql(String from) {
        this.from = from;
    }

    /** True if the FROM part already joins this table (Perl: $sql =~ /JOIN contributor_track/) */
    boolean joins(String table) {
        return from.contains("JOIN " + table);
    }

    void join(String clause) {
        from += clause;
    }

    void where(String condition, Object... values) {
        where.add(condition);
        Collections.addAll(params, values);
    }

    void param(Object value) {
        params.add(value);
    }

    /**
     * Perl: the search part of the library queries — searchStringSplit gives either "%FOO%"
     * (searchSubString pref) or the pair "FOO%" / "% FOO%" (word start), combined with OR.
     */
    void search(String column, List<String> patterns) {
        if (patterns.size() > 1) {
            where("(" + String.join(" OR ", Collections.nCopies(patterns.size(), column + " LIKE ?")) + ")", patterns.toArray());
        } else {
            where(column + " LIKE ?", patterns.toArray());
        }
    }

    /** SELECT columns FROM … WHERE … followed by tail (GROUP BY, ORDER BY, LIMIT) */
    String select(String columns, String tail) {
        String sql = "SELECT " + columns + " " + from;
        if (!where.isEmpty()) sql += "WHERE " + String.join(" AND ", where) + " ";
        return sql + tail;
    }

    /** Perl: SELECT COUNT(1) FROM ( $sql ) AS t1 */
    String count(String columns, String tail) {
        return "SELECT COUNT(1) FROM ( " + select(columns, tail) + " ) AS t1";
    }

    Object[] params() {
        return params.toArray();
    }

    /** Perl: LIMIT ?,? — only if index and quantity are given */
    static String limit(Long offset, Long limit) {
        return offset != null && limit != null ? "LIMIT " + limit + " OFFSET " + offset + " " : "";
    }
}
