package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.SearchField;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.TrackSearch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils.isTrue;

/**
 * Translates between LMS browse request parameters ({@code mode}, {@code searchTags}, {@code sort}, {@code search},
 * {@code sql=...}) and the core's {@link LibraryRef} / {@link LibraryFilter}.
 */
public final class BrowseFilterCodec {

    /** Perl: our @topLevelArgs — the searchTags of a request, in this order */
    private static final List<String> TOP_LEVEL_ARGS = List.of("track_id", "artist_id", "genre_id", "album_id",
            "playlist_id", "year", "folder_id", "role_id", "library_id");

    private static final Pattern SQL_CLAUSE = Pattern.compile("^(\\w+\\.\\w+) LIKE '(.*)'$");

    private BrowseFilterCodec() {}

    /** Perl: _topLevel — the params of the entry ($opml->{query}): the searchTags, sort, search and mode */
    public static Map<String, Object> entryParams(Map<String, Object> params) {
        Map<String, Object> entry = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(TOP_LEVEL_ARGS);
        keys.add("remote_library");
        keys.addAll(List.of("sort", "search", "mode"));
        for (String key : keys) {
            if (isTrue(params.get(key))) entry.put(key, params.get(key));
        }
        return entry;
    }

    /** Perl: _topLevel — the feed of the mode with the searchTags, sort, search of the params */
    public static LibraryRef ref(Map<String, Object> params, AlbumSort orderBy) {
        LibraryFilter filter = filter(params);
        String sort = isTrue(params.get("sort")) ? params.get("sort").toString() : null;
        String search = isTrue(params.get("search")) ? params.get("search").toString() : null;
        String mode = isTrue(params.get("mode")) ? params.get("mode").toString() : null;
        if (mode == null) return null;
        return switch (mode) {
            case "artists" -> new LibraryRef.Artists(filter, search);
            case "albums" -> {
                // Perl: _albums — the order asked for, unless the albums are random or the latest: the orderBy of the params,
                // else the one of the menu
                AlbumSort order = albumSort(sort);
                if (order == null || !order.picks()) {
                    order = isTrue(params.get("orderBy")) ? albumSort(params.get("orderBy").toString())
                            : orderBy != null ? orderBy : order;
                }
                yield new LibraryRef.Albums(filter, order, search);
            }
            case "genres" -> new LibraryRef.Genres(filter, search);
            case "years" -> new LibraryRef.Years(filter);
            case "tracks" -> {
                TrackSearch trackSearch = search == null ? null : search.startsWith("sql=")
                        ? patterns(search) : new TrackSearch.Words(search);
                // when searching we don't want tracks to be sorted by album first
                TrackSort trackSort = sort != null ? trackSort(sort) : search != null ? null : TrackSort.ALBUMTRACK;
                yield new LibraryRef.Tracks(filter, trackSort, trackSearch);
            }
            case "bmf" -> new LibraryRef.Folder(filter);
            case "playlists" -> new LibraryRef.Playlists(filter, search);
            case "playlistTracks" -> new LibraryRef.PlaylistTracks(filter, isTrue(params.get("noEdit")));
            case "search" -> new LibraryRef.Search(filter);
            default -> null;
        };
    }

    /** Perl: _tagsToParams($searchTags) — the filter as params, in the order of @topLevelArgs */
    public static Map<String, Object> params(LibraryFilter f) {
        Map<String, Object> p = new LinkedHashMap<>();
        if (f.trackId() != null) p.put("track_id", String.valueOf(f.trackId()));
        if (f.artistId() != null) p.put("artist_id", String.valueOf(f.artistId()));
        if (f.genreIds() != null) p.put("genre_id", join(f.genreIds()));
        if (f.albumId() != null) p.put("album_id", String.valueOf(f.albumId()));
        if (f.playlistId() != null) p.put("playlist_id", String.valueOf(f.playlistId()));
        if (f.year() != null) p.put("year", String.valueOf(f.year()));
        if (f.folderId() != null) p.put("folder_id", String.valueOf(f.folderId()));
        if (f.roles() != null) p.put("role_id", f.roles().stream().map(Enum::name).collect(Collectors.joining(",")));
        if (f.libraryId() != null) p.put("library_id", f.libraryId());
        if (f.onlineArtists()) p.put("include_online_only_artists", "1");
        return p;
    }

