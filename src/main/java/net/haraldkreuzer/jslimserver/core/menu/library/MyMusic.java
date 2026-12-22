package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.library.AlbumList;
import net.haraldkreuzer.jslimserver.core.library.ArtistList;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import net.haraldkreuzer.jslimserver.core.library.GenreList;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.PlaylistList;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.SearchPatterns;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.YearList;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.SearchField;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.TrackSearch;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibrarySearch;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * My Music: its nodes and what each list of it shows — which entries, their names, second lines, pictures and sort
 * letters, what an entry opens and what plays, and the extra entries at the end (Perl: Slim::Menu::BrowseLibrary, the
 * nodes of _registerBaseNodes and the feeds _artists, _albums, _genres, _years, _tracks, _bmf, _playlists,
 * _playlistTracks, _search). Built on the lists of the library ({@link AlbumList} …), not on the LMS queries.
 * TODO Perl: node filters and plugin nodes (registerNode, registerNodeFilter), extra items of plugins
 * (registerExtraItem — none in the server itself)
 */
@Service
public class MyMusic {

    /**
     * A node of My Music: a top level entry of the home menu (Perl: a node of registerNode).
     *
     * @param id           the node id, e.g. myMusicAlbums (Perl: id; the players hide nodes by it)
     * @param name         the token of its name
     * @param homeMenuText the token of its name on the home menu, null: the name
     * @param icon         the icon of the home menu, null: by its id (Perl: jiveIcon)
     * @param weight       its place on the home menu
     */
    public record Node(String id, String name, LibraryRef ref, String homeMenuText, String icon, int weight) {
    }

    /** Perl: the tracks of an album or artist list: dtuxgaAsSliqyorf — genre, artist, album, the artists by role */
    private static final Set<TrackList.Detail> TRACK_DETAILS = EnumSet.of(TrackList.Detail.GENRE,
            TrackList.Detail.ARTIST, TrackList.Detail.ALBUM, TrackList.Detail.ARTISTS);

    /** Perl: the tracks of a playlist: dtuxgaliqykorfcJK — genre, artist, album */
    private static final Set<TrackList.Detail> PLAYLIST_TRACK_DETAILS = EnumSet.of(TrackList.Detail.GENRE,
            TrackList.Detail.ARTIST, TrackList.Detail.ALBUM);

    private static final Image ALBUMS_ICON = new Image.Icon("html/images/albums.png");
    private static final Image SEARCH_ICON = new Image.Icon("html/images/search.png");

    private final AlbumList albumList;
    private final ArtistList artistList;
    private final GenreList genreList;
    private final YearList yearList;
    private final TrackList trackList;
    private final PlaylistList playlistList;
    private final PlaylistService playlistService;
    private final MusicFolders musicFolders;
    private final ContributorService contributorService;
    private final SettingsStore settings;
    private final PlayerSettingsService playerSettings;
    private final LibraryFolders libraryFolders;
    private final MediaUrls mediaUrls;

    public MyMusic(AlbumList albumList, ArtistList artistList, GenreList genreList, YearList yearList,
                   TrackList trackList, PlaylistList playlistList, PlaylistService playlistService,
                   MusicFolders musicFolders, ContributorService contributorService, SettingsStore settings,
                   PlayerSettingsService playerSettings, LibraryFolders libraryFolders, MediaUrls mediaUrls) {
        this.mediaUrls = mediaUrls;
        this.albumList = albumList;
        this.artistList = artistList;
        this.genreList = genreList;
        this.yearList = yearList;
        this.trackList = trackList;
        this.playlistList = playlistList;
        this.playlistService = playlistService;
        this.musicFolders = musicFolders;
        this.contributorService = contributorService;
        this.settings = settings;
        this.playerSettings = playerSettings;
        this.libraryFolders = libraryFolders;
    }

    private LibrarySettings.Browse browse() {
        return settings.get(LibrarySettings.AREA).browse();
    }

    // =================================================================================================================
    // the nodes
    // =================================================================================================================

