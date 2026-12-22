package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Perl: the SQL built by Queries.pm _getTagDataForTracks.
 *
 * Perl groups with "GROUP BY tracks.id" as soon as something is joined and reads genres.name /
 * contributors.name of the first joined row (SQLite bare columns, lowest rowid). H2 numbers the joined
 * rows per track (ROW_NUMBER over genre_track._ROWID_ / contributor_track.id) and keeps the first one.
 *
 * Not in the Java schema (columns stay undefined, Perl then omits the tag): tracks.bpm,
 * musicmagic_mixable, extid, tracks_persistent (rating, playcount).
 * TODO Perl: the raw "sql=" search and sort
 */
class TrackRepositoryCustomImpl implements TrackRepositoryCustom {

    /** Perl column name → Java SQL expression, for the tracks table */
    private static final Map<String, String> TRACK_COLUMNS = new LinkedHashMap<>();
    static {
        TRACK_COLUMNS.put("tracks.id", "tracks.id");
        TRACK_COLUMNS.put("tracks.title", "tracks.title");
        TRACK_COLUMNS.put("tracks.titlesort", "tracks.titlesort");
        TRACK_COLUMNS.put("tracks.album", "tracks.album");
        TRACK_COLUMNS.put("tracks.secs", "tracks.secs");
        TRACK_COLUMNS.put("tracks.tracknum", "tracks.tracknum");
        // Java column: tracks.release_year (Perl: tracks.year)
        TRACK_COLUMNS.put("tracks.year", "tracks.release_year");
        TRACK_COLUMNS.put("tracks.content_type", "tracks.content_type");
        TRACK_COLUMNS.put("tracks.bitrate", "tracks.bitrate");
        TRACK_COLUMNS.put("tracks.vbr_scale", "tracks.vbr_scale");
        TRACK_COLUMNS.put("tracks.filesize", "tracks.filesize");
        TRACK_COLUMNS.put("tracks.cover", "tracks.cover");
        // Java column: tracks.file_timestamp (Perl: tracks.timestamp)
        TRACK_COLUMNS.put("tracks.timestamp", "tracks.file_timestamp");
        TRACK_COLUMNS.put("tracks.added_time", "tracks.added_time");
        TRACK_COLUMNS.put("tracks.updated_time", "tracks.updated_time");
        TRACK_COLUMNS.put("tracks.samplerate", "tracks.samplerate");
        TRACK_COLUMNS.put("tracks.channels", "tracks.channels");
        TRACK_COLUMNS.put("tracks.samplesize", "tracks.samplesize");
        TRACK_COLUMNS.put("tracks.url", "tracks.url");
        TRACK_COLUMNS.put("tracks.lyrics", "tracks.lyrics");
        TRACK_COLUMNS.put("tracks.remote", "tracks.remote");
        TRACK_COLUMNS.put("tracks.coverid", "tracks.coverid");
        TRACK_COLUMNS.put("tracks.replay_gain", "tracks.replay_gain");
        TRACK_COLUMNS.put("tracks.disc", "tracks.disc");
        TRACK_COLUMNS.put("tracks.primary_artist", "tracks.primary_artist");
        TRACK_COLUMNS.put("tracks.tagversion", "tracks.tagversion");
        TRACK_COLUMNS.put("tracks.dlna_profile", "tracks.dlna_profile");
    }

    private final JdbcTemplate jdbc;

    TrackRepositoryCustomImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The FROM/WHERE part and the row-id columns of the joined tables (in join order) */
    private record Built(LibrarySql q, List<String> rowOrder, Map<String, String> columns) {
    }

    @Override
    public int countTagData(TagDataFilter filter) {
        Built b = build(filter);
        Integer count = jdbc.queryForObject("SELECT COUNT(1) FROM ( SELECT c0 FROM ( " + inner(b) + " ) t WHERE rn = 1 ) AS t1",
                Integer.class, b.q().params());
        return count != null ? count : 0;
    }

    @Override
    public List<TrackTagRow> findTagData(TagDataFilter filter, Long offset, Long limit) {
        Built b = build(filter);
        List<String> keys = new ArrayList<>(b.columns().keySet());
        String sql = "SELECT * FROM ( " + inner(b) + " ) t WHERE rn = 1 " + orderBy(filter.sort(), keys)
                + LibrarySql.limit(offset, limit);
        return jdbc.query(sql, (rs, i) -> row(rs, keys), b.q().params());
    }

