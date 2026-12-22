package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.TrackSearch;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibrarySearch;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryFavorite;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryList;
import net.haraldkreuzer.jslimserver.control.dispatch.BrowseFilterCodec;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.menu.JiveItem.Values;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Action;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Variable;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static net.haraldkreuzer.jslimserver.control.menu.JiveSupport.map;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.ADD;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.ADDALL;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.INFO;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.INSERT;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.ITEMS;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.PLAY;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.PLAYALL;

/**
 * Maps core {@link MenuItem} entries and {@link LibraryList} definitions into the {@link JiveItem} and
 * {@link MenuActions} structures consumed by {@link JiveMenuRenderer}.
 */
@Component
class BrowseJiveAdapter {

    private final MenuTexts menuTexts;
    private final Translations translations;

    BrowseJiveAdapter(MenuTexts menuTexts, Translations translations) {
        this.menuTexts = menuTexts;
        this.translations = translations;
    }

    /** Perl: _generic — placeholder item when a paged library list is empty */
    JiveItem emptyItem() {
        return JiveItem.emptyTitled(translations.text("EMPTY"));
    }

    /** Perl: the items of the feeds of BrowseLibrary */
    JiveItem item(LibraryRef list, BrowseNode entry, Request request) {
        TextForm form = request.textForm();
        return switch (entry) {
            case LibraryEntry e -> libraryItem(list, e, form);
            case TrackEntry t -> trackItem(list, t, form);
            // Perl: a search item asks for the words; one of the global search has them (type link, searchParam)
            case LibrarySearch s -> JiveItem.browse(s, menuTexts.render(s.title(), form))
                    .type(s.words() != null ? "link" : "search")
                    .icon(imagePath(s.image())).feed().cachesearch(s.recent()).list(list).searchParam(s.words()).build();
            // Perl: the providers of the global search — an item with items (My Music: type opml); a folder of the
            // favorites has no type (Slim::Formats::XML _parseOPMLOutline) and the favorites icon
            case BrowseNode.Folder f -> JiveItem.browse(f, menuTexts.render(f.title(), form))
                    .type(BrowseLibraryRequests.FAVORITES.equals(request.getRequest(0)) ? null : "opml")
                    .icon(imagePath(f.image())).list(list).children(f.items()).build();
            case BrowseNode.UrlEntry u -> urlItem(u, form);
            // a plugin's feed: a link read when opened (Perl: url a code ref), a search (Perl: type search)
            case BrowseNode.Lazy l -> JiveItem.browse(l, menuTexts.render(l.title(), form))
                    .type("link").icon(imagePath(l.image())).feed().list(list).build();
            case BrowseNode.Search q -> JiveItem.browse(q, menuTexts.render(q.title(), form))
                    .type("search").icon(imagePath(q.image())).feed().list(list).build();
            case BrowseNode.Text t -> JiveItem.browse(t, menuTexts.render(t.title(), form))
                    .type("text").list(list).build();
            case BrowseNode.FolderFile f -> JiveItem.browse(f, menuTexts.render(f.title(), form))
                    .type("text").textkey(f.sortKey()).list(list).build();
        };
    }