    /** The nodes in the order they were registered, with their condition (Perl: _registerBaseNodes) */
    private List<Node> allNodes() {
        // Perl: join ',', Slim::Schema::Contributor->contributorRoles() — sorted role names
        List<ContributorRole> allRoles = ContributorRole.contributorRoles().stream().map(ContributorRole::valueOf).toList();
        LibraryFilter none = LibraryFilter.NONE;
        return List.of(
                // user configurable list of artists
                new Node("myMusicArtists", "BROWSE_BY_ARTIST", new LibraryRef.Artists(none, null),
                        "BROWSE_ARTISTS", null, 10),
                // Album artists only
                new Node("myMusicArtistsAlbumArtists", "BROWSE_BY_ALBUMARTIST",
                        new LibraryRef.Artists(none.withRoles(List.of(ContributorRole.ALBUMARTIST)), null),
                        "BROWSE_ALBUMARTISTS", "html/images/artists.png", 9),
                // All artists of all roles
                new Node("myMusicArtistsAllArtists", "BROWSE_BY_ALL_ARTISTS",
                        new LibraryRef.Artists(none.withRoles(allRoles), null),
                        "ALL_ARTISTS", "html/images/artists.png", 11),
                new Node("myMusicAlbums", "BROWSE_BY_ALBUM", new LibraryRef.Albums(none, null, null),
                        "BROWSE_ALBUMS", null, 20),
                new Node("myMusicGenres", "BROWSE_BY_GENRE", new LibraryRef.Genres(none, null),
                        "BROWSE_GENRES", null, 30),
                new Node("myMusicYears", "BROWSE_BY_YEAR", new LibraryRef.Years(none),
                        "BROWSE_YEARS", null, 40),
                new Node("myMusicNewMusic", "BROWSE_NEW_MUSIC", new LibraryRef.Albums(none, AlbumSort.NEW, null),
                        "BROWSE_NEW_MUSIC", null, 50),
                new Node("myMusicMusicFolder", "BROWSE_MUSIC_FOLDER", new LibraryRef.Folder(none),
                        "BROWSE_MUSIC_FOLDER", null, 70),
                new Node("myMusicPlaylists", "SAVED_PLAYLISTS", new LibraryRef.Playlists(none, null),
                        "SAVED_PLAYLISTS", null, 80),
                new Node("myMusicSearch", "SEARCH", new LibraryRef.Search(none), null, null, 90));
    }

    /** The nodes of My Music the player shows, in their order (Perl: the conditions of the nodes, isEnabledNode) */
    public List<Node> nodes(MenuContext context) {
        boolean unified = browse().unifiedArtistsList();
        Set<String> hidden = context.player() != null
                ? playerSettings.get(PlayerSettings.AREA, context.player().id()).browse().hiddenMenuNodes() : Set.of();
        return allNodes().stream().filter(node -> !hidden.contains(node.id())).filter(node -> switch (node.id()) {
            case "myMusicArtists" -> unified;
            case "myMusicArtistsAlbumArtists", "myMusicArtistsAllArtists" -> !unified;
            // Perl: scalar @{ getAudioDirs() } || scalar @{ getInactiveMediaDirs() } — both the music folders here
            case "myMusicMusicFolder" -> !libraryFolders.mediaDirs().isEmpty();
            // Perl: return 1 if Slim::Utils::Misc::getPlaylistDir()
            case "myMusicPlaylists" -> settings.get(LibrarySettings.AREA).library().playlistFolder().isPresent();
            // Perl: return Slim::Schema::hasLibrary() — Java always has a library
            default -> true;
        }).toList();
    }

    /** All nodes, also the hidden ones (Perl: %nodes) */
    public List<Node> registeredNodes() {
        return allNodes();
    }

    // =================================================================================================================
    // the lists
    // =================================================================================================================

    /** The list at this address */
    public LibraryList open(LibraryRef ref, MenuContext context) {
        return switch (ref) {
            case LibraryRef.Artists a -> artists(a);
            case LibraryRef.Albums a -> albums(a);
            case LibraryRef.Genres g -> genres(g);
            case LibraryRef.Years y -> years(y);
            case LibraryRef.Tracks t -> tracks(t);
            case LibraryRef.Folder f -> folder(f);
            case LibraryRef.Playlists p -> playlists(p);
            case LibraryRef.PlaylistTracks p -> playlistTracks(p);
            case LibraryRef.Search s -> search(s);
        };
    }

