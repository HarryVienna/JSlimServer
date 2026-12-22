package net.haraldkreuzer.jslimserver.core.library.repository;


import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Perl: the SQL built by Queries.pm albumsQuery.
 *
 * Perl groups with "GROUP BY albums.id" and reads columns of joined tables (contributors.name,
 * tracks.timestamp) that are not grouped. SQLite then takes them from the first row of the group in
 * index order (lowest rowid of contributor_album / tracks). H2 does not allow bare columns, so the
 * query numbers the joined rows per album (ROW_NUMBER over the ids of the joined tables) and keeps
 * the first one.
 *
 * TODO Perl: Slim::Utils::OSDetect sqlHelperClass()->collate() — locale-aware ordering in SQLite
 */
class AlbumRepositoryCustomImpl implements AlbumRepositoryCustom {

    private final JdbcTemplate jdbc;

    AlbumRepositoryCustomImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The FROM/WHERE part and the id columns of the joined tables (in join order) */
    private record Built(LibrarySql q, List<String> rowOrder, AlbumSort sort) {
    }

    @Override
    public int countAlbums(AlbumsFilter filter, Long limit) {
        Built b = build(filter);
        String sql = "SELECT COUNT(1) FROM ( SELECT a_id FROM ( " + inner(b) + " ) t WHERE rn = 1 "
                + (limit != null ? "LIMIT " + limit : "") + " ) AS t1";
        Integer count = jdbc.queryForObject(sql, Integer.class, b.q().params());
        return count != null ? count : 0;
    }

    @Override
    public List<String> albumsIndex(AlbumsFilter filter) {
        Built b = build(filter);
        String sql = "SELECT " + pageKey(filter.sort()) + " FROM ( " + inner(b) + " ) t WHERE rn = 1 ORDER BY " + orderBy(filter.sort());
        return jdbc.queryForList(sql, String.class, b.q().params());
    }

    @Override
    public List<AlbumRow> findAlbums(AlbumsFilter filter, Long offset, Long limit) {
        Built b = build(filter);
        String sql = "SELECT * FROM ( " + inner(b) + " ) t WHERE rn = 1 ORDER BY " + orderBy(filter.sort()) + " "
                + LibrarySql.limit(offset, limit);
        return jdbc.query(sql, (rs, i) -> new AlbumRow(
                rs.getLong("a_id"),
                rs.getString("a_title"),
                rs.getString("a_titlesort"),
                (Integer) rs.getObject("a_disc"),
                (Integer) rs.getObject("a_discc"),
                (Integer) rs.getObject("a_year"),
                rs.getString("a_artwork"),
                (Boolean) rs.getObject("a_compilation"),
                (Float) rs.getObject("a_replay_gain"),
                (Long) rs.getObject("a_contributor"),
                rs.getString("c_name"),
                rs.getString("c_namesort")), b.q().params());
    }

    private static final int BATCH_SIZE = 500;

    @Override
    public List<Long> latestAlbumIds(AlbumSort sort, int limit) {
        if (limit <= 0) return List.of();
        return jdbc.queryForList("SELECT album FROM tracks WHERE album > 0 "
                + "GROUP BY album ORDER BY " + albumTime(sort) + " DESC, album LIMIT ?",
                Long.class, limit);
    }

    /** The time of an album among its tracks: as old as the first one added, changed when the last file was */
    private static String albumTime(AlbumSort sort) {
        return switch (sort) {
            case NEW -> "MIN(tracks.added_time)";
            case CHANGED -> "MAX(tracks.file_timestamp)";
            default -> throw new IllegalArgumentException("Not by time: " + sort);
        };
    }