    @Override
    public List<TrackContributor> trackContributors(List<Long> trackIds) {
        if (trackIds.isEmpty()) return List.of();
        // Perl: equal roles keep the scan order (track, rowid)
        return jdbc.query("SELECT contributors.id, contributors.name, contributors.namesort, contributor_track.track, "
                        + "contributor_track.role "
                        + "FROM contributor_track JOIN contributors ON contributors.id = contributor_track.contributor "
                        + "WHERE contributor_track.track IN (" + idList(trackIds) + ") "
                        + "ORDER BY contributor_track.role DESC, contributor_track.track, contributor_track.id",
                (rs, i) -> new TrackContributor(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        rs.getInt(5)));
    }

    @Override
    public List<TrackGenre> trackGenres(List<Long> trackIds) {
        if (trackIds.isEmpty()) return List.of();
        // TODO Perl: collate
        return jdbc.query("SELECT genres.id, genres.name, genre_track.track "
                        + "FROM genre_track JOIN genres ON genres.id = genre_track.genre "
                        + "WHERE genre_track.track IN (" + idList(trackIds) + ") "
                        + "ORDER BY genres.namesort, genre_track.track, genre_track._ROWID_",
                (rs, i) -> new TrackGenre(rs.getLong(1), rs.getString(2), rs.getLong(3)));
    }

    @Override
    public List<TrackComment> trackComments(List<Long> trackIds) {
        if (trackIds.isEmpty()) return List.of();
        return jdbc.query("SELECT track, \"VALUE\" FROM comments WHERE track IN (" + idList(trackIds) + ") ORDER BY id",
                (rs, i) -> new TrackComment(rs.getLong(1), rs.getString(2)));
    }

    private static String idList(List<Long> ids) {
        return String.join(",", ids.stream().map(String::valueOf).toList());
    }

    private static TrackTagRow row(ResultSet rs, List<String> keys) throws SQLException {
        Columns c = new Columns(rs, keys);
        return new TrackTagRow(c.get("tracks.id", Long.class), c.get("tracks.title", String.class),
                c.get("tracks.titlesort", String.class), c.get("tracks.album", Long.class),
                c.get("tracks.secs", Double.class), c.get("tracks.tracknum", Integer.class),
                c.get("tracks.year", Integer.class), c.get("tracks.content_type", String.class),
                c.get("tracks.bitrate", Float.class), c.get("tracks.vbr_scale", String.class),
                c.get("tracks.filesize", Long.class), c.get("tracks.cover", String.class),
                c.get("tracks.timestamp", Long.class), c.get("tracks.added_time", Long.class),
                c.get("tracks.updated_time", Long.class), c.get("tracks.samplerate", Integer.class),
                c.get("tracks.channels", Integer.class), c.get("tracks.samplesize", Integer.class),
                c.get("tracks.url", String.class), c.get("tracks.lyrics", String.class),
                c.get("tracks.remote", Boolean.class), c.get("tracks.coverid", String.class),
                c.get("tracks.replay_gain", Float.class), c.get("tracks.disc", Integer.class),
                c.get("tracks.primary_artist", Long.class),
                c.get("genres.name", String.class), c.get("genres.id", Long.class),
                c.get("contributors.name", String.class), c.get("contributors.id", Long.class),
                c.get("albums.title", String.class), c.get("albums.titlesort", String.class),
                c.get("albums.discc", Integer.class), c.get("albums.artwork", String.class),
                c.get("albums.compilation", Boolean.class), c.get("albums.replay_gain", Float.class),
                c.get("tracks.tagversion", String.class), c.get("tracks.dlna_profile", String.class));
    }

    /** The columns c0, c1 … of a row by their Perl names; null for a column that was not selected */
    private record Columns(ResultSet rs, List<String> keys) {

        <T> T get(String column, Class<T> type) throws SQLException {
            int i = keys.indexOf(column);
            return i < 0 ? null : rs.getObject("c" + i, type);
        }
    }