    /** What a search entry opens with these words (Perl: the feed of the search item with args.search) */
    public static LibraryRef searched(LibraryRef finds, String words) {
        return switch (finds) {
            case LibraryRef.Artists a -> new LibraryRef.Artists(a.filter(), words);
            case LibraryRef.Albums a -> new LibraryRef.Albums(a.filter(), a.sort(), words);
            case LibraryRef.Genres g -> new LibraryRef.Genres(g.filter(), words);
            // when searching we don't want tracks to be sorted by album first
            case LibraryRef.Tracks t -> new LibraryRef.Tracks(t.filter(), t.sort(), new TrackSearch.Words(words));
            case LibraryRef.Playlists p -> new LibraryRef.Playlists(p.filter(), words);
            default -> finds;
        };
    }

    /** Perl: _artists */
    private LibraryList artists(LibraryRef.Artists ref) {
        LibraryFilter f = ref.filter();
        String search = ref.search();
        LibrarySettings.Browse browse = browse();

        // the part of the library the albums of the artists come from
        LibraryFilter pt = f;
        if (!browse.filterAlbumsByGenre()) pt = pt.withGenres(null);
        if (!browse.filterAlbumsByRole() && f.roles() != null) {
            // "no role filter" means the default role list _plus_ what we specifically want
            List<ContributorRole> roles = null;
            if (browse.unifiedArtistsList()) {
                roles = new ArrayList<>(f.roles());
                roles.addAll(List.of(ContributorRole.ARTIST, ContributorRole.TRACKARTIST, ContributorRole.ALBUMARTIST));
                // the roles the user wants to see among the artists
                for (String r : contributorService.rolesInArtists()) roles.add(ContributorRole.valueOf(r));
            }
            pt = pt.withRoles(roles);
        }
        LibraryFilter albumsOf = pt;

        // only get external artists without album if no filter is set (Perl: queryTags Es)
        boolean searching = isTrue(search);
        boolean onlineArtists = f.libraryId() == null && !(searching && !f.narrowed() && f.roles() == null)
                && !f.narrowed() && (f.roles() == null || f.roles().contains(ContributorRole.ALBUMARTIST));

        ArtistList.Filter filter = new ArtistList.Filter(f.trackId(), f.artistId(), f.roles(), f.genreIds(), search,
                f.albumId(), f.year());

        return new LibraryList(null, albumsOf, range -> {
            ListPage<ArtistList.Artist> page = artistList.page(filter, range);
            List<BrowseNode> items = new ArrayList<>();
            for (ArtistList.Artist a : page.items()) {
                LibraryFilter of = albumsOf.withArtist(a.id());
                items.add(new LibraryEntry(MenuText.text(a.name()), null, null, a.textKey(),
                        new LibraryObject.Artist(a.id(), a.name()), new LibraryRef.Albums(of, null, null),
                        new LibraryRef.Tracks(of, TrackSort.ALBUMTRACK, null)));
            }
            return new ListPage<>(items, page.total());
        }, count -> {
            // Perl: a searchTag that is no role and no remote library — the include_online_only_artists tag counts
            if (f.narrowed() || f.libraryId() != null || onlineArtists) {
                LibraryFilter all = f.withOnlineArtists(onlineArtists);
                return List.of(new LibraryEntry(MenuText.token("ALL_ALBUMS"), null, null, null,
                        new LibraryObject.AllAlbums(), new LibraryRef.Albums(all, null, null),
                        new LibraryRef.Tracks(all, TrackSort.ALBUMTRACK, null)));
            } else if (searching) {
                return List.of(allSongsFound(ref, search, count, SearchField.ARTIST, null));
            }
            return List.of();
        }, () -> Optional.of(artistList.index(filter)));
    }

    /** Perl: allSongsSearchItem — "All Songs" of a search: the tracks whose field matches the search */
    private BrowseNode allSongsFound(LibraryRef searched, String words, int found, SearchField field, Image icon) {
        LibraryRef.Tracks tracks = new LibraryRef.Tracks(LibraryFilter.NONE, TrackSort.ALBUMTRACK,
                new TrackSearch.Patterns(field, SearchPatterns.of(words, browse().searchSubstring())));
        // no browsing into the "All Songs" of a search of tracks
        return new LibraryEntry(MenuText.token("ALL_SONGS"), null, icon, null,
                new LibraryObject.AllSongsFound(searched, words, found),
                field == SearchField.TITLE ? null : tracks, tracks);
    }