    @Override
    public Map<Long, List<AlbumContributor>> albumContributors(Collection<Long> albumIds, List<Integer> roles,
                                                               boolean byContributor) {
        if (albumIds == null || albumIds.isEmpty() || roles == null || roles.isEmpty()) return Map.of();
        String roleList = String.join(",", roles.stream().map(String::valueOf).toList());
        List<Long> ids = albumIds instanceof List<Long> list ? list : new ArrayList<>(albumIds);
        Map<Long, List<AlbumContributor>> result = new HashMap<>();

        for (int start = 0; start < ids.size(); start += BATCH_SIZE) {
            List<Long> chunk = ids.subList(start, Math.min(start + BATCH_SIZE, ids.size()));
            String placeholders = String.join(", ", Collections.nCopies(chunk.size(), "?"));
            String sql = byContributor
                    // Perl: one row per contributor (GROUP BY contributors.id, role of its first row),
                    // ORDER BY contributor_album.role DESC
                    ? "SELECT album_id, cid, name FROM ( "
                            + "SELECT contributor_album.album AS album_id, contributors.name AS name, "
                            + "contributors.id AS cid, contributor_album.role AS role, "
                            + "ROW_NUMBER() OVER (PARTITION BY contributor_album.album, contributors.id "
                            + "ORDER BY contributor_album.id) AS rn "
                            + "FROM contributor_album JOIN contributors ON contributors.id = contributor_album.contributor "
                            + "WHERE contributor_album.album IN (" + placeholders + ") "
                            + "AND contributor_album.role IN (" + roleList + ") ) c "
                            + "WHERE rn = 1 ORDER BY album_id, role DESC, cid"
                    // Perl: GROUP BY contributor_album.role ORDER BY contributor_album.role DESC LIMIT 1 — the
                    // contributors of the highest of the roles per album
                    : "SELECT album_id, cid, name FROM ( "
                            + "SELECT contributor_album.album AS album_id, contributors.id AS cid, "
                            + "contributors.name AS name, contributor_album.role AS role, "
                            + "contributor_album.id AS ca_id, "
                            + "MAX(contributor_album.role) OVER (PARTITION BY contributor_album.album) AS max_role "
                            + "FROM contributor_album JOIN contributors ON contributors.id = contributor_album.contributor "
                            + "WHERE contributor_album.album IN (" + placeholders + ") "
                            + "AND contributor_album.role IN (" + roleList + ") ) c "
                            + "WHERE role = max_role ORDER BY album_id, ca_id";
            jdbc.query(sql, rs -> {
                long albumId = rs.getLong(1);
                result.computeIfAbsent(albumId, _ -> new ArrayList<>())
                        .add(new AlbumContributor(rs.getLong(2), rs.getString(3)));
            }, chunk.toArray());
        }
        return result;
    }

    /** All album columns plus the first joined contributor/track, numbered per album */
    private static String inner(Built b) {
        LibrarySql q = b.q();
        String rowOrder = b.rowOrder().isEmpty() ? "albums.id" : String.join(", ", b.rowOrder());
        return q.select("albums.id AS a_id, albums.title AS a_title, albums.titlesort AS a_titlesort, "
                + "albums.disc AS a_disc, albums.discc AS a_discc, albums.release_year AS a_year, "
                + "albums.artwork AS a_artwork, albums.compilation AS a_compilation, albums.replay_gain AS a_replay_gain, "
                + "albums.contributor AS a_contributor, "
                + (q.joins("contributors") ? "contributors.name" : "CAST(NULL AS VARCHAR)") + " AS c_name, "
                + (q.joins("contributors") ? "contributors.namesort" : "CAST(NULL AS VARCHAR)") + " AS c_namesort, "
                + (b.sort().byTime() && q.joins("tracks") ? albumTime(b.sort()) + " OVER (PARTITION BY albums.id)"
                        : "CAST(NULL AS BIGINT)") + " AS t_time, "
                + "ROW_NUMBER() OVER (PARTITION BY albums.id ORDER BY " + rowOrder + ") AS rn", "");
    }

    /**
     * Perl: $order_by per sort. Unlike Perl: albums.id as last key — SQLite returns equal keys in group
     * (album id) order. Java column albums.release_year (Perl: albums.year).
     */
    private static String orderBy(AlbumSort sort) {
        String order = switch (sort) {
            case NEW, CHANGED -> "t_time DESC";
            case ARTFLOW -> "c_namesort, a_year, a_titlesort";
            case ARTISTALBUM -> "c_namesort, a_titlesort";
            // Unlike Perl: Perl fails without joined contributors (no tag a); here the name sorts as NULL
            case YEARARTISTALBUM -> "a_year, c_namesort, a_titlesort";
            case YEARALBUM -> "a_year, a_titlesort";
            // Perl: Slim::Utils::OSDetect->getOS()->sqlHelperClass()->randomFunction()
            case RANDOM -> "RAND()";
            case ALBUM -> "a_titlesort, a_disc";
        };
        return order + ", a_id";
    }