    private static String inner(Built b) {
        List<String> select = new ArrayList<>();
        int i = 0;
        for (String expr : b.columns().values()) {
            select.add(expr + " AS c" + i++);
        }
        String rowOrder = b.rowOrder().isEmpty() ? "tracks.id" : String.join(", ", b.rowOrder());
        select.add("ROW_NUMBER() OVER (PARTITION BY tracks.id ORDER BY " + rowOrder + ") AS rn");
        return b.q().select(String.join(", ", select), "");
    }

    /** Perl: ORDER BY $sort. Unlike Perl: tracks.id as last key — SQLite returns equal keys in scan order */
    private static String orderBy(TrackSort sort, List<String> keys) {
        if (sort == null) return "";
        String titlesort = alias(keys, "tracks.titlesort");
        String order = switch (sort) {
            case TITLE -> titlesort;
            case TRACKNUM -> alias(keys, "tracks.disc") + ", " + alias(keys, "tracks.tracknum") + ", " + titlesort;
            case ALBUMTRACK -> alias(keys, "albums.titlesort") + ", " + alias(keys, "tracks.disc") + ", "
                    + alias(keys, "tracks.tracknum") + ", " + titlesort;
        };
        return "ORDER BY " + order + ", " + alias(keys, "tracks.id") + " ";
    }

    private static String alias(List<String> keys, String column) {
        return "c" + keys.indexOf(column);
    }

    private static Built build(TagDataFilter f) {
        LibrarySql q = new LibrarySql("FROM tracks ");
        List<String> rowOrder = new ArrayList<>();
        Map<String, String> columns = new LinkedHashMap<>(TRACK_COLUMNS);

        // Perl: titlesQuery $where — Unlike Perl: also excludes 'cue' and 'cur' (hidden CUE sheet / base file rows)
        // so totals and tagless titles queries count only actual audio tracks
        q.where("tracks.content_type NOT IN ('cpl', 'src', 'ssp', 'dir', 'cue', 'cur')");

        // Normalize any search parameters
        if (f.search() != null) {
            q.search("tracks.titlesearch", f.search());
        }

        if (f.albumId() != null) {
            q.where("tracks.album = ?", f.albumId());
        }

        if (f.trackId() != null) {
            q.where("tracks.id = ?", f.trackId());
        }

        if (f.year() != null) {
            // Java column: tracks.release_year (Perl: tracks.year)
            q.where("tracks.release_year = ?", f.year());
        }

        if (f.genreIds() != null) {
            joinGenreTrack(q, rowOrder);
            q.where("genre_track.genre IN (" + String.join(", ", Collections.nCopies(f.genreIds().size(), "?")) + ")",
                    f.genreIds().toArray());
        }

        if (f.contributorId() != null) {
            // handle the case where we're asked for the VA id => return compilations
            if (f.variousArtists()) {
                joinAlbums(q);
                q.where("albums.compilation = TRUE");
            } else {
                joinContributorTracks(q, rowOrder);
                q.where("contributor_track.contributor = ?", f.contributorId());
            }
        }

        if (f.trackIds() != null) {
            // Filter out negative tracks (remote tracks)
            List<Long> ids = f.trackIds().stream().filter(id -> id > 0).toList();
            q.where(ids.isEmpty() ? "1 = 0" : "tracks.id IN (" + idList(ids) + ")");
        }

        if (f.joinGenres()) {
            joinGenreTrack(q, rowOrder);
            if (!q.joins("genres")) q.join("JOIN genres ON genres.id = genre_track.genre ");
            columns.put("genres.name", "genres.name");
            columns.put("genres.id", "genres.id");
        }

        if (f.joinContributors()) {
            joinContributorTracks(q, rowOrder);
            if (!q.joins("contributors")) q.join("JOIN contributors ON contributors.id = contributor_track.contributor ");
            columns.put("contributors.name", "contributors.name");
            columns.put("contributors.id", "contributors.id");

            for (Integer role : f.roles()) q.param(role);
            if (f.trackIds() != null) {
                q.where("(contributors.id = tracks.primary_artist OR tracks.primary_artist IS NULL)");
            }
            q.where("contributor_track.role IN (" + String.join(", ", Collections.nCopies(f.roles().size(), "?")) + ")");
        }

        if (f.joinAlbums()) {
            joinAlbums(q);
        }

        // Perl: search:sql=… of the "All Songs" of a search — on the joined artist or on the album
        if (f.nameSearch() != null) {
            if (!q.joins("contributors")) {
                joinContributorTracks(q, rowOrder);
                q.join("JOIN contributors ON contributors.id = contributor_track.contributor ");
            }
            q.search("contributors.namesearch", f.nameSearch());
        }
        if (f.albumSearch() != null) {
            joinAlbums(q);
            q.search("albums.titlesearch", f.albumSearch());
        }
        if (q.joins("albums")) {
            columns.put("albums.title", "albums.title");
            columns.put("albums.titlesort", "albums.titlesort");
            columns.put("albums.discc", "albums.discc");
            columns.put("albums.artwork", "albums.artwork");
            columns.put("albums.compilation", "albums.compilation");
            columns.put("albums.replay_gain", "albums.replay_gain");
        }

        return new Built(q, rowOrder, columns);
    }