    /** Perl: _genres */
    private LibraryList genres(LibraryRef.Genres ref) {
        LibraryFilter f = ref.filter();
        GenreList.Filter filter = new GenreList.Filter(ref.search(), f.year(), f.artistId(), f.albumId(), f.trackId(),
                f.genreIds());
        // the artists of a genre are the album artists, unless all artists are in one list
        LibraryFilter scope = browse().unifiedArtistsList() ? f : f.withRoles(List.of(ContributorRole.ALBUMARTIST));

        return new LibraryList(null, scope, range -> {
            ListPage<GenreList.Genre> page = genreList.page(filter, range);
            List<BrowseNode> items = new ArrayList<>();
            for (GenreList.Genre g : page.items()) {
                LibraryFilter of = scope.withGenres(List.of(g.id()));
                items.add(new LibraryEntry(MenuText.text(g.name()), null, null, g.textKey(),
                        new LibraryObject.Genre(g.id(), g.name()), new LibraryRef.Artists(of, null),
                        new LibraryRef.Tracks(of, TrackSort.ALBUMTRACK, null)));
            }
            return new ListPage<>(items, page.total());
        }, count -> List.of(), () -> Optional.of(genreList.index(filter)));
    }

    /** Perl: _years — the years of the albums */
    private LibraryList years(LibraryRef.Years ref) {
        LibraryFilter f = ref.filter();
        YearList.Filter filter = new YearList.Filter(true, f.year());
        return new LibraryList(null, f, range -> {
            ListPage<Integer> page = yearList.page(filter, range);
            List<BrowseNode> items = new ArrayList<>();
            for (Integer y : page.items()) {
                LibraryFilter of = f.withYear(y);
                items.add(new LibraryEntry(MenuText.text(String.valueOf(y)), null, null, null,
                        new LibraryObject.Year(y), new LibraryRef.Albums(of, null, null),
                        new LibraryRef.Tracks(of, TrackSort.ALBUMTRACK, null)));
            }
            return new ListPage<>(items, page.total());
        }, count -> List.of(), Optional::empty);
    }

    /** Perl: %mapArtistOrders — the album orders without the artist, for the albums of one artist */
    private static AlbumSort withoutArtist(AlbumSort sort) {
        return switch (sort) {
            case ALBUM, ARTISTALBUM -> AlbumSort.ALBUM;
            case YEARALBUM, YEARARTISTALBUM, ARTFLOW -> AlbumSort.YEARALBUM;
            default -> sort;
        };
    }

