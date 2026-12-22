package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.library.IndexBar;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibrarySearch;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryList;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.control.dispatch.BrowseFilterCodec;
import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import org.springframework.stereotype.Component;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils.isTrue;

/**
 * Opens top-level browse feeds and traverses {@code item_id} paths across library lists, static folders, lazy feeds,
 * and search nodes (Perl: XMLBrowser feed traversal and {@code _generic} paging).
 */
@Component
class BrowseTreeNavigator {

    private static final Pattern ITEM_INDEX = Pattern.compile("^(\\d+)");
    private static final Pattern SID = Pattern.compile("^[a-f0-9]{8}");
    private static final Pattern SEARCH_IN_INDEX = Pattern.compile("(?:\\d+)?_(.+)");

    private final MyMusic myMusic;
    private final MenuTexts menuTexts;
    private final BrowseJiveAdapter adapter;

    BrowseTreeNavigator(MyMusic myMusic, MenuTexts menuTexts, BrowseJiveAdapter adapter) {
        this.myMusic = myMusic;
        this.menuTexts = menuTexts;
        this.adapter = adapter;
    }

    /**
     * A level of the browse session: a list of the core with its page as feed items (Perl: a feed or an item whose
     * items were fetched), or an item without items.
     */
    static final class Level {
        LibraryRef ref;
        LibraryList list;
        JiveItem item;                 // the item this level is (null at the top)
        String title;
        long offset;
        int total;
        List<JiveItem> items = new ArrayList<>();
        MenuActions actions;           // Perl: the feed actions
        Map<String, Object> query;     // Perl: $feed->{query} (the top level)
        boolean search;                // reached through a search item (Perl: $args->{search})
        String type;                   // Perl: the type of the level's item (search)
        String cachesearch;            // Perl: cachesearch — the kind of search to remember
    }

    record Window(Long index, Long quantity) {}

    record Traversal(Level level, JiveItem leafItem, List<String> crumbIndex, String search) {}

    static MenuContext context(Request request) {
        Player client = request.getPlayer();
        return new MenuContext(client, request.getParam("menu") != null);
    }

    /** The level as the feed Jive draws: the query of the top level gives the params of its base */
    static JiveMenuRenderer.Feed feed(Level top, Level level) {
        return new JiveMenuRenderer.Feed(level.title, level.item, level.items, level.offset, level.total,
                level.actions, top.query);
    }

    /** Determines the requested slice of the top-level feed based on {@code item_id}, {@code _index}, and {@code _quantity}. */
    Window topLevelWindow(Request request, boolean isPlayCommand) {
        String itemId = request.getParam("item_id");
        Object index = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");

        // If we are getting an intermediate level, then we just need the one item
        int levels = 0;
        Long nextIndex = null;
        if (itemId != null && !itemId.isEmpty()) {
            List<String> idx = new ArrayList<>(Arrays.asList(itemId.split("\\.")));
            if (idx.get(0).length() >= 8) idx.removeFirst();   // discard sid
            levels = idx.size();
            if (levels > 0) nextIndex = leadingNumber(idx.get(0));
        }

        if (index != null && isTrue(quantity) && levels == 0 && !isPlayCommand) {
            return pageWindow(index, quantity, request.getParam("feedMode") != null);
        }
        if (levels > 0) {
            return new Window(nextIndex, 1L);
        }
        return new Window(null, null);
    }

    /** Opens a top-level library list and fills its initial page. */
    Level libraryTopLevel(Request request, LibraryRef ref, Map<String, Object> params, Window window) {
        Level top = new Level();
        top.ref = ref;
        top.list = myMusic.open(ref, context(request));
        top.query = BrowseFilterCodec.entryParams(params);
        top.title = top.list.title() != null ? menuTexts.render(top.list.title(), request.textForm())
                : request.getParam("title");
        fillPage(top, new ListPage.Range(window.index(), window.quantity()), isTrue(params.get("wantIndex")), request);
        return top;
    }

