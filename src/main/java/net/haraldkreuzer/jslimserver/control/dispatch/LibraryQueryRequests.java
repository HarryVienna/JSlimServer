package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.AlbumList;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.AlbumList.Album;
import net.haraldkreuzer.jslimserver.core.library.AlbumList.Detail;
import net.haraldkreuzer.jslimserver.core.library.ArtistList;
import net.haraldkreuzer.jslimserver.core.library.ArtistList.Artist;
import net.haraldkreuzer.jslimserver.core.library.GenreList;
import net.haraldkreuzer.jslimserver.core.library.GenreList.Genre;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.PlaylistList;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.YearList;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static net.haraldkreuzer.jslimserver.control.dispatch.QueryParams.id;
import static net.haraldkreuzer.jslimserver.control.dispatch.QueryParams.ids;
import static net.haraldkreuzer.jslimserver.control.dispatch.QueryParams.range;
import static net.haraldkreuzer.jslimserver.control.dispatch.QueryParams.roles;
import static net.haraldkreuzer.jslimserver.control.dispatch.QueryParams.year;

/**
 * The LMS forms of the library queries (group D): the parameters become a filter of a list of the core
 * ({@link AlbumList}, {@link ArtistList}, {@link GenreList}, {@link YearList}, {@link PlaylistList},
 * {@link TrackList}), its entries the
 * LMS answer with its tags and Perl types (Perl: Slim::Control::Queries albumsQuery, artistsQuery, genresQuery,
 * yearsQuery, titlesQuery, playlistsQuery, playlistsTracksQuery, playlistPlaylistsinfoQuery; the folders are in
 * {@link MediaFolderRequests}).
 */