    /** Perl: _albums */
    private LibraryList albums(LibraryRef.Albums ref) {
        LibraryFilter f = ref.filter();
        String search = ref.search();

        // Remove artist from sort order if selection includes artist
        AlbumSort sort = ref.sort();
        if (sort != null && f.artistId() != null) sort = withoutArtist(sort);
        boolean picked = sort != null && sort.picks();
        AlbumSort order = sort != null ? sort : f.roles() != null ? AlbumSort.ARTISTALBUM : AlbumSort.ALBUM;

        // aa & SS will get all contributors and IDs in addition to the main contributor
        AlbumList.Filter filter = new AlbumList.Filter(f.trackId(), f.albumId(), search, f.artistId(), f.roles(),
                f.year(), f.genreIds(), null);

        return new LibraryList(null, f, range -> {
            ListPage<AlbumList.Album> page = albumList.page(filter, order, range,
                    AlbumList.details(AlbumList.Detail.ARTIST, AlbumList.Detail.ARTISTS));
            List<BrowseNode> items = new ArrayList<>();
            for (AlbumList.Album a : page.items()) {
                Image image = a.artwork() == null ? null
                        : a.remoteArtwork() ? new Image.Url(a.artwork()) : new Image.Cover(a.artwork());
                // If an artist was not used in the selection criteria, provide the artist names in name2 (with an
                // artist the album answers that artist as its own, Perl: tag S gives the artist_id param back)
                MenuText line2 = null;
                if (f.artistId() == null) {
                    String artists = a.artists() != null
                            ? a.artists().stream().map(Named::name).collect(Collectors.joining(", ")) : a.artistName();
                    if (!isTrue(artists)) artists = a.artistName();
                    if (artists != null) line2 = MenuText.text(artists);
                }
                LibraryFilter of = f.withAlbum(a.id());
                // Perl passes sort:tracknum here, but the album's tracks open through its items action, without a
                // sort, so the default albumtrack applies: what the LMS reports when a track of the album plays
                LibraryRef.Tracks tracks = new LibraryRef.Tracks(of, TrackSort.ALBUMTRACK, null);
                items.add(new LibraryEntry(MenuText.text(a.title()), line2, image, a.textKey(),
                        new LibraryObject.Album(a.id(), a.title(), a.year(), a.artistName()), tracks, tracks));
            }
            return new ListPage<>(items, page.total());
        }, count -> {
            if (!f.isEmpty() && !picked) {
                LibraryRef.Tracks tracks = new LibraryRef.Tracks(f, TrackSort.ALBUMTRACK, null);
                return List.of(new LibraryEntry(MenuText.token("ALL_SONGS"), null, ALBUMS_ICON, null,
                        new LibraryObject.AllSongs(), tracks, tracks));
            } else if (isTrue(search)) {
                return List.of(allSongsFound(ref, search, count, SearchField.ALBUM, ALBUMS_ICON));
            }
            return List.of();
        }, () -> picked ? Optional.empty() : albumList.index(filter, order));
    }

    /** Perl: _tracks */
    private LibraryList tracks(LibraryRef.Tracks ref) {
        LibraryFilter f = ref.filter();
        TrackSearch search = ref.search();

        // Sanity check
        if (search == null && f.isEmpty()) {
            return LibraryList.of(MenuText.text("Invalid request: no search term or album/artist/genre tags"), f,
                    List.of());
        }

        boolean addAlbumToName2 = f.albumId() == null;
        boolean addArtistToName2 = addAlbumToName2 && f.artistId() == null;

        TrackList.Filter filter = new TrackList.Filter(search instanceof TrackSearch.Words w ? w.words() : null,
                f.albumId(), f.year(), f.genreIds(), f.artistId(), f.trackId(), f.roles(), null,
                search instanceof TrackSearch.Patterns p ? searchOn(p) : null);

        return new LibraryList(null, f, range -> {
            ListPage<TrackList.Track> page = trackList.page(filter, ref.sort() != null ? ref.sort() : TrackSort.TITLE,
                    range, TRACK_DETAILS);
            int position = range.index() != null ? range.index().intValue() : 0;
            List<BrowseNode> items = new ArrayList<>();
            for (TrackList.Track t : page.items()) {
                TrackTagRow r = t.row();
                String name2 = null;
                if (addArtistToName2) name2 = trackArtist(t);
                if (addAlbumToName2 && isTrue(r.albumTitle())) {
                    name2 = (isTrue(name2) ? name2 + " - " : name2 != null ? name2 : "") + r.albumTitle();
                }
                Image image = isTrue(name2) && isTrue(r.coverid()) ? new Image.Cover(r.coverid()) : null;
                items.add(new TrackEntry(MenuText.text(r.title()), isTrue(name2) ? MenuText.text(name2) : null, image,
                        r.id(), r.url(), position++, null, true));
            }
            return new ListPage<>(items, page.total());
        }, count -> search instanceof TrackSearch.Words w && isTrue(w.words())
                ? List.of(allSongsFound(ref, w.words(), count, SearchField.TITLE, ALBUMS_ICON)) : List.of(),
                Optional::empty);
    }

    /** The patterns of an "All Songs" of a search as the search of the track list */
    private static TrackList.PatternSearch searchOn(TrackSearch.Patterns p) {
        return new TrackList.PatternSearch(switch (p.field()) {
            case TITLE -> TrackList.SearchField.TITLE;
            case ARTIST -> TrackList.SearchField.ARTIST;
            case ALBUM -> TrackList.SearchField.ALBUM;
        }, p.patterns());
    }