    private static void joinGenreTrack(LibrarySql q, List<String> rowOrder) {
        if (!q.joins("genre_track")) {
            q.join("JOIN genre_track ON genre_track.track = tracks.id ");
            rowOrder.add("genre_track._ROWID_");
        }
    }

    private static void joinContributorTracks(LibrarySql q, List<String> rowOrder) {
        if (!q.joins("contributor_track")) {
            q.join("JOIN contributor_track ON contributor_track.track = tracks.id ");
            rowOrder.add("contributor_track.id");
        }
    }

    private static void joinAlbums(LibrarySql q) {
        if (!q.joins("albums")) {
            q.join("JOIN albums ON albums.id = tracks.album ");
        }
    }
    /**
     * Perl: Commands.pm _playlistXtracksCommand_parseSearchTerms — the track search with $find{'audio'} = 1,
     * the joins of %joinMap and order_by $sort || $trackSort, distinct.
     * Unlike Perl: Perl appends "|| 0" and the ICU collation to the titlesort columns (SQLHelper append0/collate);
     * Java sorts the plain columns like the other library queries, tracks.id as last key.
     */
    @Override
    public List<Long> searchTrackIds(TrackSearch s) {
        LibrarySql q = new LibrarySql("FROM tracks ");

        if (s.genreIds() != null) {
            q.join("JOIN genre_track ON genre_track.track = tracks.id ");
            q.where("genre_track.genre IN (" + String.join(",", Collections.nCopies(s.genreIds().size(), "?")) + ")",
                    s.genreIds().toArray());
        }
        boolean hasRoles = s.roleIds() != null && !s.roleIds().isEmpty();
        if (s.contributorId() != null || s.nameSearch() != null || hasRoles) {
            q.join("JOIN contributor_track ON contributor_track.track = tracks.id ");
            if (s.nameSearch() != null) {
                q.join("JOIN contributors ON contributors.id = contributor_track.contributor ");
            }
        }
        if (s.joinAlbum()) {
            q.join("JOIN albums ON albums.id = tracks.album ");
        }
        // Perl: playlistXalbumCommand — genre.name and contributor.name LIKE, with joins of their own (a search may
        // also have genre.id or contributor.id); no escape character, as in SQLite
        if (s.genreName() != null) {
            q.join("JOIN genre_track name_gt ON name_gt.track = tracks.id JOIN genres name_g ON name_g.id = name_gt.genre ");
            q.where("name_g.name ILIKE ? ESCAPE ''", s.genreName());
        }
        if (s.contributorName() != null) {
            q.join("JOIN contributor_track name_ct ON name_ct.track = tracks.id "
                    + "JOIN contributors name_c ON name_c.id = name_ct.contributor ");
            q.where("name_c.name ILIKE ? ESCAPE ''", s.contributorName());
        }
        if (s.albumTitle() != null) q.where("albums.title ILIKE ? ESCAPE ''", s.albumTitle());
        if (s.trackTitle() != null) q.where("tracks.title ILIKE ? ESCAPE ''", s.trackTitle());

        // on search, only grab audio items.
        q.where("tracks.audio = TRUE");

        if (s.trackId() != null) q.where("tracks.id = ?", s.trackId());
        if (s.contributorId() != null) q.where("contributor_track.contributor = ?", s.contributorId());
        if (hasRoles) {
            q.where("contributor_track.role IN (" + String.join(",", Collections.nCopies(s.roleIds().size(), "?")) + ")",
                    s.roleIds().toArray());
        }
        if (s.albumId() != null) q.where("tracks.album = ?", s.albumId());
        if (s.albumYear() != null) q.where("albums.release_year = ?", s.albumYear());
        if (s.compilation() != null) {
            if (s.compilation() == 0) {
                // Perl: the [IS NULL, = 0] condition of Bug 3582 is overwritten with 0 in parseSearchTerms
                q.where("albums.compilation = FALSE");
            } else {
                q.where("albums.compilation = TRUE");
            }
        }
        if (s.titleSearch() != null) q.search("tracks.titlesearch", s.titleSearch());
        if (s.nameSearch() != null) q.search("contributors.namesearch", s.nameSearch());
        if (s.albumSearch() != null) q.search("albums.titlesearch", s.albumSearch());

        List<String> order = switch (s.sort() != null ? s.sort() : SearchSort.TRACK) {
            case ALBUM -> List.of("albums.titlesort", "tracks.disc", "tracks.tracknum", "tracks.titlesort");
            case ALBUM_YEAR -> List.of("albums.release_year", "albums.titlesort", "tracks.disc", "tracks.tracknum", "tracks.titlesort");
            case TRACK -> List.of("tracks.disc", "tracks.tracknum", "tracks.titlesort");
        };

        List<String> columns = new ArrayList<>();
        columns.add("tracks.id");
        for (int i = 0; i < order.size(); i++) columns.add(order.get(i) + " AS o" + i);
        List<String> orderAliases = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) orderAliases.add("o" + i);
        orderAliases.add("tracks.id");