    /** Perl: $page_key — only for album, artflow, artistalbum, yearalbum, yearartistalbum */
    private static String pageKey(AlbumSort sort) {
        return switch (sort) {
            case ARTFLOW, ARTISTALBUM -> "SUBSTR(c_namesort,1,1)";
            case YEARARTISTALBUM, YEARALBUM -> "CAST(a_year AS VARCHAR)";
            default -> "SUBSTR(a_titlesort,1,1)";
        };
    }

    private static Built build(AlbumsFilter f) {
        LibrarySql q = new LibrarySql("FROM albums ");
        List<String> rowOrder = new ArrayList<>();

        // Normalize and add any search parameters
        if (f.trackId() != null) {
            q.join("JOIN tracks ON tracks.album = albums.id ");
            rowOrder.add("tracks.id");
            q.where("tracks.id = ?", f.trackId());
        } else if (f.albumId() != null) {
            q.where("albums.id = ?", f.albumId());
        }
        // ignore everything if $track_id or $album_id was specified
        else {
            if (f.search() != null) {
                q.search("albums.titlesearch", f.search());
            }

            if (f.contributorId() != null) {
                q.join("JOIN contributor_album ON contributor_album.album = albums.id ");
                rowOrder.add("contributor_album.id");
                q.where("contributor_album.contributor = ?", f.contributorId());
            } else if (f.joinContributorAlbum()) {
                q.join("JOIN contributor_album ON contributor_album.album = albums.id ");
                rowOrder.add("contributor_album.id");
            }

            if (!f.roles().isEmpty()) {
                q.where("contributor_album.role IN (" + String.join(", ", Collections.nCopies(f.roles().size(), "?")) + ")",
                        f.roles().toArray());
                q.join("JOIN contributors ON contributors.id = contributor_album.contributor ");
            } else if (f.sort() == AlbumSort.ARTFLOW || f.sort() == AlbumSort.ARTISTALBUM) {
                q.join("JOIN contributors ON contributors.id = albums.contributor ");
            }

            if (f.sort().byTime()) {
                q.join("JOIN tracks ON tracks.album = albums.id ");
                rowOrder.add("tracks.id");

                if (f.latestAlbumIds() != null) {
                    // Unlike Perl: SQLite accepts "IN ()", H2 does not
                    q.where(f.latestAlbumIds().isEmpty() ? "1 = 0"
                            : "albums.id IN (" + String.join(",", f.latestAlbumIds().stream().map(String::valueOf).toList()) + ")");
                }
            }

            if (f.year() != null) {
                q.where("albums.release_year = ?", f.year());
            }

            if (f.genreIds() != null) {
                if (!q.joins("tracks")) {
                    q.join("JOIN tracks ON tracks.album = albums.id ");
                    rowOrder.add("tracks.id");
                }
                q.join("JOIN genre_track ON genre_track.track = tracks.id ");
                q.where("genre_track.genre IN (" + String.join(", ", Collections.nCopies(f.genreIds().size(), "?")) + ")",
                        f.genreIds().toArray());
            }

            if (f.compilation() != null) {
                // Java column albums.compilation is BOOLEAN (Perl: 1 / 0)
                q.where(f.compilation() ? "albums.compilation = TRUE" : "(albums.compilation IS NULL OR albums.compilation = FALSE)");
            }
        }

        if (f.joinArtist()) {
            // If requesting artist data, join contributor
            if (!q.joins("contributors")) {
                if (q.joins("contributor_album")) {
                    // Bug 17364, if looking for an artist_id value, we need to join contributors via contributor_album
                    // or No Album will not be found properly
                    q.join("JOIN contributors ON contributors.id = contributor_album.contributor ");
                } else {
                    q.join("JOIN contributors ON contributors.id = albums.contributor ");
                }
            }
        }

        return new Built(q, rowOrder, f.sort());
    }
}