    /**
     * The artist a track list shows (Perl: _tracks, bug 17340 — the track artist has precedence over the artist; a
     * track without ARTIST or TRACKARTIST tag shows the album artist or band that is its artist). The artist of the
     * list answer is that of the ARTIST role, else the joined artist; a track artist is implied when the artist is not
     * the album artist (Perl: _songDataFromHash, tag A).
     */
    private static String trackArtist(TrackList.Track t) {
        Map<ContributorRole, List<Named>> byRole = t.artists();
        String artist = names(byRole.get(ContributorRole.ARTIST));
        if (artist == null) artist = t.row().contributorName();
        String trackArtist = names(byRole.get(ContributorRole.TRACKARTIST));
        String artistRole = names(byRole.get(ContributorRole.ARTIST));
        String albumArtist = names(byRole.get(ContributorRole.ALBUMARTIST));
        if (isTrue(artistRole) && isTrue(albumArtist) && !artistRole.equals(albumArtist) && !isTrue(trackArtist)) {
            trackArtist = artistRole;
        }

        if (isTrue(trackArtist)) return trackArtist;
        if (byRole.get(ContributorRole.ARTIST) == null) {
            // Unlike Perl (a regex on the joined ids, so 12 also matched 2): the same id
            Long artistId = t.row().contributorId();
            for (ContributorRole role : List.of(ContributorRole.ALBUMARTIST, ContributorRole.BAND)) {
                List<Named> ofRole = byRole.get(role);
                if (ofRole != null && artistId != null && ofRole.stream().anyMatch(a -> a.id() == artistId)) {
                    artist = names(ofRole);
                }
            }
        }
        return artist;
    }

    private static String names(List<Named> artists) {
        return artists == null ? null : artists.stream().map(Named::name).collect(Collectors.joining(", "));
    }

    /** Perl: _bmf — the content of a music folder */
    private LibraryList folder(LibraryRef.Folder ref) {
        Long folderId = ref.filter().folderId();
        return new LibraryList(null, ref.filter(), range -> {
            ListPage<MusicFolders.Entry> page = musicFolders.page(MusicFolders.Query.of(folderId), range);
            List<BrowseNode> items = new ArrayList<>();
            for (MusicFolders.Entry e : page.items()) {
                MenuText name = MenuText.text(e.name());
                items.add(switch (e.kind()) {
                    case FOLDER -> {
                        LibraryRef.Folder sub = new LibraryRef.Folder(LibraryFilter.NONE.withFolder(e.id()));
                        yield new LibraryEntry(name, null, null, e.textKey(), new LibraryObject.MusicFolder(e.id()),
                                sub, sub);
                    }
                    case TRACK -> new TrackEntry(name, null, isTrue(e.coverId()) ? new Image.Cover(e.coverId())
                            : null, e.id(), e.url(), null, e.textKey(), false);
                    case PLAYLIST -> {
                        if (mediaUrls.isCUE(e.url())) {
                            LibraryRef.PlaylistTracks tracks = new LibraryRef.PlaylistTracks(
                                    LibraryFilter.NONE.withPlaylist(e.id()), true);
                            yield new LibraryEntry(name, null, null, e.textKey(),
                                    new LibraryObject.Playlist(e.id(), e.name(), e.url(), false, true), tracks, tracks);
                        }
                        // Playlists in BMF folders should be returned as volatile as they will most
                        // likely have not been scanned and therefore not useful for browse.
                        yield new TrackEntry(name, null, null, e.id(), e.url().replaceFirst("^file", "tmp"), null,
                                e.textKey(), false);
                    }
                    case MEDIA, UNKNOWN -> new BrowseNode.FolderFile(name, e.textKey());
                });
            }
            return new ListPage<>(items, page.total());
        }, count -> List.of(), Optional::empty);
    }

    /** Perl: _playlists */
    private LibraryList playlists(LibraryRef.Playlists ref) {
        LibraryFilter f = ref.filter();
        return new LibraryList(null, f, range -> {
            ListPage<PlaylistList.Playlist> page = playlistList.page(ref.search(), range);
            List<BrowseNode> items = new ArrayList<>();
            for (PlaylistList.Playlist p : page.items()) {
                LibraryRef.PlaylistTracks tracks = new LibraryRef.PlaylistTracks(f.withPlaylist(p.id()), false);
                items.add(new LibraryEntry(MenuText.text(p.title()), null, null, p.textKey(),
                        new LibraryObject.Playlist(p.id(), p.title(), p.url(), p.remote(), false), tracks, tracks));
            }
            return new ListPage<>(items, page.total());
        }, count -> List.of(), Optional::empty);
    }