        String sql = q.select("DISTINCT " + String.join(", ", columns),
                "ORDER BY " + String.join(", ", orderAliases) + " " + LibrarySql.limit(s.offset(), s.limit()));
        return jdbc.query(sql, (rs, n) -> rs.getLong(1), q.params());
    }

    @Override
    public List<TrackArtist> mixTracks(List<Long> genreIds, Integer year) {
        LibrarySql q = mixQuery(genreIds);
        if (year != null) q.where("tracks.release_year = ?", year);
        return jdbc.query(q.select("DISTINCT tracks.id, tracks.primary_artist", "ORDER BY tracks.id"),
                (rs, n) -> new TrackArtist(rs.getLong(1), (Long) rs.getObject(2, Long.class)), q.params());
    }

    @Override
    public List<Integer> mixYears(List<Long> genreIds) {
        LibrarySql q = mixQuery(genreIds);
        q.where("tracks.release_year IS NOT NULL");
        return jdbc.query(q.select("DISTINCT tracks.release_year", "ORDER BY tracks.release_year"),
                (rs, n) -> rs.getInt(1), q.params());
    }

    /** Perl: Mixer::getIdList — where (tracks.content_type != "cpl" AND … != "dir"), genreId */
    private static LibrarySql mixQuery(List<Long> genreIds) {
        LibrarySql q = new LibrarySql("FROM tracks ");
        if (genreIds != null) {
            q.join("JOIN genre_track ON genre_track.track = tracks.id ");
            q.where("genre_track.genre IN (" + String.join(",", Collections.nCopies(genreIds.size(), "?")) + ")",
                    genreIds.toArray());
        }
        q.where("tracks.content_type NOT IN ('cpl', 'src', 'ssp', 'dir', 'cue', 'cur')");
        return q;
    }

    /**
     * Perl: Slim::Schema::ResultSet::Playlist getPlaylists.
     * TODO Perl: collate
     */
    @Override
    public List<Long> getPlaylists(List<String> contentTypes, List<String> search) {
        LibrarySql q = new LibrarySql("FROM tracks ");

        if (search != null) q.search("tracks.titlesearch", search);

        q.where("tracks.content_type IN (" + String.join(",", Collections.nCopies(contentTypes.size(), "?")) + ")",
                contentTypes.toArray());

        // Unlike Perl: tracks.id as tie breaker (SQLite returns equal titlesorts in rowid order)
        return jdbc.query(q.select("tracks.id", "ORDER BY tracks.titlesort, tracks.id"), (rs, n) -> rs.getLong(1), q.params());
    }
}
