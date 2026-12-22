package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.SearchPatterns;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.queue.LibraryPlayback;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.queue.SearchShuffle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The LMS forms of what goes into a play queue, resolved to entries (Perl: Slim::Control::Commands
 * _playlistXtracksCommand_constructTrackList, _parseListRef, _parseSearchTerms, playlistcontrolCommand track_id).
 * Entries are first library objects (Track, RemoteTrack) — the requests shuffle them and show their titles — and then
 * {@link #toItems queue items} for the core. What an item given by URL or path stands for resolves the core
 * (UrlItems.ofItem).
 */
@Component
public class QueueItemResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(QueueItemResolver.class);

    private static final Pattern SCHEMA_FIELDS =
            Pattern.compile("(track|album|contributor|genre|year|playlist|comment|age|librarytracks|playlisttrack)\\.?");
    private static final Pattern TERM = Pattern.compile("^(.*)=(.*)$");
    private static final Pattern TRACK_KEY = Pattern.compile("^(playlist)?track(\\.?.*)$");

    private final TrackService trackService;
    private final LibraryPlayback libraryPlayback;
    private final LibraryTracks libraryTracks;
    private final SettingsStore settings;

    public QueueItemResolver(TrackService trackService, LibraryPlayback libraryPlayback, LibraryTracks libraryTracks,
                             SettingsStore settings) {
        this.trackService = trackService;
        this.libraryPlayback = libraryPlayback;
        this.libraryTracks = libraryTracks;
        this.settings = settings;
    }

    /** Perl: playlistXalbumCommand — the tracks of the core with these names (LIKE patterns), in the order they play */
    public List<TrackItem> byNames(String genre, String artist, String album, String title) {
        return new ArrayList<>(libraryTracks.byNames(genre, artist, album, title));
    }

    /**
     * The tracks of a search; playlist: the saved playlist they are, else null; shuffle: how the tracks are shuffled
     * when the player shuffles (Perl: playlistXtracksCommand — a search in the titles or by genre by artist, one in the
     * artist names by album)
     */
    public record Found(List<TrackItem> tracks, Track playlist, Optional<SearchShuffle.By> shuffle) {

        static Found none(Optional<SearchShuffle.By> shuffle) {
            return new Found(List.of(), null, shuffle);
        }
    }

    // -------------------------------------------------------------------------
    // Entries to queue items
    // -------------------------------------------------------------------------

    /**
     * Perl: Playlist::addTracks takes objects and URLs — the library object of each entry (Track, RemoteTrack for a
     * remote URL); entries without one are left out.
     * TODO Perl: volatile (tmp://) entries
     */
    public List<TrackItem> objects(List<?> entries) {
        return libraryPlayback.toTrackItems(entries);
    }

    /**
     * The queue entries of what a client gave — URLs and library objects as Perl's lists mix them: library tracks,
     * and remote entries (Perl: Slim::Schema::RemoteTrack)
     */
    public List<QueueItem> toItems(List<?> entries) {
        return itemsOf(objects(entries));
    }

    /** The queue entries of library objects */
    public List<QueueItem> itemsOf(List<? extends TrackItem> tracks) {
        return libraryPlayback.toQueueItems(tracks);
    }

    // -------------------------------------------------------------------------
    // Tracks of the library (Perl: playlistXtracksCommand, playlistcontrolCommand)
    // -------------------------------------------------------------------------

    /**
     * Perl: playlistcontrolCommand track_id — comma separated ids, negative for remote tracks; the order is kept. An
     * entry that is no number is no id.
     */
    public List<TrackItem> trackIds(String trackIdList) {
        List<Long> ids = new ArrayList<>();
        for (String id : trackIdList.split(",")) PerlUtils.id(id).ifPresent(ids::add);
        return libraryPlayback.resolve(new LibraryPlayback.Target.Tracks(ids)).tracks();
    }

    /** Perl: _playlistXtracksCommand_constructTrackList($client, $term, $list) — comma separated URLs */
    public List<TrackItem> urlList(Object list) {
        List<TrackItem> tracks = new ArrayList<>();
        if (list == null) return tracks;
        for (String url : list.toString().split(",")) {
            // Perl: only tracks of the library
            if (trackService.findTrack(url) instanceof Track t && t.getId() != null) tracks.add(t);
        }
        return tracks;
    }

    /** Perl: _playlistXtracksCommand_parseListRef($client, $term, $listRef) — the entries as the client gave them */
    public List<?> listRef(String term, Object listRef) {
        if (term.matches("(?i).*listref=(\\w+)&?.*")) {
            // TODO Perl: $listRef = $client->modeParam($1) — the list of a mode of a player's display
            LOGGER.warn("playlist: listref=<modeParam> is not ported ({})", term);
            return List.of();
        }

        if (listRef instanceof List<?> l) {
            return l;
        }

        return List.of();
    }

    /**
     * Perl: _playlistXtracksCommand_parseSearchTerms($client, $what, $cmd) — the tracks matching a term list
     * ("album.id=5&sort=…"). A saved playlist (playlist.id) gives its entries, also the remote ones.
     */
    public Found search(String what) {

        Map<String, String> terms = new LinkedHashMap<>();

        String w = what;
        // if there isn't an = sign, then change the first : to a =
        if (!w.contains("=")) {
            // Perl: s/(.*)?:(.*)/$1=$2/ — (.*) is greedy, so the last ':'
            int colon = w.lastIndexOf(':');
            if (colon >= 0) w = w.substring(0, colon) + "=" + w.substring(colon + 1);
        }

        for (String term : w.split("&")) {

            // If $terms has a leading &, split will generate an initial empty string
            if (term.isEmpty()) continue;

            Matcher kv = TERM.matcher(term);
            if (kv.find() && SCHEMA_FIELDS.matcher(kv.group(1)).find()) {
                terms.put(FileUrls.unescape(kv.group(1)), FileUrls.unescape(kv.group(2)));
            } else if (term.matches("^(library_id)=(.*)")) {
                terms.put("librarytracks.library", FileUrls.unescape(term.substring("library_id=".length())));
            }
        }

        Optional<SearchShuffle.By> shuffle = shuffle(terms.keySet());

        // Perl: %find — the conditions as the terms name them; what they mean decides the core (LibraryTracks)
        Map<String, Object> find = new LinkedHashMap<>();

        for (Map.Entry<String, String> e : terms.entrySet()) {
            String key = e.getKey();
            String value = e.getValue();

            // ignore anti-CSRF token
            if (key.equals("pageAntiCSRFToken")) {
                continue;
            }

            // Bug: 4063 - don't enforce contributor.role when coming from
            // the web UI's search.
            else if (key.equals("contributor.role")) {
                continue;
            }

            else if (key.toLowerCase(Locale.ROOT).equals("librarytracks.library")) {
                // Perl: the tracks of a library; here always the whole library
                continue;
            }

            // Do some mapping from the player browse mode. This is
            // already done in the web ui.
            else if (key.matches("^(playlist|age|album|contributor|genre|year)$")) {
                key = key + ".id";
            }

            // the track's album (Perl: album.id and age.id become track.album, without the album join)
            if (key.equals("album.id") || key.equals("age.id")) {
                key = "track.album";
            }

            // Turn 'track.*' into 'me.*'
            Matcher tm = TRACK_KEY.matcher(key);
            if (tm.find()) {
                key = "me" + tm.group(2);
            }

            // Meta tags that are passed.
            if (key.equals("limit") || key.equals("offset")) {
                find.put(key, (long) PerlUtils.toNumber(value));
            } else if (!key.equals("sort")) { // 'sort' handled afterwards...
                if (key.matches(".*\\.(?:name|title)search$")) {
                    find.put(key, searchPatterns(value));
                } else {
                    // Bug: 3582 — album.compilation=0 (Perl sets [IS NULL, = 0], the plain value overwrites it)
                    find.put(key, SortText.ignoreCase(value, true));
                }
            }
        }

        if (find.get("playlist.id") != null && find.get("me.id") == null) {

            // Treat playlists specially - they are containers.
            Long playlistId = PerlUtils.id(find.get("playlist.id")).orElse(null);
            LibraryPlayback.Resolved resolved = playlistId != null
                    ? libraryPlayback.resolve(new LibraryPlayback.Target.SavedPlaylist(playlistId, null))
                    : LibraryPlayback.Resolved.EMPTY;

            if (resolved.savedPlaylist() != null) {
                return new Found(resolved.tracks(), resolved.savedPlaylist(), shuffle);
            }

            return Found.none(shuffle);
        }
        find.remove("playlist.id");

        Set<String> supported = Set.of("me.id", "me.album", "contributor.id", "genre.id", "year.id", "album.year",
                "album.compilation", "me.titlesearch", "contributor.namesearch", "album.titlesearch", "limit", "offset");
        for (String key : find.keySet()) {
            if (!supported.contains(key)) {
                // Unlike Perl: Perl passes every column to DBIx; Java only knows the conditions above
                LOGGER.warn("playlist: search term {} is not ported", key);
                return Found.none(shuffle);
            }
        }

        Object genre = find.get("genre.id");
        Object year = find.get("year.id") != null ? find.get("year.id") : find.get("album.year");

        LibrarySelection selection = new LibrarySelection(number(find.get("me.id")),
                number(find.get("me.album")), number(find.get("contributor.id")),
                genre != null ? List.of((long) PerlUtils.toNumber(genre)) : null,
                year != null ? (int) PerlUtils.toNumber(year) : null,
                find.get("album.compilation") != null ? (int) PerlUtils.toNumber(find.get("album.compilation")) : null,
                patterns(find.get("me.titlesearch")), patterns(find.get("contributor.namesearch")),
                patterns(find.get("album.titlesearch")), order(terms.get("sort")),
                number(find.get("offset")), number(find.get("limit")));

        return new Found(new ArrayList<>(libraryTracks.of(selection)), null, shuffle);
    }

    /**
     * Perl: playlistXtracksCommand — $what =~ /contributor.namesearch/ shuffles by album, /track.titlesearch/ and
     * /genre.id/ by artist; here on the names of the terms
     */
    private static Optional<SearchShuffle.By> shuffle(Set<String> keys) {
        List<String> lower = keys.stream().map(key -> key.toLowerCase(Locale.ROOT)).toList();
        if (lower.stream().anyMatch(key -> key.contains("contributor.namesearch"))) {
            return Optional.of(SearchShuffle.By.ALBUM);
        }
        if (lower.stream().anyMatch(key -> key.contains("track.titlesearch") || key.contains("genre.id"))) {
            return Optional.of(SearchShuffle.By.ARTIST);
        }
        return Optional.empty();
    }

    /**
     * Perl: the sort of a search — the album sorts with the year first; the other album sorts (artistalbum,
     * albumtrack, new, random) and none keep the albums; any other sort the server does not know: the tracks
     * themselves. TODO Perl: order_by with a raw sort value ($sort = $value) is not ported.
     */
    public static LibrarySelection.Order order(String sort) {
        return LibraryPlayback.sortOrder(sort);
    }

    private static Long number(Object value) {
        return value != null ? (long) PerlUtils.toNumber(value) : null;
    }

    @SuppressWarnings("unchecked")
    private static List<String> patterns(Object value) {
        return (List<String>) value;
    }

    /** Perl: { 'like' => Slim::Utils::Text::searchStringSplit($value) } — the LIKE patterns */
    private List<String> searchPatterns(String value) {
        return SearchPatterns.of(value, settings.get(LibrarySettings.AREA).browse().searchSubstring());
    }
}