    /** Perl: the feed actions of the list (the actions of _artists, _albums …), null: none (_bmf, _search) */
    MenuActions actions(LibraryRef ref, LibraryList list) {
        // Perl: a feed without _generic (the search, an invalid request) has no actions
        if (ref == null || !list.paged()) return null;
        Map<String, Object> p = BrowseFilterCodec.params(list.scope());
        return switch (ref) {
            case LibraryRef.Artists a -> enqueueAll(MenuActions.all(new Variable("artist_id", "id"))
                    .with(INFO, Action.of(List.of("artistinfo", "items"), Map.of()))
                    .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                            withFirst("mode", "albums", p))), p).build();
            case LibraryRef.Genres g -> enqueueAll(MenuActions.all(new Variable("genre_id", "id"))
                    .with(INFO, Action.of(List.of("genreinfo", "items"), Map.of()))
                    .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                            withFirst("mode", "artists", p))), p).build();
            case LibraryRef.Years y -> enqueueAll(MenuActions.all(new Variable("year", "name"))
                    .with(INFO, Action.of(List.of("yearinfo", "items"), Map.of()))
                    .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                            withFirst("mode", "albums", p))), p).build();
            case LibraryRef.Albums a -> enqueueAll(MenuActions.all(new Variable("album_id", "id"))
                    .with(INFO, Action.of(List.of("albuminfo", "items"), p))
                    .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                            withFirst("mode", "tracks", p))), p).build();
            case LibraryRef.Tracks t -> {
                // Perl: items opens the track info too
                Action info = Action.of(List.of("trackinfo", "items"), p);
                MenuActions.Builder actions = enqueue(MenuActions.all(new Variable("track_id", "id"))
                        .with(INFO, info).with(ITEMS, info), Map.of());
                if (t.search() instanceof TrackSearch.Words) {
                    // Perl: addall => undef
                    yield actions.with(PLAYALL, playlistcontrol("load", Map.of())).build();
                }
                // Perl: also for the "All Songs" of a search (search:sql=…), which has no searchTags
                Map<String, Object> withSort = new LinkedHashMap<>(p);
                if (t.sort() != null) withSort.put("sort", BrowseFilterCodec.spell(t.sort()));
                yield actions
                        .with(PLAYALL, playlistcontrol("load", withSort).taking(new Variable("play_index", "play_index")))
                        .with(ADDALL, playlistcontrol("add", withSort).taking()).build();
            }
            case LibraryRef.Playlists pl -> enqueueAll(MenuActions.all(
                            new Variable("playlist_id", "id"), new Variable("noEdit", "remote"))
                    .with(INFO, Action.of(List.of("playlistinfo", "items"), Map.of()))
                    .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                            withFirst("mode", "playlistTracks", p))),
                    Map.of()).build();
            case LibraryRef.PlaylistTracks pt -> {
                Action info = Action.of(List.of("trackinfo", "items"), Map.of());
                yield enqueue(MenuActions.all(new Variable("track_id", "id"), new Variable("url", "url"))
                        .with(INFO, info).with(ITEMS, info), Map.of())
                        .with(PLAYALL, playlistcontrol("load", p).taking(new Variable("play_index", "play_index")))
                        .with(ADDALL, playlistcontrol("add", p).taking()).build();
            }
            case LibraryRef.Folder f -> null;
            case LibraryRef.Search s -> null;
        };
    }

    /**
     * Perl: an item of an OPML feed (Slim::Formats::XML _parseOPMLOutline — name, url, type, icon): a favorite. One
     * that opens a list of the library is a feed (Perl: _prepareDbItems — url \&_dbItem, play the URL with
     * &libraryTracks.library=-1, which is also what a preset keeps).
     */
    private JiveItem urlItem(BrowseNode.UrlEntry u, TextForm form) {
        String type = switch (u.kind()) {
            case AUDIO -> "audio";
            case PLAYLIST -> "playlist";
            case LINK -> "link";
        };
        if (u.opens() != null) {
            return JiveItem.browse(u, menuTexts.render(u.title(), form))
                    .type(type).icon(imagePath(u.image()))
                    .favoritesUrl(u.url() + "&libraryTracks.library=-1").feed().playlist().build();
        }
        // Perl: the subtext of an outline is its second line
        String name2 = u.info() != null && u.info().line2() != null ? menuTexts.render(u.info().line2(), form) : null;
        return JiveItem.browse(u, menuTexts.render(u.title(), form))
                .name2(name2).type(type).icon(imagePath(u.image())).url(u.url()).build();
    }

    private JiveItem libraryItem(LibraryRef list, LibraryEntry e, TextForm form) {
        String name = menuTexts.render(e.title(), form);
        String name2 = e.line2() != null ? menuTexts.render(e.line2(), form) : null;
        String image = e.image() instanceof Image.Cover c ? "music/" + c.coverId() + "/cover"
                : e.image() instanceof Image.Url u ? u.url() : null;
        String icon = e.image() instanceof Image.Icon i ? i.path() : null;
        String artworkTrackId = e.image() instanceof Image.Cover c ? c.coverId() : null;
        boolean feed = e.opens() != null;
        boolean playlist = e.plays() != null;
        return switch (e.object()) {
            case LibraryObject.Artist a -> JiveItem.browse(e, name).type("playlist").textkey(e.sortKey())
                    .favoritesUrl(LibraryFavorite.url(a, name)).feed().playlist()
                    .values(Values.id(String.valueOf(a.id()))).list(list).build();
            case LibraryObject.Genre g -> JiveItem.browse(e, name).type("playlist").textkey(e.sortKey())
                    .favoritesUrl(LibraryFavorite.url(g, name)).feed().playlist()
                    .values(Values.id(String.valueOf(g.id()))).list(list).build();
            case LibraryObject.Year y -> JiveItem.browse(e, name).type("playlist")
                    .favoritesUrl(LibraryFavorite.url(y, name)).feed().playlist()
                    // Perl: "year:" . $_->{'year'} makes the value a string
                    .values(new Values(null, name, null, null, null)).list(list).build();
            case LibraryObject.Album a -> JiveItem.browse(e, name).name2(name2).type("playlist")
                    .image(image).artworkTrackId(artworkTrackId).textkey(e.sortKey())
                    .favoritesUrl(LibraryFavorite.url(a, name)).feed().playlist()
                    .values(Values.id(String.valueOf(a.id()))).list(list).build();
            case LibraryObject.Playlist p -> {
                // Perl: _bmf — a cue sheet of a folder keeps its numeric id; saved playlists carry remote flag
                Values values = p.cueSheet() ? Values.id(p.id())
                        : new Values(String.valueOf(p.id()), null, null, null, p.remote() ? 1 : 0);
                yield JiveItem.browse(e, name).type("playlist").textkey(e.sortKey())
                        .favoritesUrl(p.url()).feed().playlist().values(values).list(list).build();
            }
            case LibraryObject.MusicFolder f -> {
                String folderId = String.valueOf(f.id());
                MenuActions itemActions = enqueueAll(MenuActions.some()
                        .with(INFO, Action.of(List.of("folderinfo", "items"), map("folder_id", folderId))),
                        map("folder_id", folderId)).build();
                yield JiveItem.browse(e, name).type("playlist").textkey(e.sortKey())
                        .itemActions(itemActions).feed().values(Values.id(folderId)).list(list).build();
            }
            case LibraryObject.AllAlbums all -> {
                // Perl: _artists — the searchTags of the list, with include_online_only_artists:1 where it lists the
                // artists without albums too
                Map<String, Object> p = BrowseFilterCodec.params(e.opens().filter());
                MenuActions itemActions = enqueue(MenuActions.all().with(INFO, Action.NONE)
                        .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                                withFirst("mode", "albums", p))), p).build();
                yield JiveItem.browse(e, name).type("playlist").itemActions(itemActions)
                        .feed().playlist().list(list).build();
            }
            case LibraryObject.AllSongs all -> {
                // Perl: _albums — the actions of the albums of the list
                Map<String, Object> p = BrowseFilterCodec.params(list.filter());
                MenuActions itemActions = enqueueAll(MenuActions.all().with(INFO, Action.NONE)
                        .with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                                withFirst("mode", "tracks", p))), p).build();
                yield JiveItem.browse(e, name).type("playlist").icon(icon).itemActions(itemActions)
                        .feed().playlist().list(list).build();
            }
            case LibraryObject.AllSongsFound found -> {
                LibraryRef.Tracks tracks = (LibraryRef.Tracks) e.plays();
                String sql = BrowseFilterCodec.spell((TrackSearch.Patterns) tracks.search());
                Map<String, Object> p = map("mode", "tracks", "sort", "albumtrack", "menuStyle", "menuStyle:allSongs",
                        "search", sql);
                String mode = switch (found.searched()) {
                    case LibraryRef.Artists a -> "artists";
                    case LibraryRef.Albums a -> "albums";
                    default -> "tracks";
                };
                // Perl: _tracks — no 'items' item as no need to browse into this item
                MenuActions.Builder actions = MenuActions.all()
                        .with(INFO, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"),
                                map("mode", mode, "search", found.words(), "item_id", found.found())))
                        .with(PLAY, Action.of(List.of(BrowseLibraryRequests.QUERY, "playlist", "play"), p))
                        .with(ADD, Action.of(List.of(BrowseLibraryRequests.QUERY, "playlist", "add"), p))
                        .with(INSERT, Action.of(List.of(BrowseLibraryRequests.QUERY, "playlist", "insert"), p));
                if (!mode.equals("tracks")) {
                    actions.with(ITEMS, Action.of(List.of(BrowseLibraryRequests.QUERY, "items"), p));
                }
                yield JiveItem.browse(e, name).type("playlist").icon(icon).itemActions(actions.build())
                        .feed(feed).playlist(playlist).list(list).build();
            }
        };
    }

    private JiveItem trackItem(LibraryRef list, TrackEntry t, TextForm form) {
        String name = menuTexts.render(t.title(), form);
        String name2 = t.line2() != null ? menuTexts.render(t.line2(), form) : null;
        String artworkTrackId = t.image() instanceof Image.Cover c ? c.coverId() : null;
        String image = t.image() instanceof Image.Cover c ? "music/" + c.coverId() + "/cover"
                : t.image() instanceof Image.Url u ? u.url() : null;
        Values values = new Values(t.trackId(), null, t.url(), t.listIndex(), null);

        if (list instanceof LibraryRef.Folder) {
            // Perl: _bmf — a track or a volatile playlist file of a folder: its info, its url as favorite
            MenuActions itemActions = MenuActions.some()
                    .with(INFO, Action.of(List.of("trackinfo", "items"), map("track_id", t.trackId()))).build();
            boolean volatileFile = t.url() != null && t.url().startsWith("tmp:");
            return JiveItem.browse(t, name).type("audio").image(image).artworkTrackId(artworkTrackId)
                    .textkey(t.sortKey()).favoritesUrl(volatileFile ? t.url() : null).playall()
                    .itemActions(itemActions).url(t.url()).values(values).list(list).build();
        }
        // Perl: _tracks, _playlistTracks — the title of the track is its title too
        return JiveItem.browse(t, name).name2(name2).title(name).type("audio")
                .image(image).artworkTrackId(artworkTrackId).playall().url(t.url()).values(values).list(list).build();
    }

    /** Perl: the playlistcontrol actions of the feeds — {command => ['playlistcontrol'], fixedParams => {cmd, %params}} */
    private static Action playlistcontrol(String cmd, Map<String, Object> params) {
        return Action.of(List.of("playlistcontrol"), withFirst("cmd", cmd, params));
    }

    /** Perl: play, add and insert by playlistcontrol with the params */
    private static MenuActions.Builder enqueue(MenuActions.Builder actions, Map<String, Object> params) {
        return actions.with(PLAY, playlistcontrol("load", params)).with(ADD, playlistcontrol("add", params))
                .with(INSERT, playlistcontrol("insert", params));
    }

    /** Perl: play, add and insert by playlistcontrol with the params; playall is play, addall is add */
    private static MenuActions.Builder enqueueAll(MenuActions.Builder actions, Map<String, Object> params) {
        return enqueue(actions, params).with(PLAYALL, playlistcontrol("load", params))
                .with(ADDALL, playlistcontrol("add", params));
    }

    private static Map<String, Object> withFirst(String key, Object value, Map<String, Object> params) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, value);
        m.putAll(params);
        return m;
    }

    private static String imagePath(Image image) {
        return image != null ? image.path() : null;
    }
}
