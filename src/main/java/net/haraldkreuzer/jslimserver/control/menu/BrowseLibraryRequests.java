package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritesMenu;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.menu.search.GlobalSearch;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.control.dispatch.BrowseFilterCodec;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;
import net.haraldkreuzer.jslimserver.control.dispatch.PlaylistPopups;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestCommands;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestNotifier;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import net.haraldkreuzer.jslimserver.control.menu.BrowseTreeNavigator.Level;
import net.haraldkreuzer.jslimserver.control.menu.BrowseTreeNavigator.Traversal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils.isTrue;

/**
 * Entry point for LMS browse feeds: {@code browselibrary items|playlist}, {@code globalsearch items|playlist},
 * {@code favorites items|playlist}, and plugin feeds (Perl: Slim::Menu::BrowseLibrary, GlobalSearch, Favorites,
 * OPMLBased). Parameter decoding lives in {@link BrowseFilterCodec}, tree traversal in {@link BrowseTreeNavigator},
 * item mapping in {@link BrowseJiveAdapter}, and rendering in {@link JiveMenuRenderer}.
 */
@Component
public class BrowseLibraryRequests implements CommandRegistrar {

    private static final Logger log = LoggerFactory.getLogger(BrowseLibraryRequests.class);

    static final String QUERY = "browselibrary";
    static final String GLOBAL_SEARCH = "globalsearch";
    static final String FAVORITES = "favorites";

    private static final Pattern ITEM_ID_SEARCH = Pattern.compile("_([^.]+)");
    private static final Pattern PLAYLIST_METHOD = Pattern.compile("^(add|addall|play|playall|insert|load)$",
            Pattern.CASE_INSENSITIVE);

    private final BrowseTreeNavigator navigator;
    private final JiveSupport jive;
    private final RequestNotifier notifier;
    private final JiveHomeMenu homeMenu;
    private final JiveMenuRenderer renderer;
    private final GlobalSearch globalSearch;
    private final FavoritesMenu favoritesMenu;
    private final LibraryPlays plays;
    private final RequestCommands commands;
    private final PlaylistPopups popups;
    private final PlayerMailboxes mailboxes;
    private final MenuFeeds menuFeeds;