    /** Perl: _playlistTracks — the tracks of a saved playlist that are in the library */
    private LibraryList playlistTracks(LibraryRef.PlaylistTracks ref) {
        LibraryFilter f = ref.filter();
        return new LibraryList(null, f, range -> {
            Track playlist = f.playlistId() != null ? playlistService.find(f.playlistId()).orElse(null) : null;
            if (playlist == null) return new ListPage<>(List.of(), 0);
            List<LibraryItem> entries = playlistService.tracks(playlist);
            int count = entries.size();
            // Perl: if ($valid || $start == $end) — an invalid range is the first track
            List<LibraryItem> slice = range.valid(count) ? entries.subList(range.first(), range.last(count) + 1)
                    : entries.subList(0, Math.min(1, count));
            List<Long> ids = slice.stream().filter(Track.class::isInstance).map(o -> ((Track) o).getId()).toList();
            Map<Long, TrackList.Track> data = new HashMap<>();
            if (!ids.isEmpty()) {
                trackList.all(TrackList.Filter.of(ids), null, PLAYLIST_TRACK_DETAILS)
                        .forEach(t -> data.put(t.row().id(), t));
            }

            int position = range.index() != null ? range.index().intValue() : 0;
            List<BrowseNode> items = new ArrayList<>();
            for (LibraryItem o : slice) {
                // Perl: play_index counts every entry, it is the index in the play queue the playlist becomes
                int index = position++;
                if (o instanceof Track track) {
                    TrackList.Track t = data.get(track.getId());
                    if (t == null) continue;
                    TrackTagRow r = t.row();
                    String name2 = nonNull(r.contributorName()) + " - " + nonNull(r.albumTitle());
                    Image image = isTrue(r.coverid()) && !(Boolean.TRUE.equals(r.remote()))
                            ? new Image.Cover(r.coverid()) : null;
                    items.add(new TrackEntry(MenuText.text(r.title()), MenuText.text(name2), image, r.id(), r.url(),
                            index, null, true));
                } else if (o instanceof RemoteTrack remote) {
                    String title = remote.title() != null && !remote.title().isEmpty() ? remote.title() : remote.url();
                    Image image = remote.getImage() != null && !remote.getImage().isEmpty()
                            ? (remote.getImage().startsWith("http") ? new Image.Url(remote.getImage())
                                    : new Image.Icon(remote.getImage()))
                            : null;
                    items.add(new TrackEntry(MenuText.text(title), null, image, remote.getId(), remote.url(),
                            index, null, true));
                }
            }
            return new ListPage<>(items, count);
        }, count -> List.of(), Optional::empty);
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }

    private static boolean isTrue(String value) {
        return value != null && !value.isEmpty() && !value.equals("0");
    }

    /** Perl: _search, searchItems */
    private LibraryList search(LibraryRef.Search ref) {
        return LibraryList.of(MenuText.token("SEARCH"), ref.filter(), searches());
    }

    /** Perl: searchItems($client) — the searches of the library: artists, albums, songs, playlists */
    public static List<BrowseNode> searches() {
        LibraryFilter none = LibraryFilter.NONE;
        return List.of(
                new LibrarySearch(MenuText.token("BROWSE_BY_ARTIST"), SEARCH_ICON, new LibraryRef.Artists(none, null),
                        "ARTISTS"),
                new LibrarySearch(MenuText.token("BROWSE_BY_ALBUM"), SEARCH_ICON, new LibraryRef.Albums(none, null, null),
                        "ALBUMS"),
                new LibrarySearch(MenuText.token("BROWSE_BY_SONG"), SEARCH_ICON, new LibraryRef.Tracks(none, null, null),
                        "SONGS"),
                new LibrarySearch(MenuText.token("PLAYLISTS"), SEARCH_ICON, new LibraryRef.Playlists(none, null),
                        "PLAYLISTS"));
    }
}