    /** Wraps an already-materialized top-level menu (global search, favorites, plugin feeds). */
    Level menuTopLevel(BrowseNode.Folder menu, Request request) {
        Level top = new Level();
        top.title = menuTexts.render(menu.title(), request.textForm());
        for (BrowseNode entry : menu.items()) top.items.add(adapter.item(null, entry, request));
        top.total = top.items.size();
        return top;
    }

    /** Walks the {@code item_id} path starting at {@code top} to the target level or audio leaf. */
    Traversal traverse(Request request, Level top, boolean isItemQuery, boolean isPlaylistCmd,
                       Object index, Object quantity) {
        String search = request.getParam("search");
        String itemId = request.getParam("item_id");

        // Session ID for this browse session
        String sid = null;
        List<String> path = new ArrayList<>();
        if (itemId != null && !itemId.isEmpty()) {
            path.addAll(Arrays.asList(itemId.split("\\.")));
            if (path.get(0).length() >= 8 && SID.matcher(path.get(0)).find()) sid = path.removeFirst();
        } else if (top.items.stream().noneMatch(JiveItem::feed)) {
            // Don't cache if list has coderefs
            sid = SessionIds.create();
        }

        List<String> crumbIndex = new ArrayList<>();
        if (sid != null) crumbIndex.add(sid);
        // Add top-level search to index
        if (search != null && path.isEmpty()) {
            crumbIndex = new ArrayList<>(List.of((sid != null ? sid : "") + "_"
                    + PerlUtils.uriEscapeUtf8(search, "A-Za-z0-9")));
        }

        Level level = top;
        JiveItem leafItem = null;
        int depth = 0;
        for (String node : path) {
            depth++;
            long in = leadingNumber(node);
            int pos = (int) (in - level.offset);
            JiveItem item = pos >= 0 && pos < level.items.size() ? level.items.get(pos) : null;
            crumbIndex.add(node);

            // Add search query to crumb list
            if (item != null && "search".equals(item.type()) && search != null) {
                int last = crumbIndex.size() - 1;
                crumbIndex.set(last, crumbIndex.get(last) + "_" + PerlUtils.uriEscapeUtf8(search, "A-Za-z0-9"));
            }

            if (item != null && item.searchParam() != null) search = item.searchParam();

            if (item == null) {
                // Perl: an empty hash — no items
                Level empty = new Level();
                empty.item = JiveItem.EMPTY;
                level = empty;
                break;
            }

            boolean last = depth == path.size();
            if (item.children() != null) {
                // Perl: an item with items and no url — its items are the next level, nothing to fetch
                level = entriesLevel(item, item.children(), request);
                continue;
            }
            boolean fetchPlaylist = item.playlist() && last && isPlaylistCmd;
            if (!"audio".equals(item.type()) && (item.feed() || fetchPlaylist)) {
                Matcher sm = SEARCH_IN_INDEX.matcher(node);
                if (sm.find()) search = URLDecoder.decode(sm.group(1), StandardCharsets.UTF_8);

                Window subWindow;
                if (isTrue(quantity) && last && !isPlaylistCmd) {
                    subWindow = pageWindow(index, quantity, request.getParam("feedMode") != null);
                } else if (!last) {
                    subWindow = new Window(leadingNumber(path.get(depth)), 1L);
                } else {
                    subWindow = new Window(null, null);
                }
                boolean searching = search != null && ("search".equals(item.type()) || item.searchParam() != null);
                level = open(item, searching ? search : null, fetchPlaylist, subWindow, request);
                continue;
            }

            if (item.feed() || item.playlist()) {
                // Perl: a feed is only fetched for a play command at the last level — otherwise nothing to show
                level = itemLevel(item);
                continue;
            }

            // If the feed is an audio feed, Podcast enclosure or information item, display the info
            if (isItemQuery && "audio".equals(item.type())) {
                leafItem = item;
                break;
            }
            level = itemLevel(item);
        }

        return new Traversal(level, leafItem, crumbIndex, search);
    }