    public BrowseLibraryRequests(BrowseTreeNavigator navigator, JiveSupport jive, RequestNotifier notifier,
                                 JiveHomeMenu homeMenu, JiveMenuRenderer renderer, GlobalSearch globalSearch,
                                 FavoritesMenu favoritesMenu, LibraryPlays plays, RequestCommands commands,
                                 PlaylistPopups popups, PlayerMailboxes mailboxes, MenuFeeds menuFeeds) {
        this.navigator = navigator;
        this.jive = jive;
        this.notifier = notifier;
        this.homeMenu = homeMenu;
        this.renderer = renderer;
        this.globalSearch = globalSearch;
        this.favoritesMenu = favoritesMenu;
        this.plays = plays;
        this.commands = commands;
        this.popups = popups;
        this.mailboxes = mailboxes;
        this.menuFeeds = menuFeeds;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of(FAVORITES, "items", "_index", "_quantity"), 0, 1, 1, this::favorites);
        registry.addDispatch(List.of(FAVORITES, "playlist", "_method"), 1, 1, 1, this::favorites);
        registry.addDispatch(List.of(QUERY, "items", "_index", "_quantity"), 0, 1, 1, this::cliQuery);
        registry.addDispatch(List.of(QUERY, "playlist", "_method"), 1, 1, 1, this::cliQuery);
        registry.addDispatch(List.of(GLOBAL_SEARCH, "items", "_index", "_quantity"), 1, 1, 1, this::globalSearch);
        registry.addDispatch(List.of(GLOBAL_SEARCH, "playlist", "_method"), 1, 1, 1, this::globalSearch);
        // Perl: OPMLBased initCLI — the feed of each menu. Both items and playlist run off the player's mailbox so
        // resolving lazy feeds (network I/O) never blocks the player; playlistCmd enters the mailbox only when
        // mutating the queue.
        if (menuFeeds != null) {
            for (MenuFeed feed : menuFeeds.in(MenuFeed.Node.HOME)) {
                registry.addDispatch(List.of(feed.tag(), "items", "_index", "_quantity"), 0, 1, 1,
                        request -> feed(feed, request));
                registry.addDispatch(List.of(feed.tag(), "playlist", "_method"), 0, 1, 1,
                        request -> feed(feed, request));
            }
        }
    }

    /** Perl: BrowseLibrary cliQuery — XMLBrowser cliQuery with the feed _topLevel */
    public void cliQuery(Request request) {
        if (request.isNotQuery(List.of(List.of(QUERY), List.of("items", "playlist")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        request.setStatus(RequestStatus.PROCESSING);
        boolean isPlayCommand = jive.prepare(request, QUERY);

        // Perl: XMLBrowser passes the album order of Jive (jivealbumsort) to the feeds of a menu
        AlbumSort orderBy = isTrue(request.getParam("menu")) ? jive.jiveAlbumSort() : null;

        Map<String, Object> params = request.getParamsCopy();
        LibraryRef ref = BrowseFilterCodec.ref(params, orderBy);
        if (ref == null) {
            log.error("No feed method for mode: {}", params.get("mode"));
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        Level top = navigator.libraryTopLevel(request, ref, params, navigator.topLevelWindow(request, isPlayCommand));
        done(request, top);
    }

    /**
     * Perl: Slim::Menu::GlobalSearch cliQuery — [globalsearch items _index _quantity] and [globalsearch playlist
     * _method]: the menu of the search of the words (search, else the item_id "sid_words.…"), as a feed that is already
     * data (XMLBrowser cliQuery with a hash)
     */
    public void globalSearch(Request request) {
        if (request.isNotQuery(List.of(List.of(GLOBAL_SEARCH), List.of("items", "playlist")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        request.setStatus(RequestStatus.PROCESSING);
        jive.prepare(request, GLOBAL_SEARCH);

        String search = isTrue(request.getParam("search")) ? request.getParam("search") : "";
        String itemId = request.getParam("item_id");
        if (search.isEmpty() && isTrue(itemId)) {
            Matcher m = ITEM_ID_SEARCH.matcher(itemId);
            search = m.find() ? m.group(1) : null;
        }
        search = FileUrls.unescape(search);

        BrowseNode.Folder menu = globalSearch.menu(BrowseTreeNavigator.context(request), search);
        done(request, navigator.menuTopLevel(menu, request));
    }

    /**
     * Perl: Slim::Plugin::Favorites::Plugin cliBrowse — [favorites items _index _quantity] and [favorites playlist
     * _method]: the favorites as a feed that is already data, with search only the entries that have the words
     */
    public void favorites(Request request) {
        if (request.isNotQuery(List.of(List.of(FAVORITES), List.of("items", "playlist")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        request.setStatus(RequestStatus.PROCESSING);
        jive.prepare(request, FAVORITES);

        // Perl: xmlbrowser($request->getParam('menu') ? undef : 1) — only a menu opens the favorites of the library
        BrowseNode.Folder menu = favoritesMenu.menu(request.getParam("search"), isTrue(request.getParam("menu")));
        done(request, navigator.menuTopLevel(menu, request));
    }

    /**
     * Perl: XMLBrowser cliQuery for the feed of a plugin (OPMLBased: {@code <tag> items|playlist}) — its folders, the
     * entries read when they are opened (Lazy), its search and its audio entries, which play their URL.
     */
    public void feed(MenuFeed feed, Request request) {
        String tag = feed.tag();
        if (request.isNotQuery(List.of(List.of(tag), List.of("items", "playlist")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        request.setStatus(RequestStatus.PROCESSING);
        jive.prepare(request, tag);

        BrowseNode.Folder menu = feed.browse(BrowseTreeNavigator.context(request));
        done(request, navigator.menuTopLevel(menu, request));
    }

    /** Perl: XMLBrowser _cliQuery_done for the feed of the top level */
    private void done(Request request, Level top) {
        Player client = request.getPlayer();
        String interim = request.getParam("xmlBrowseInterimCM");

        String query = request.getRequest(0);
        boolean isItemQuery = false, isPlaylistCmd = false;
        if (request.isQuery(List.of(List.of(query), List.of("playlist")))) {
            isPlaylistCmd = true;
        } else if (request.isQuery(List.of(List.of(query), List.of("items")))) {
            if (isTrue(request.getParam("touchToPlay")) && !isTrue(interim)) isPlaylistCmd = true;
            else isItemQuery = true;
        }

        Object index = isTrue(request.getParams().get("_index")) ? request.getParams().get("_index") : 0;
        Object quantity = isTrue(request.getParams().get("_quantity")) ? request.getParams().get("_quantity") : 0;
        boolean menuMode = request.getParam("menu") != null;

        Traversal result = navigator.traverse(request, top, isItemQuery, isPlaylistCmd, index, quantity);
        if (result.leafItem() != null) {
            renderer.drawLeaf(request, result.leafItem(), menuMode, request.getParam("item_id"), index, quantity);
            request.setStatus(RequestStatus.DONE);
            return;
        }

        if (isPlaylistCmd) {
            playlistCmd(request, result.level(), client);
            if (request.isStatusError()) return;
        } else if (isItemQuery) {
            renderer.draw(request, BrowseTreeNavigator.feed(top, result.level()), menuMode, index, quantity,
                    result.crumbIndex());
            if (menuMode) rememberSearch(request, top, result.level(), result.search());
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: _cliQuery_done — cache SBC queries for the "Recent Search" menu: a search with words that is to be
     * remembered (the request or the level asks for it); a slideshow answers only the images
     */
    private void rememberSearch(Request request, Level top, Level subFeed, String search) {
        if (search == null || search.isEmpty() || isTrue(request.getParam("slideshow"))) return;
        if (!isTrue(request.getParam("cachesearch")) && !isTrue(subFeed.cachesearch)) return;
        String query = request.getRequest(0);
        String kind = subFeed.cachesearch;
        Map<String, Object> goParams = new LinkedHashMap<>();
        goParams.put("item_id", request.getParam("item_id"));
        goParams.put("menu", query);
        goParams.put("search", search);
        if (top.query != null) goParams.putAll(top.query);
        Map<String, Object> cached = new LinkedHashMap<>();
        cached.put("text", search);
        cached.put("actions", Map.of("go", Map.of("player", 0, "cmd", List.of(query, "items"), "params", goParams)));
        homeMenu.cacheSearch(request, kind, search, subFeed.ref, cached);
    }

    /** Perl: _cliQuery_done, the $isPlaylistCmd branch */
    private void playlistCmd(Request request, Level subFeed, Player client) {
        String method = request.getParam("_method");
        Object playIndex = request.getParams().get("playIndex");
        List<JiveItem> items = subFeed.items;
        JiveItem single = subFeed.item;

        // playIndex will only be defined if we modified the item-Id earlier, for touchToPlay
        if (isTrue(request.getParam("touchToPlay")) && playIndex != null) {
            int pi = (int) PerlUtils.toNumber(playIndex);
            JiveItem pItem = pi < items.size() ? items.get(pi) : JiveItem.EMPTY;
            if (method != null && method.matches("^(add|play)$") && pItem.playall()) {
                method += "all";
            } else {
                single = pItem;
                items = List.of();
            }
        }

        log.info("Play an item ({}).", method);

        if (client != null && method != null && PLAYLIST_METHOD.matcher(method).find()) {
            String playMethod = method;
            JiveItem playSingle = single;
            List<JiveItem> playItems = items;
            Runnable action = () -> executePlaylistCmd(request, subFeed, client, playMethod, playSingle, playItems,
                    playIndex);
            if (mailboxes != null) mailboxes.of(client.id()).run(action);
            else action.run();
        } else {
            request.setStatus(RequestStatus.BAD_PARAMS);
        }
    }

    private void executePlaylistCmd(Request request, Level subFeed, Player client, String method,
                                    JiveItem single, List<JiveItem> items, Object playIndex) {
        // single item
        if (single != null && single.url() != null && "audio".equals(single.type())
                && (single.name() != null || single.title() != null) && !method.contains("all")) {
            log.info("{} {}", method, single.url());
            String title = single.name() != null ? single.name() : single.title();
            String url = single.url();
            plays.ofItem(new LibraryPlays.Choice(single.source(), title))
                    .ifPresent(change -> playItem(client, method, url, title, change));
        } else if (single != null && single.source() instanceof BrowseNode.UrlEntry u && u.kind() == UrlKind.PLAYLIST
                && !method.contains("all")) {
            // a playlist of the favorites plays its URL (remote feeds are not read yet)
            log.info("{} {}", method, u.url());
            playItem(client, method, u.url(), single.name(), plays.of(u, single.name()));
        } else {
            // play all streams of an item (or one stream if pref is unset)
            List<LibraryPlays.Choice> choices = new ArrayList<>();
            List<String> urls = new ArrayList<>();
            Integer pIndex = playIndex != null ? (int) PerlUtils.toNumber(playIndex) : null;
            for (JiveItem item : items) {
                String url = "audio".equals(item.type()) && isTrue(item.url()) ? item.url() : null;
                // Don't add non-audio items; in touch-to-play, only add items with the playall attribute
                if (url == null || (pIndex != null && !item.playall())) {
                    if (pIndex != null && pIndex >= urls.size()) pIndex--;
                    continue;
                }
                urls.add(url);
                choices.add(new LibraryPlays.Choice(item.source(), item.name() != null ? item.name() : item.title()));
            }

            if (!urls.isEmpty()) {
                // Perl: the cover of the streams — $subFeed->{cover} || {image} || {icon} || $request->getParam('icon')
                JiveItem list = subFeed.item;
                String image = list != null && isTrue(list.image()) ? list.image() : null;
                String icon = request.getParam("icon");
                String listImage = image != null ? image
                        : list != null && isTrue(list.icon()) ? list.icon() : icon;
                playAll(client, method, urls, choices, pIndex, listImage);

                // if we're adding or inserting, show a showBriefly — Perl: {image} || {cover} || the icon parameter
                if (method.contains("add") || method.equals("insert")) {
                    String title = list == null ? subFeed.title
                            : list.name() != null ? list.name() : list.title();
                    popups.addingToPlaylist(client, method, title, image != null ? image : icon);
                }
            } else {
                log.info("No valid URL found for: {}", subFeed.title);
            }
        }
    }

    /**
     * Perl: $client->execute(['playlist', $method, $url]) — playlistXitemCommand with what the core plays for the
     * entry: the popups of add and insert of a stream, the command, and the notifications of the request (without the
     * title, as Perl gives it by setRemoteMetadata), of the jump and of load_done
     */
    private void playItem(Player client, String method, String url, String title, LibraryPlays.QueueChange change) {
        Placement placement = placement(method);
        if (placement == Placement.END) popups.addingStream(client, url, title);
        commands.executeAnnounced(client, change.command(placement));
        if (placement == Placement.NEXT) popups.insertingStream(client, url, title);

        // the parameters of the dispatch entry: playlist play _item _title _fadein, add|insert _item _title, load _item
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_item", url);
        if (!method.equals("load")) params.put("_title", null);
        if (method.equals("play")) params.put("_fadein", null);
        notifier.notify(client, Operation.of("playlist", method, false), params);
        if (placement == Placement.PLAY) notifier.notify(client, Operation.of("playlist", "jump", false), null);
        notifier.notify(client, Operation.of("playlist", "load_done", false), null);
    }

    /**
     * Perl: $client->execute(['playlist', $cmd, 'listref', \@urls, undef, $playIndex]) — playlistXtracksCommand with
     * what the core plays for the entries: the command, and the notifications of the request (with its index), of the
     * jump of a load and of load_done after an insert
     */
    private void playAll(Player client, String method, List<String> urls, List<LibraryPlays.Choice> choices,
                         Integer playIndex, String listImage) {
        Placement placement = placement(method);
        String cmd = switch (placement) {
            case PLAY -> "loadtracks";
            case END -> "addtracks";
            case NEXT -> "inserttracks";
        };
        Integer start = placement == Placement.PLAY ? playIndex : null;
        Playback playback = client.playback().orElse(null);
        int firstAdded = placement == Placement.PLAY || playback == null ? 0 : playback.count();

        commands.executeAnnounced(client, plays.ofAll(choices, start, listImage).command(placement));

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_what", "listref");
        params.put("_listref", urls);
        params.put("_fadein", null);
        params.put("_index", start);
        Map<String, Object> results = new LinkedHashMap<>();
        // Perl: index — the first new entry (does not mean much if shuffled); after an insert the one after the streaming
        results.put("index", placement == Placement.NEXT && playback != null
                ? playback.streamingSongIndex() + 1 : firstAdded);
        notifier.notify(client, Operation.of("playlist", cmd, false), params, results);
        if (placement == Placement.PLAY) notifier.notify(client, Operation.of("playlist", "jump", false), null);
        if (placement == Placement.NEXT) notifier.notify(client, Operation.of("playlist", "load_done", false), null);
    }

    /** Perl: the methods of a playlist command — play, load, playall play; add, addall add at the end; insert next */
    private static Placement placement(String method) {
        if (method.matches("(?i).*(play|load).*")) return Placement.PLAY;
        if (method.contains("add")) return Placement.END;
        return Placement.NEXT;
    }
}