    public static String spell(TrackSort sort) {
        return sort == null ? null : sort.name().toLowerCase(Locale.ROOT);
    }

    /** Perl: searchSql — the patterns as "sql=…" */
    public static String spell(TrackSearch.Patterns p) {
        String column = switch (p.field()) {
            case ARTIST -> "contributors.namesearch";
            case ALBUM -> "albums.titlesearch";
            case TITLE -> "tracks.titlesearch";
        };
        List<String> parts = p.patterns().stream().map(s -> column + " LIKE '" + s.replace("'", "''") + "'").toList();
        return "sql=" + (parts.size() > 1 ? "(" + String.join(" OR ", parts) + ")" : parts.getFirst());
    }

    /** Perl: the searchTags — the true values of @topLevelArgs */
    private static LibraryFilter filter(Map<String, Object> params) {
        // Perl: include_online_only_artists is no argument of the top level — a request does not carry it on
        return new LibraryFilter(id(params.get("track_id")), id(params.get("artist_id")), ids(params.get("genre_id")),
                id(params.get("album_id")), id(params.get("playlist_id")), year(params.get("year")),
                id(params.get("folder_id")), roles(params.get("role_id")),
                isTrue(params.get("library_id")) ? params.get("library_id").toString() : null, false);
    }

    private static Long id(Object value) {
        if (!isTrue(value)) return null;
        try {
            return Long.valueOf(value.toString().trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private static List<Long> ids(Object value) {
        if (!isTrue(value)) return null;
        return Arrays.stream(value.toString().split(",")).map(BrowseFilterCodec::id).toList();
    }

    private static Integer year(Object value) {
        Long y = id(value);
        return y != null ? (int) (long) y : null;
    }

    private static List<ContributorRole> roles(Object value) {
        if (!isTrue(value)) return null;
        List<ContributorRole> roles = new ArrayList<>();
        for (String r : value.toString().split(",")) {
            String name = ContributorRole.roleToType(r.trim());
            try {
                roles.add(ContributorRole.valueOf(name != null ? name : r.trim()));
            } catch (IllegalArgumentException e) {
                // an unknown role
            }
        }
        return roles;
    }

    /** Perl: the sorts of %orderByList and new, changed, random; others are no order (Perl: $sort = undef) */
    private static AlbumSort albumSort(String sort) {
        if (sort == null) return null;
        try {
            return AlbumSort.valueOf(sort.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static TrackSort trackSort(String sort) {
        return switch (sort) {
            case "tracknum" -> TrackSort.TRACKNUM;
            case "albumtrack" -> TrackSort.ALBUMTRACK;
            default -> TrackSort.TITLE;
        };
    }

    /** Perl: the search of an "All Songs" of a search: "sql=<column> LIKE '…'", several in parentheses with OR */
    private static TrackSearch patterns(String search) {
        String body = search.substring(4);
        if (body.startsWith("(") && body.endsWith(")")) body = body.substring(1, body.length() - 1);
        SearchField field = null;
        List<String> patterns = new ArrayList<>();
        for (String part : body.split(" OR ")) {
            Matcher m = SQL_CLAUSE.matcher(part.trim());
            if (!m.find()) continue;
            field = switch (m.group(1)) {
                case "contributors.namesearch" -> SearchField.ARTIST;
                case "albums.titlesearch" -> SearchField.ALBUM;
                default -> SearchField.TITLE;
            };
            patterns.add(m.group(2).replace("''", "'"));
        }
        return field != null ? new TrackSearch.Patterns(field, patterns) : new TrackSearch.Words(search);
    }

    private static String join(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