@Component
public class LibraryQueryRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(LibraryQueryRequests.class);

    private final TrackTags trackTags;
    private final TrackList trackList;
    private final PlaylistService playlistService;
    private final AlbumList albumList;
    private final ArtistList artistList;
    private final GenreList genreList;
    private final YearList yearList;
    private final PlaylistList playlistList;
    private final LibraryScan libraryScan;
    private final TrackService trackService;

    /** Perl: songinfoQuery — all letters except u, A & S, G & P, Z */
    private static final String SONGINFO_TAGS = "abcdefghijJklmnopqrstvwxyzBCDEFHIJKLMNOQRTUVWXY";

    public LibraryQueryRequests(TrackTags trackTags, TrackList trackList, PlaylistService playlistService,
                                AlbumList albumList,
                                ArtistList artistList, GenreList genreList, YearList yearList,
                                PlaylistList playlistList, LibraryScan libraryScan,
                                TrackService trackService) {
        this.trackService = trackService;
        this.trackTags = trackTags;
        this.trackList = trackList;
        this.playlistService = playlistService;
        this.albumList = albumList;
        this.artistList = artistList;
        this.genreList = genreList;
        this.yearList = yearList;
        this.playlistList = playlistList;
        this.libraryScan = libraryScan;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("albums", "_index", "_quantity"), 0, 1, 1, this::albums);
        registry.addDispatch(List.of("artists", "_index", "_quantity"), 0, 1, 1, this::artists);
        registry.addDispatch(List.of("genres", "_index", "_quantity"), 0, 1, 1, this::genres);
        registry.addDispatch(List.of("playlists", "_index", "_quantity"), 0, 1, 1, this::playlists);
        registry.addDispatch(List.of("playlists", "tracks", "_index", "_quantity"), 0, 1, 1, this::playlistsTracks);
        registry.addDispatch(List.of("playlisttracks", "_index", "_quantity"), 0, 1, 1, this::playlistsTracks);
        registry.addDispatch(List.of("songinfo", "_index", "_quantity"), 0, 1, 1, this::songinfo);
        registry.addDispatch(List.of("search", "_index", "_quantity"), 0, 1, 1, this::search);
        registry.addDispatch(List.of("songs", "_index", "_quantity"), 0, 1, 1, this::titles);
        registry.addDispatch(List.of("titles", "_index", "_quantity"), 0, 1, 1, this::titles);
        registry.addDispatch(List.of("tracks", "_index", "_quantity"), 0, 1, 1, this::titles);
        registry.addDispatch(List.of("years", "_index", "_quantity"), 0, 1, 1, this::years);
    }

    /**
     * Perl: Queries.pm songinfoQuery — the data of one track (track_id or url) as songinfo_loop, one entry per field,
     * the fields from _index for _quantity.
     * Unlike Perl: Perl gives the fields in the order of a Perl hash (random); Java in the order of its tags.
     */
    public void songinfo(Request request) {
        String url = request.getParam("url");
        String trackId = request.getParam("track_id");
        if (trackId == null && url == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String tags = request.getParam("tags") != null ? request.getParam("tags") : SONGINFO_TAGS;

        TrackItem item = trackId != null
                ? (id(trackId) != null ? trackService.find(id(trackId)) : null)
                : trackService.findTrack(url);

        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        if (item != null) {
            Map<String, Object> hash = songData(item, tags);
            Request.Normalized n = request.normalize(request.getParams().get("_index"),
                    request.getParams().get("_quantity"), hash.size());
            if (n.valid()) {
                int idx = 0;
                int chunkCount = 0;
                for (Map.Entry<String, Object> e : hash.entrySet()) {
                    if (idx >= n.startIndex() && idx <= n.end()) {
                        request.addResultLoop("songinfo_loop", chunkCount, e.getKey(), e.getValue());
                        chunkCount++;
                    }
                    idx++;
                }
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: _songData of the object — a track of the library or a stream */
    private Map<String, Object> songData(TrackItem item, String tags) {
        if (item instanceof RemoteTrack remote) return trackTags.remoteSongData(RemoteEntry.of(remote), tags);
        if (!(item instanceof Track track)) return Map.of();
        TrackList.Track data = trackTags.tracks(List.of(track.getId()), tags).get(track.getId());
        if (data == null) return Map.of();
        Map<String, Object> hash = new LinkedHashMap<>(trackTags.songData(data, TrackTags.objectTags(tags, track)));
        // Perl: _songData of the object adds only defined values — musicmagic_mixable is a column without value
        if (!PerlUtils.isTrue(hash.get("musicmagic_mixable"))) hash.remove("musicmagic_mixable");
        return hash;
    }

    /**
     * Perl: Queries.pm searchQuery — artists (every role), albums, genres and audio tracks whose names match the term,
     * each as {type}s_count and {type}s_loop ({type}_id, {type}; with extended:1 also the album's artwork, the
     * track's coverid and audio), and the sum as count.
     * Unlike Perl: the LMS 8.3 orders by the weight of its full text search; Java has none and orders by name like
     * the browse lists.
     */
    public void search(Request request) {
        String term = request.getParam("term");
        boolean extended = PerlUtils.isTrue(request.getParam("extended"));
        if (term == null || term.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }
        Object index = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");
        ListPage.Range range = range(index, quantity);
        long total = 0;

        ListPage<Artist> artists = artistList.page(new ArtistList.Filter(null, null,
                List.of(ContributorRole.values()), null, term, null, null), range);
        total += artists.total();
        if (request.normalize(index, quantity, (int) artists.total()).valid()) {
            request.addResult("contributors_count", artists.total());
            int i = 0;
            for (Artist a : artists.items()) {
                request.addResultLoop("contributors_loop", i, "contributor_id", a.id());
                request.addResultLoop("contributors_loop", i++, "contributor", a.name());
            }
        }

        AlbumList.Filter albumFilter = new AlbumList.Filter(null, null, term, null, null, null, null, null);
        ListPage<Album> albums = albumList.page(albumFilter, AlbumSort.ALBUM, range, EnumSet.noneOf(Detail.class));
        total += albums.total();
        if (request.normalize(index, quantity, (int) albums.total()).valid()) {
            request.addResult("albums_count", albums.total());
            int i = 0;
            for (Album a : albums.items()) {
                request.addResultLoop("albums_loop", i, "album_id", a.id());
                request.addResultLoop("albums_loop", i, "album", a.title());
                if (extended) request.addResultLoop("albums_loop", i, "artwork", a.artwork());
                i++;
            }
        }

        ListPage<Genre> genres = genreList.page(new GenreList.Filter(term, null, null, null, null, null), range);
        total += genres.total();
        if (request.normalize(index, quantity, (int) genres.total()).valid()) {
            request.addResult("genres_count", genres.total());
            int i = 0;
            for (Genre g : genres.items()) {
                request.addResultLoop("genres_loop", i, "genre_id", g.id());
                request.addResultLoop("genres_loop", i++, "genre", g.name());
            }
        }

        TrackList.Filter trackFilter = new TrackList.Filter(term, null, null, null, null, null, null, null, null);
        ListPage<TrackList.Track> tracks = trackList.page(trackFilter, TrackSort.TITLE, range, TrackTags.details(""));
        total += tracks.total();
        if (request.normalize(index, quantity, (int) tracks.total()).valid()) {
            request.addResult("tracks_count", tracks.total());
            int i = 0;
            for (TrackList.Track t : tracks.items()) {
                request.addResultLoop("tracks_loop", i, "track_id", t.row().id());
                request.addResultLoop("tracks_loop", i, "track", t.row().title());
                if (extended) {
                    request.addResultLoop("tracks_loop", i, "coverid", t.row().coverid());
                    request.addResultLoop("tracks_loop", i, "audio", 1);
                }
                i++;
            }
        }

        request.addResult("count", total);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries.pm albumsQuery */
    public void albums(Request request) {
        // get our parameters
        String tags          = PerlUtils.isTrue(request.getParam("tags")) ? request.getParam("tags") : "l";
        String compilation   = request.getParam("compilation");
        String contributorID = request.getParam("artist_id");
        String roleID        = QueryParams.ifTrue(request.getParam("role_id"));
        String sortParam     = PerlUtils.isTrue(request.getParam("sort")) ? request.getParam("sort")
                             : (PerlUtils.isTrue(roleID) ? "artistalbum" : "album");

        AlbumSort sort;
        try {
            sort = AlbumSort.valueOf(sortParam.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        AlbumList.Filter filter = new AlbumList.Filter(id(request.getParam("track_id")),
                id(request.getParam("album_id")), request.getParam("search"), id(contributorID), roles(roleID),
                year(request.getParam("year")), ids(request.getParam("genre_id")),
                compilation != null ? PerlUtils.toNumber(compilation) == 1 : null);

        // Perl: $page_key is undef for new and random
        if (tags.contains("Z")) {
            var index = albumList.index(filter, sort);
            if (index.isPresent()) {
                request.addResult("indexList", QueryParams.indexList(index.get()));
                if (tags.contains("ZZ")) {
                    request.setStatus(RequestStatus.DONE);
                    return;
                }
            }
        }

        Set<Detail> details = EnumSet.noneOf(Detail.class);
        if (tags.contains("a")) details.add(Detail.ARTIST);
        if (tags.contains("aa") || tags.contains("SS")) details.add(Detail.ARTISTS);
        // Perl: albums.compilation is only known with tag w
        if (tags.contains("w")) details.add(Detail.NO_ARTISTS_OF_COMPILATIONS);

        ListPage<Album> page = "CC".equals(tags)
                ? new ListPage<>(List.of(), albumList.count(filter, sort))
                : albumList.page(filter, sort, range(request.getParams().get("_index"),
                        request.getParams().get("_quantity")), details);

        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        int chunkCount = 0;
        for (Album album : page.items()) {
            addAlbum(request, chunkCount, album, tags, contributorID);
            chunkCount++;
        }

        request.addResult("count", page.total());

        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: albumsQuery — one entry of albums_loop */
    private static void addAlbum(Request request, int chunkCount, Album album, String tags, String contributorID) {
        String loopname = "albums_loop";
        request.addResultLoop(loopname, chunkCount, "id", album.id());

        if (tags.contains("l")) {
            request.addResultLoop(loopname, chunkCount, "album", album.title());
        }
        if (tags.contains("y") && album.year() != null) {
            request.addResultLoop(loopname, chunkCount, "year", album.year());
        }
        if (tags.contains("j") && !album.remoteArtwork() && album.artwork() != null) {
            request.addResultLoop(loopname, chunkCount, "artwork_track_id", album.artwork());
        }
        if (tags.contains("K") && album.remoteArtwork()) {
            request.addResultLoop(loopname, chunkCount, "artwork_url", album.artwork());
        }
        if (tags.contains("t")) {
            request.addResultLoop(loopname, chunkCount, "title", album.plainTitle());
        }
        if (tags.contains("i") && album.disc() != null) {
            request.addResultLoop(loopname, chunkCount, "disc", album.disc());
        }
        if (tags.contains("q") && album.discCount() != null) {
            request.addResultLoop(loopname, chunkCount, "disccount", album.discCount());
        }
        if (tags.contains("w") && album.compilation() != null) {
            // Java column is BOOLEAN, Perl stores 1 / 0
            request.addResultLoop(loopname, chunkCount, "compilation", album.compilation() ? 1 : 0);
        }
        if (tags.contains("X") && album.replayGain() != null) {
            request.addResultLoop(loopname, chunkCount, "album_replay_gain", album.replayGain().doubleValue());
        }
        if (tags.contains("S")) {
            // Perl: the artist_id param as the client sent it, else albums.contributor
            Object artistId = PerlUtils.isTrue(contributorID) ? contributorID : album.artistId();
            if (artistId != null) request.addResultLoop(loopname, chunkCount, "artist_id", artistId);
        }
        if (tags.contains("a") && album.artistName() != null) {
            request.addResultLoop(loopname, chunkCount, "artist", album.artistName());
        }
        if (tags.contains("s") && album.textKey() != null) {
            request.addResultLoop(loopname, chunkCount, "textkey", album.textKey());
        }

        // Perl: GROUP_CONCAT of the names and of the ids, joined with ',' (a name with a comma splits there too)
        if (album.artists() != null) {
            String names = album.artists().stream().map(Named::name).collect(Collectors.joining(","));
            if (tags.contains("aa") && PerlUtils.isTrue(names)) {
                request.addResultLoop(loopname, chunkCount, "artists", names);
            }
            if (tags.contains("SS")) {
                request.addResultLoop(loopname, chunkCount, "artist_ids",
                        album.artists().stream().map(a -> String.valueOf(a.id())).collect(Collectors.joining(",")));
            }
        }
    }

    /** Perl: Queries.pm artistsQuery */
    public void artists(Request request) {
        String tags = request.getParam("tags") != null ? request.getParam("tags") : "";

        ArtistList.Filter filter = new ArtistList.Filter(id(request.getParam("track_id")),
                id(request.getParam("artist_id")), roles(request.getParam("role_id")),
                ids(request.getParam("genre_id")), request.getParam("search"), id(request.getParam("album_id")),
                year(request.getParam("year")));

        List<List<Object>> indexList = null;
        if (tags.contains("Z")) {
            indexList = QueryParams.indexList(artistList.index(filter));
            if (tags.contains("ZZ")) {
                request.addResult("indexList", indexList);
                request.setStatus(RequestStatus.DONE);
                return;
            }
        }

        ListPage<Artist> page = "CC".equals(tags)
                ? new ListPage<>(List.of(), artistList.count(filter))
                : artistList.page(filter, range(request.getParams().get("_index"), request.getParams().get("_quantity")));

        // now build the result
        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        String loopname = "artists_loop";
        int chunkCount = 0;
        for (Artist artist : page.items()) {
            request.addResultLoop(loopname, chunkCount, "id", artist.id());
            request.addResultLoop(loopname, chunkCount, "artist", artist.name());
            if (tags.contains("s")) request.addResultLoop(loopname, chunkCount, "textkey", artist.textKey());
            chunkCount++;
        }

        if (indexList != null) request.addResult("indexList", indexList);

        request.addResult("count", page.total());

        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries.pm genresQuery */
    public void genres(Request request) {
        String tags = request.getParam("tags") != null ? request.getParam("tags") : "";

        GenreList.Filter filter = new GenreList.Filter(request.getParam("search"), year(request.getParam("year")),
                id(request.getParam("artist_id")), id(request.getParam("album_id")), id(request.getParam("track_id")),
                ids(request.getParam("genre_id")));

        if (tags.contains("Z")) {
            request.addResult("indexList", QueryParams.indexList(genreList.index(filter)));
            if (tags.contains("ZZ")) {
                request.setStatus(RequestStatus.DONE);
                return;
            }
        }

        ListPage<Genre> page = "CC".equals(tags)
                ? new ListPage<>(List.of(), genreList.count(filter))
                : genreList.page(filter, range(request.getParams().get("_index"), request.getParams().get("_quantity")));

        // now build the result
        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        String loopname = "genres_loop";
        int chunkCount = 0;
        for (Genre genre : page.items()) {
            request.addResultLoop(loopname, chunkCount, "id", genre.id());
            request.addResultLoop(loopname, chunkCount, "genre", genre.name());
            if (tags.contains("s")) request.addResultLoop(loopname, chunkCount, "textkey", genre.textKey());
            chunkCount++;
        }

        request.addResult("count", page.total());
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries.pm yearsQuery */
    public void years(Request request) {
        // Perl: ($hasAlbums || $libraryID) ? ('albums.year', 'albums') : ('id', 'years')
        ListPage<Integer> page = yearList.page(
                new YearList.Filter(PerlUtils.isTrue(request.getParam("hasAlbums")), year(request.getParam("year"))),
                range(request.getParams().get("_index"), request.getParams().get("_quantity")));

        // now build the result
        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        String loopname = "years_loop";
        int chunkCount = 0;
        for (Integer y : page.items()) {
            request.addResultLoop(loopname, chunkCount, "year", y);
            chunkCount++;
        }

        request.addResult("count", page.total());
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries.pm playlistsQuery */
    public void playlists(Request request) {
        String tags = PerlUtils.isTrue(request.getParam("tags")) ? request.getParam("tags") : "";

        ListPage<PlaylistList.Playlist> page = playlistList.page(request.getParam("search"),
                range(request.getParams().get("_index"), request.getParams().get("_quantity")));

        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        String loopname = "playlists_loop";
        int chunkCount = 0;
        for (PlaylistList.Playlist playlist : page.items()) {
            request.addResultLoop(loopname, chunkCount, "id", playlist.id());
            request.addResultLoop(loopname, chunkCount, "playlist", playlist.title());
            if (tags.contains("u")) request.addResultLoop(loopname, chunkCount, "url", playlist.url());
            if (tags.contains("s")) request.addResultLoop(loopname, chunkCount, "textkey", playlist.textKey());
            // Perl: extid — not in the Java schema (always undef for local playlists)
            if (tags.contains("E")) request.addResultLoop(loopname, chunkCount, "extid", null);
            if (tags.contains("x")) request.addResultLoop(loopname, chunkCount, "remote", playlist.remote() ? 1 : 0);
            chunkCount++;
        }

        request.addResult("count", page.total());

        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries.pm titlesQuery — titles, songs, tracks */
    public void titles(Request request) {
        String tags = "gald";

        // get our parameters
        String tagsprm       = request.getParam("tags");
        String sort          = request.getParam("sort");
        String search        = request.getParam("search");

        // did we have override on the defaults?
        // note that this is not equivalent to
        // $val = $param || $default;
        // since when $default eq '' -> $val eq $param
        if (tagsprm != null) tags = tagsprm;

        TrackSort orderBy = TrackSort.TITLE;

        if (PerlUtils.isTrue(sort)) {
            if (sort.equals("tracknum")) {
                tags += "t";
                orderBy = TrackSort.TRACKNUM;
            } else if (sort.startsWith("sql=")) {
                // Unlike Perl: raw SQL sort is not supported (Java column names differ), titlesort is used
                LOGGER.warn("titles: raw SQL sort not supported: {}", sort);
            } else if (sort.equals("albumtrack")) {
                tags += "tl";
                orderBy = TrackSort.ALBUMTRACK;
            }
        }

        boolean stillScanning = libraryScan.scanning();

        // Normalize any search parameters
        if (!PerlUtils.isTrue(search) || !QueryParams.specified(search)) {
            search = null;
        } else if (search.startsWith("sql=")) {
            // Unlike Perl: raw SQL search is not supported (Java column names differ)
            LOGGER.warn("titles: raw SQL search not supported: {}", search);
            search = null;
        }

        // Perl: _getTagDataForTracks takes the ids only if they are true
        TrackList.Filter filter = new TrackList.Filter(search, id(QueryParams.ifTrue(request.getParam("album_id"))),
                year(QueryParams.ifTrue(request.getParam("year"))), ids(QueryParams.ifTrue(request.getParam("genre_id"))),
                id(QueryParams.ifTrue(request.getParam("artist_id"))), id(QueryParams.ifTrue(request.getParam("track_id"))),
                roles(request.getParam("role_id")), null, null);

        ListPage<TrackList.Track> data = switch (tags) {
            case "CC" -> new ListPage<>(List.of(), trackList.count(filter));
            // return IDs only
            case "II" -> trackList.page(filter, null, range(request.getParams().get("_index"),
                    request.getParams().get("_quantity")), TrackTags.details(tags));
            default -> trackList.page(filter, orderBy, range(request.getParams().get("_index"),
                    request.getParams().get("_quantity")), TrackTags.details(tags));
        };

        if (stillScanning) {
            request.addResult("rescan", 1);
        }

        String loopname = "titles_loop";
        // this is the count of items in this part of the request (e.g., menu 100 200)
        // not to be confused with $count, which is the count of the entire list
        int chunkCount = 0;

        for (TrackList.Track track : data.items()) {
            trackTags.addSong(request, loopname, chunkCount, track, tags, null, null);
            chunkCount++;
        }

        request.addResult("count", data.total());

        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: Queries.pm playlistsTracksQuery (also the deprecated "playlisttracks").
     * Unlike Perl: Perl's _addSong reads each track object (_songData); Java takes the data of the tracks of the slice
     * from {@link TrackTags#find} — like Perl's object path, tag x is left out for a local track.
     */
    public void playlistsTracks(Request request) {
        // get our parameters
        String tags       = "gald";
        Object index      = request.getParams().get("_index");
        Object quantity   = request.getParams().get("_quantity");
        String tagsprm    = request.getParam("tags");
        String playlistID = request.getParam("playlist_id");

        if (playlistID == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        // did we have override on the defaults?
        if (tagsprm != null) tags = tagsprm;

        List<LibraryItem> iterator = null;

        Track playlistObj = PerlUtils.id(playlistID).flatMap(playlistService::find).orElse(null);

        if (playlistObj != null) {
            iterator = playlistService.tracks(playlistObj);
            if (PerlUtils.isTrue(playlistObj.getTitle())) request.addResult("__playlistTitle", playlistObj.getTitle());
        }

        // now build the result

        if (libraryScan.scanning()) {
            request.addResult("rescan", 1);
        }

        if (iterator != null) {

            int count = iterator.size();

            Request.Normalized n = request.normalize(index, quantity, count);

            // Perl: if ($valid || $start == $end) — also true for an invalid range (start = end = 0),
            // then the slice is the first track
            if (n.valid() || n.startIndex() == n.end()) {

                Object cur = n.start();
                String loopname = "playlisttracks_loop";
                int chunkCount = 0;

                List<LibraryItem> slice = count > 0
                        ? iterator.subList(Math.min(n.startIndex(), count), Math.min(n.end() + 1, count))
                        : List.of();

                // the tracks of the library have tag data
                List<Long> trackIds = new ArrayList<>();
                for (LibraryItem eachitem : slice) {
                    if (eachitem instanceof Track t) trackIds.add(t.getId());
                }
                Map<Long, TrackList.Track> songData = trackTags.tracks(trackIds, tags);

                for (LibraryItem eachitem : slice) {
                    if (eachitem instanceof Track t) {
                        TrackList.Track data = songData.get(t.getId());
                        if (data != null) {
                            trackTags.addSong(request, loopname, chunkCount, data, TrackTags.objectTags(tags, eachitem),
                                    "playlist index", cur);
                            chunkCount++;
                        }
                    } else if (eachitem instanceof RemoteTrack remote) {
                        trackTags.add(request, loopname, chunkCount,
                                trackTags.remoteSongData(RemoteEntry.of(remote), tags), "playlist index", cur);
                        chunkCount++;
                    }

                    // Perl: $cur++ — a number from now on
                    cur = (long) PerlUtils.toNumber(cur) + 1;
                }
            }
            request.addResult("count", count);

        } else {

            request.addResult("count", 0);
        }

        request.setStatus(RequestStatus.DONE);
    }
}