    /** A page of the list of the level as feed items (Perl: _generic, with the index bar extending the page) */
    private void fillPage(Level level, ListPage.Range range, boolean wantIndex, Request request) {
        // Perl: _generic — my $index = $args->{index} || 0 (and the quantity as given, undef for all)
        range = new ListPage.Range(range.index() != null ? range.index() : 0L, range.quantity());

        // Perl: _generic — get the page-bar and update quantity if necessary so that all of the last category is
        // returned (quantity == 1 is special and only used when (re)traversing the tree)
        if (wantIndex && range.quantity() != null && range.quantity() != 0 && range.quantity() != 1) {
            IndexBar bar = level.list.index().orElse(null);
            if (bar != null) {
                long index = range.index() != null ? range.index() : 0;
                long total = bar.keys().stream().mapToLong(IndexBar.Key::count).sum();
                // don't browse beyond the end
                if (total <= index) index = 0;
                long quantity = range.quantity();
                total = 0;
                for (IndexBar.Key key : bar.keys()) {
                    total += key.count();
                    if (total >= index + quantity) {
                        quantity = total - index;
                        break;
                    }
                }
                range = new ListPage.Range(index, quantity);
            }
        }

        ListPage<BrowseNode> page = level.list.page(range);
        // Perl: the offset of a feed of _generic is its index; the other feeds have none
        level.offset = level.list.paged() && range.index() != null ? range.index() : 0;
        level.total = page.total();
        level.actions = adapter.actions(level.ref, level.list);
        for (BrowseNode entry : page.items()) level.items.add(adapter.item(level.ref, entry, request));

        // Perl: _generic — an "Empty" item instead of no items, except for a search
        if (level.items.isEmpty() && !level.search && level.list.paged()) {
            level.items.add(adapter.emptyItem());
            level.total = 1;
        }
    }

    /** What the item opens (or plays, for a play command at the last level) as the next level */
    private Level open(JiveItem item, String search, boolean plays, Window window, Request request) {
        // a plugin's feed: entries read when they are opened, a search with its words (Perl: a code ref url, {QUERY})
        if (item.source() instanceof BrowseNode.Lazy lazy) return entriesLevel(item, lazy.items().get(), request);
        if (item.source() instanceof BrowseNode.Search found) {
            Level level = entriesLevel(item, search != null ? found.results().apply(search) : List.of(), request);
            level.search = search != null;
            return level;
        }
        LibraryRef ref = switch (item.source()) {
            case LibraryEntry e -> plays && e.plays() != null ? e.plays() : e.opens() != null ? e.opens() : e.plays();
            case LibrarySearch s -> search != null ? MyMusic.searched(s.finds(), search) : s.finds();
            case BrowseNode.UrlEntry u -> plays && u.plays() != null ? u.plays() : u.opens();
            default -> null;
        };
        Level level = new Level();
        level.ref = ref;
        level.item = item;
        level.title = item.name() != null && !item.name().isEmpty() ? item.name() : item.title();
        level.search = item.source() instanceof LibrarySearch && search != null;
        level.type = item.type();
        level.cachesearch = item.cachesearch();
        if (ref == null) return level;
        level.list = myMusic.open(ref, context(request));
        fillPage(level, new ListPage.Range(window.index(), window.quantity()), false, request);
        return level;
    }

    private Level entriesLevel(JiveItem item, List<BrowseNode> entries, Request request) {
        Level level = itemLevel(item);
        for (BrowseNode entry : entries) level.items.add(adapter.item(null, entry, request));
        level.total = level.items.size();
        return level;
    }

    private static Level itemLevel(JiveItem item) {
        Level level = new Level();
        level.item = item;
        level.title = item.name() != null && !item.name().isEmpty() ? item.name() : item.title();
        level.type = item.type();
        level.cachesearch = item.cachesearch();
        return level;
    }

    private static Window pageWindow(Object index, Object quantity, boolean feedMode) {
        long idx = (long) PerlUtils.toNumber(index);
        long qty = (long) PerlUtils.toNumber(quantity);
        if (feedMode) return new Window(idx, qty);
        // hack to allow for some CM entries
        long j = Math.min(10, idx);
        return new Window(idx - j, qty + j);
    }

    private static Long leadingNumber(String s) {
        Matcher m = ITEM_INDEX.matcher(s);
        return m.find() ? Long.valueOf(m.group(1)) : 0L;
    }
}
