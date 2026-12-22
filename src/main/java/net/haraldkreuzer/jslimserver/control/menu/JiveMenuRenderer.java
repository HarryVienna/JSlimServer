package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.control.dispatch.ImageProxy;
import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import net.haraldkreuzer.jslimserver.control.menu.JiveItem.Button;
import net.haraldkreuzer.jslimserver.control.menu.JiveItem.Info;
import net.haraldkreuzer.jslimserver.control.menu.JiveItem.JiveActions;
import net.haraldkreuzer.jslimserver.control.menu.JiveItem.JiveCommand;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Action;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name;
import net.haraldkreuzer.jslimserver.control.menu.MenuActions.Variable;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritePath;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.ListScope;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.QueueOp;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Target;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils.isTrue;
import static net.haraldkreuzer.jslimserver.control.menu.JiveSupport.map;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.ADD;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.ADDALL;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.INFO;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.INSERT;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.ITEMS;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.PLAY;
import static net.haraldkreuzer.jslimserver.control.menu.MenuActions.Name.PLAYALL;

/**
 * Renders core info menus and browse feeds into the LMS Jive / CLI wire format (Perl: Slim::Control::XMLBrowser
 * cliQuery): {@code [query items _index _quantity]} with {@code item_id}, {@code menu}, {@code touchToPlay},
 * {@code xmlBrowseInterimCM}, {@code xmlbrowserPlayControl}, and {@code [query playlist _method]}.
 */
@Component
public class JiveMenuRenderer {

    private static final Logger log = LoggerFactory.getLogger(JiveMenuRenderer.class);

    private static final Pattern ITEM_INDEX = Pattern.compile("^(\\d+)");
    private static final Pattern SID = Pattern.compile("^[a-f0-9]{8}");
    private static final Pattern HTTP = Pattern.compile("^https?:");
    private static final Pattern PLAYLIST_METHOD = Pattern.compile("^(add|addall|play|playall|insert|load)$",
            Pattern.CASE_INSENSITIVE);
    /** LMS wire value sent in {@code presetParams.favorites_url} for info-menu browse links (Perl: TrackInfo) */
    private static final String BROWSE_PRESET_URL = "blabla";

    /** Perl: @mapAttributes — the details of an audio item in menu mode */
    private record MapAttribute(String key, List<String> args, BiFunction<Object, List<String>, String> func) {
    }

    private static final BiFunction<Object, List<String>, String> DEFAULT_FUNC =
            (value, args) -> String.format("%s: %s", args.get(0), value);

    private static final List<MapAttribute> MAP_ATTRIBUTES = List.of(
            new MapAttribute("name", List.of("TITLE"), null),
            new MapAttribute("url", List.of("URL"), null),
            new MapAttribute("description", List.of("DESCRIPTION"), null),
            new MapAttribute("bitrate", List.of("BITRATE", "KBPS"),
                    (value, args) -> String.format("%s: %s%s", args.get(0), value, args.get(1))),
            new MapAttribute("duration", List.of("LENGTH"),
                    (value, args) -> String.format("%s: %d:%02d", args.get(0),
                            (long) (PerlUtils.toNumber(value) / 60), (long) PerlUtils.toNumber(value) % 60)),
            new MapAttribute("listeners", List.of("NUMBER_OF_LISTENERS"), null),
            new MapAttribute("current_track", List.of("NOW_PLAYING"), null),
            new MapAttribute("genre", List.of("GENRE"), null),
            new MapAttribute("source", List.of("SOURCE"), null));

    private final JiveSupport jive;
    private final MenuTexts menuTexts;
    private final Translations translations;
    private final Favorites favorites;
    private final LibraryLeaf leaf;

    public JiveMenuRenderer(JiveSupport jive, MenuTexts menuTexts, Translations translations, Favorites favorites,
                            LibraryLeaf leaf) {
        this.favorites = favorites;
        this.leaf = leaf;
        this.translations = translations;
        this.menuTexts = menuTexts;
        this.jive = jive;
    }

    /**
     * Perl: the (sub)feed XMLBrowser draws: its title, the item it is (null at the top), its entries from offset, the
     * total, its actions, the query of the feed (the params of the default base), and any reserved leading wire slots
     * (used when play-queue context omits non-applicable queue actions so subsequent entries keep stable item_ids).
     */
    record Feed(String title, JiveItem item, List<JiveItem> items, long offset, int total, MenuActions actions,
                Map<String, Object> query, int reservedLeadingSlots) {
        Feed(String title, JiveItem item, List<JiveItem> items, long offset, int total, MenuActions actions,
             Map<String, Object> query) {
            this(title, item, items, offset, total, actions, query, 0);
        }
    }

    /** A level of an info menu: its title (null: none) and its entries */
    private record Level(MenuText title, List<DisplayEntry> items) {
    }

    /** Result of building the Jive {@code base} actions block */
    private record BaseConfig(Map<String, Object> base, Map<String, Object> baseActions,
                              Map<String, Object> defaultParams, Map<String, List<Variable>> actionParamsNeeded,
                              boolean feedAllDefined) {
    }

    /** Page cursor after prepending optional interim context-menu items */
    private record PageCursor(Object index, Object quantity, int nextLoopIndex) {
    }

    /** Mutable per-draw state accumulated while rendering items of one response */
    private static final class DrawState {
        int totalCount;
        boolean hasImage;
        String windowStyle;
        boolean presetFavSet;
        boolean allTouchToPlay = true;
        Map<String, Object> window;
        Map<String, Object> baseActions;

        DrawState(int initialCount) {
            this.totalCount = initialCount;
        }
    }

    /** Perl: XMLBrowser cliQuery($query, $feed, $request) for a menu of the core */
    public void render(String query, DisplayEntry.Folder menu, Request request) {
        render(query, menu, request, 0);
    }

    /** Renders a core info menu, optionally reserving leading wire item_id slots for play-queue context stability. */
    public void render(String query, DisplayEntry.Folder menu, Request request, int reservedLeadingSlots) {
        if (request.isNotQuery(List.of(List.of(query), List.of("items", "playlist")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        request.setStatus(RequestStatus.PROCESSING);
        jive.prepare(request, query);

        done(query, menu, request, reservedLeadingSlots);
    }

    /** Perl: _cliQuery_done for a feed that is already data */
    private void done(String query, DisplayEntry.Folder menu, Request request, int reservedLeadingSlots) {
        Player client = request.getPlayer();
        String interim = request.getParam("xmlBrowseInterimCM");

        boolean isPlaylistCmd = false, isItemQuery = false;
        if (request.isQuery(List.of(List.of(query), List.of("playlist")))) {
            isPlaylistCmd = true;
        } else if (request.isQuery(List.of(List.of(query), List.of("items")))) {
            if (isTrue(request.getParam("touchToPlay")) && !isTrue(interim)) isPlaylistCmd = true;
            else isItemQuery = true;
        }

        Object index = isTrue(request.getParams().get("_index")) ? request.getParams().get("_index") : 0;
        Object quantity = isTrue(request.getParams().get("_quantity")) ? request.getParams().get("_quantity") : 0;
        String itemId = request.getParam("item_id");
        boolean menuMode = request.getParam("menu") != null;

        // Session ID for this browse session (Perl: the first node of item_id, or a new one without code refs)
        String sid = null;
        List<String> path = new ArrayList<>();
        if (itemId != null && !itemId.isEmpty()) {
            path.addAll(Arrays.asList(itemId.split("\\.")));
            if (path.get(0).length() >= 8 && SID.matcher(path.get(0)).find()) sid = path.removeFirst();
        } else if (menu.items().stream().noneMatch(DisplayEntry.Lazy.class::isInstance)) {
            sid = SessionIds.create();
        }

        List<String> crumbIndex = new ArrayList<>();
        if (sid != null) crumbIndex.add(sid);

        // descend to the selected item
        Level level = new Level(menu.title(), menu.items());
        for (int depth = 0; depth < path.size(); depth++) {
            String node = path.get(depth);
            Matcher m = ITEM_INDEX.matcher(node);
            int i = m.find() ? Integer.parseInt(m.group(1)) : 0;
            DisplayEntry item = resolveItem(level.items(), i, depth == 0 ? reservedLeadingSlots : 0);
            crumbIndex.add(node);
            if (item instanceof DisplayEntry.Browse) {
                log.error("Asynchronously fetching subfeed for browse entry is not supported");
                request.setStatus(RequestStatus.BAD_DISPATCH);
                return;
            }
            level = levelOf(item);
        }

        if (isPlaylistCmd) {
            playlistCmd(request, level, client);
            if (request.isStatusError()) return;
        } else if (isItemQuery) {
            int levelSlots = path.isEmpty() ? reservedLeadingSlots : 0;
            draw(request, feed(level, request, menuMode, levelSlots), menuMode, index, quantity, crumbIndex);
        }
        request.setStatus(RequestStatus.DONE);
    }

    private static DisplayEntry resolveItem(List<DisplayEntry> items, int wireIdx, int reservedLeadingSlots) {
        if (wireIdx < 0) return null;
        if (reservedLeadingSlots <= 0) {
            return wireIdx < items.size() ? items.get(wireIdx) : null;
        }
        int leadingQueue = 0;
        while (leadingQueue < items.size() && items.get(leadingQueue) instanceof DisplayEntry.QueueEntry) {
            leadingQueue++;
        }
        if (wireIdx < leadingQueue) return items.get(wireIdx);
        if (wireIdx < reservedLeadingSlots) return null;
        int realIdx = leadingQueue + (wireIdx - reservedLeadingSlots);
        return realIdx < items.size() ? items.get(realIdx) : null;
    }

    private static int wireIndex(List<JiveItem> items, int pos, int reservedLeadingSlots) {
        int leadingQueue = 0;
        while (leadingQueue < items.size() && items.get(leadingQueue).source() instanceof DisplayEntry.QueueEntry) {
            leadingQueue++;
        }
        if (pos < leadingQueue) return pos;
        return Math.max(pos, reservedLeadingSlots + (pos - leadingQueue));
    }

    /** What an entry opens: a folder's entries; nothing for an entry that is no folder (Perl: an item without items) */
    private static Level levelOf(DisplayEntry item) {
        return switch (item) {
            case null -> new Level(null, List.of());
            case DisplayEntry.Folder f -> new Level(f.title(), f.items());
            case DisplayEntry.Lazy l -> new Level(l.title(), l.items().get());
            default -> new Level(item.title(), List.of());
        };
    }

    /** A level of the core's menu as the feed Jive draws: its entries with their titles in the client's short form */
    private Feed feed(Level level, Request request, boolean menuMode, int reservedLeadingSlots) {
        TextForm small = request.textForm().inMenuMode(isTrue(request.getParam("menu")));
        String title = level.title() != null ? menuTexts.render(level.title(), small) : null;
        List<JiveItem> items = level.items().stream()
                .map(item -> jiveItem(item, small, menuMode, request.getPlayer())).toList();
        return new Feed(title, null, items, 0, items.size(), null, null, reservedLeadingSlots);
    }

    /**
     * Perl: _cliQuery_done, the $isPlaylistCmd branch. The entries of the menus play through their own actions
     * (playlistcontrol, playlist …); none of them is an audio item or has a play attribute, so the command only
     * checks its parameters (Perl: "No valid URL found").
     */
    private void playlistCmd(Request request, Level level, Player client) {
        String method = request.getParam("_method");
        if (client != null && method != null && PLAYLIST_METHOD.matcher(method).find()) {
            log.info("Play an item ({}): no valid URL found for: {}", method,
                    level.title() != null ? menuTexts.render(level.title(), TextForm.FULL) : "");
        } else {
            request.setStatus(RequestStatus.BAD_PARAMS);
        }
    }

    // =================================================================================================================
    // Core DisplayEntry -> JiveItem mapping (exhaustive over DisplayEntry, zero invalid-type branches)
    // =================================================================================================================

    private JiveItem jiveItem(DisplayEntry item, TextForm form, boolean menuMode, Player client) {
        return switch (item) {
            case DisplayEntry.FavoriteEntry f -> favorite(f, menuTexts.render(f.title(), form), menuMode, client);
            case DisplayEntry.Text t -> textItem(t, menuTexts.render(t.title(), form), null, false);
            case DisplayEntry.Detail d -> textItem(d, menuTexts.render(d.title(), form), d.label(), false);
            case DisplayEntry.LongText t -> textItem(t, menuTexts.render(t.title(), form), t.label(), true);
            case DisplayEntry.FileLocation f -> textItem(f, menuTexts.render(f.title(), form), "LOCATION", false);
            case DisplayEntry.Folder f -> JiveItem.info(f, menuTexts.render(f.title(), form))
                    .info(Info.contextMenu(f.contextMenu())).build();
            case DisplayEntry.Lazy l -> JiveItem.info(l, menuTexts.render(l.title(), form))
                    .info(Info.contextMenu(l.contextMenu())).build();
            case DisplayEntry.Browse b -> JiveItem.info(b, menuTexts.render(b.value(), form))
                    .type("playlist").itemActions(browseActions(b))
                    .info(Info.labelled(b.label(), false)).build();
            case DisplayEntry.Enqueue e -> enqueue(e, menuTexts.render(e.title(), form));
            case DisplayEntry.DeletePlaylist d -> {
                Map<String, Object> params = map("url", d.url(), "playlist_id", d.playlistId(), "title", d.name(),
                        "menu", "track", "menu_all", 1);
                yield JiveItem.info(d, menuTexts.render(d.title(), form)).type("text")
                        .info(Info.withJive(JiveActions.of(
                                new JiveCommand(true, List.of("jiveplaylists", "delete"), params, null),
                                "item", Button.GO))).build();
            }
            case DisplayEntry.QueueEntry q -> queueEntry(q, menuTexts.render(q.title(), form));
            case DisplayEntry.Artwork a -> JiveItem.info(a, menuTexts.render(a.title(), form)).type("text")
                    .info(Info.withJive(new JiveActions(Map.of(Button.DO,
                            new JiveCommand(false, List.of("artwork", a.trackId()), null, null)), null, true))).build();
        };
    }

    /**
     * Perl: _objectInfoHandler — for SqueezePlay a text item whose action asks back (jivefavorites add, or delete with
     * the favorite's index), styled item_fav where the client has the icon; for the CLI a link.
     */
    private JiveItem favorite(DisplayEntry.FavoriteEntry f, String name, boolean menuMode, Player client) {
        if (!menuMode) return JiveItem.info(f, name).type("link").build();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("title", f.name());
        params.put("url", f.url());
        if (f.saved()) favorites.find(f.url()).ifPresent(index -> params.put("item_id", index.toString()));
        params.put("isContextMenu", 1);
        return JiveItem.info(f, name).type("text")
                .info(Info.withJive(JiveActions.of(
                        new JiveCommand(true, List.of("jivefavorites", f.saved() ? "delete" : "add"), params, null),
                        JiveSupport.canIcons(client) ? "item_fav" : "itemNoAction", Button.GO))).build();
    }

    private static JiveItem textItem(DisplayEntry item, String name, String label, boolean wrap) {
        return JiveItem.info(item, name).type("text").info(Info.labelled(label, wrap)).build();
    }

    /** Perl: the %actions of infoContributors, infoAlbum, infoGenres, infoYear */
    private static MenuActions browseActions(DisplayEntry.Browse b) {
        String mode, key, info;
        Object id;
        switch (b.target()) {
            case Target.Artist t -> { mode = "albums"; key = "artist_id"; id = t.artistId(); info = "artistinfo"; }
            case Target.Album t -> { mode = "tracks"; key = "album_id"; id = t.albumId(); info = "albuminfo"; }
            case Target.Genre t -> { mode = "artists"; key = "genre_id"; id = t.genreId(); info = "genreinfo"; }
            case Target.Year t -> { mode = "albums"; key = "year"; id = t.year(); info = "yearinfo"; }
        }
        Action play = playlistcontrol(library(b, "cmd", "load", key, id));
        Action add = playlistcontrol(library(b, "cmd", "add", key, id));
        return MenuActions.all()
                .with(ITEMS, Action.of(List.of("browselibrary", "items"), library(b, "mode", mode, key, id)))
                .with(PLAY, play).with(PLAYALL, play)
                .with(ADD, add).with(ADDALL, add)
                .with(INSERT, playlistcontrol(library(b, "cmd", "insert", key, id)))
                .with(INFO, Action.of(List.of(info, "items"), library(b, key, id)))
                .build();
    }

    private static Map<String, Object> library(DisplayEntry.Browse b, Object... fixedParams) {
        Map<String, Object> params = map(fixedParams);
        if (b.withLibrary()) params.put("library_id", b.libraryId() != null ? b.libraryId() : "");
        return params;
    }

    private static Action playlistcontrol(Map<String, Object> fixedParams) {
        return Action.of(List.of("playlistcontrol"), fixedParams);
    }

    private static String cmd(Placement placement) {
        return switch (placement) {
            case END -> "add";
            case NEXT -> "insert";
            case PLAY -> "load";
        };
    }

    private static String playcontrol(Placement placement) {
        return placement == Placement.PLAY ? "play" : cmd(placement);
    }

    private static JiveItem enqueue(DisplayEntry.Enqueue e, String name) {
        String nextWindow = e.placement() == Placement.PLAY ? "nowPlaying" : "parent";
        return switch (e.what()) {
            case Playable.Album a -> {
                Map<String, Object> params = map("cmd", cmd(e.placement()), "album_id", a.albumId());
                scope(params, a.scope());
                Action items = playlistcontrol(params);
                MenuActions.Builder actions = MenuActions.some().with(ITEMS, items).with(PLAY, items);
                if (e.placement() != Placement.PLAY) actions.with(ADD, items);
                yield JiveItem.info(e, name).type("text").itemActions(actions.build())
                        .info(new Info(null, false, playcontrol(e.placement()), nextWindow, false, null)).build();
            }
            case Playable.Track t -> jiveEnqueue(e, name, "track_id", t.trackId(), nextWindow);
            case Playable.Artist a -> jiveEnqueue(e, name, "artist_id", a.artistId(), nextWindow);
            case Playable.Genre g -> jiveEnqueue(e, name, "genre_id", g.genreId(), nextWindow);
            case Playable.Year y -> jiveEnqueue(e, name, "year", y.year(), nextWindow);
            case Playable.SavedPlaylist p -> jiveEnqueue(e, name, "playlist_id", p.playlistId(), nextWindow);
            case Playable.MusicFolder f -> {
                JiveCommand go = playlistcontrol(map("folder_id", String.valueOf(f.folderId()),
                        "cmd", cmd(e.placement())), nextWindow);
                yield JiveItem.info(e, name).type("text")
                        .info(new Info(null, false, playcontrol(e.placement()), null, false,
                                JiveActions.of(go, null, Button.GO, Button.PLAY, Button.ADD))).build();
            }
        };
    }

    private static JiveItem jiveEnqueue(DisplayEntry.Enqueue e, String name, String key, Object id, String nextWindow) {
        JiveCommand go = playlistcontrol(map("cmd", cmd(e.placement()), key, id), nextWindow);
        JiveActions jive = e.placement() == Placement.PLAY
                ? JiveActions.of(go, "itemplay", Button.GO, Button.PLAY)
                : JiveActions.of(go, null, Button.ADD, Button.PLAY, Button.GO);
        return JiveItem.info(e, name).type("text")
                .info(new Info(null, false, playcontrol(e.placement()), null, false, jive)).build();
    }

    private static JiveCommand playlistcontrol(Map<String, Object> params, String nextWindow) {
        return new JiveCommand(true, List.of("playlistcontrol"), params, nextWindow);
    }

    private static void scope(Map<String, Object> params, ListScope scope) {
        if (scope.artistId() != null) params.put("artist_id", String.valueOf(scope.artistId()));
        if (scope.genreIds() != null) {
            params.put("genre_id", String.join(",", scope.genreIds().stream().map(String::valueOf).toList()));
        }
        if (scope.year() != null) params.put("year", String.valueOf(scope.year()));
        if (scope.libraryId() != null) params.put("library_id", scope.libraryId());
    }

    private static JiveItem queueEntry(DisplayEntry.QueueEntry q, String name) {
        List<Object> cmd = switch (q.op()) {
            case QueueOp.Remove r -> List.of("playlist", "delete", String.valueOf(r.index()));
            case QueueOp.Move mv -> List.of("playlist", "move", String.valueOf(mv.index()), mv.to());
            case QueueOp.Jump j -> List.of("playlist", "jump", String.valueOf(j.index()));
        };
        boolean jump = q.op() instanceof QueueOp.Jump;
        JiveActions jive = JiveActions.of(new JiveCommand(true, cmd, null, "parent"), jump ? "itemplay" : null,
                Button.GO, Button.PLAY, Button.ADD, Button.ADD_HOLD);
        return JiveItem.info(q, name).type("text")
                .info(new Info(null, false, jump ? "play" : null, null, false, jive)).build();
    }

    // =================================================================================================================
    // Drawing (Perl: XMLBrowser _cliQuery_done)
    // =================================================================================================================

    /** Perl: _cliQuery_done, the $isItemQuery branch */
    void draw(Request request, Feed subFeed, boolean menuMode, Object index, Object quantity, List<String> crumbIndex) {
        Player client = request.getPlayer();
        String interim = request.getParam("xmlBrowseInterimCM");
        String query = request.getRequest(0);
        String playControl = request.getParam("xmlbrowserPlayControl");

        List<JiveItem> items = subFeed.items();
        int count = subFeed.total() != 0 ? subFeed.total() : items.size();
        DrawState state = new DrawState(count);
        boolean defeat = jive.defeatDestructiveTouchToPlay(request, client);

        if (menuMode && playControl != null) {
            drawPlayControlMenu(request, subFeed, items, count, playControl, crumbIndex, state);
        } else if (menuMode || count > 0 || isTrue(interim)) {
            if (menuMode && count == 0 && !isTrue(interim)) {
                // Bug 7024, display an "Empty" item instead of returning an empty list
                items = List.of(JiveItem.text(translations.text("EMPTY")));
                state.totalCount = count = 1;
            }
            if (drawItems(request, subFeed, items, count, menuMode, interim, query, client, index, quantity,
                    crumbIndex, defeat, state)) {
                return; // slideshow answers early without count/window
            }
        }

        request.addResult("count", state.totalCount);
        if (menuMode) finalizeMenuResponse(request, state, defeat);
    }

    /** Renders the touch-to-play context menu for one item when {@code xmlbrowserPlayControl} is requested. */
    private void drawPlayControlMenu(Request request, Feed subFeed, List<JiveItem> items, int count,
                                     String playControl, List<String> crumbIndex, DrawState state) {
        state.totalCount = 0;
        int i = (int) (PerlUtils.toNumber(playControl) - subFeed.offset());
        if (i < 0 || i > count) {
            log.error("Requested item index {} out of range: {}..{}", playControl, subFeed.offset(),
                    subFeed.offset() + count - 1);
        } else {
            if (crumbIndex.isEmpty() || !SID.matcher(crumbIndex.get(0).toLowerCase(Locale.ROOT)).find()) {
                crumbIndex.addFirst("ffffffff");
            }
            JiveItem item = i < items.size() ? items.get(i) : null;
            String cmItemId = !crumbIndex.isEmpty() ? String.join(".", crumbIndex) : null;
            for (Map<String, Object> eachmenu : playlistControlContextMenu(request, item, subFeed, cmItemId,
                    playControl, true, true)) {
                request.setResultLoopHash("item_loop", state.totalCount, eachmenu);
                state.totalCount++;
            }
        }
        request.addResult("offset", 0);
    }

    /**
     * Renders a paged list of menu or CLI items. Returns {@code true} if the request was answered early as a
     * slideshow.
     */
    private boolean drawItems(Request request, Feed subFeed, List<JiveItem> items, int count, boolean menuMode,
                              String interim, String query, Player client, Object index, Object quantity,
                              List<String> crumbIndex, boolean defeat, DrawState state) {
        String loopname = menuMode ? "item_loop" : "loop_loop";
        PageCursor cursor = menuMode
                ? prependInterimContextMenu(request, subFeed, count, interim, index, quantity, state)
                : new PageCursor(index, quantity, 0);

        Request.Normalized norm = request.normalize(cursor.index(), cursor.quantity(), count);
        if (!norm.valid()) return false;

        applyFeedTitle(request, subFeed, menuMode);

        BaseConfig baseConfig = null;
        if (menuMode) {
            baseConfig = buildBaseActions(request, subFeed, query, client);
            state.baseActions = baseConfig.baseActions();
            request.addResult("base", baseConfig.base());
        }

        if (isTrue(request.getParam("slideshow"))) {
            drawSlideshow(request, items);
            return true;
        }

        int cnt = cursor.nextLoopIndex();
        int start = norm.startIndex() - (int) subFeed.offset();
        int end = norm.end() - (int) subFeed.offset();
        String baseId = !crumbIndex.isEmpty() ? String.join(".", crumbIndex) + "." : "";

        for (int s = start; s <= end; s++) {
            JiveItem item = s >= 0 && s < items.size() ? items.get(s) : JiveItem.EMPTY;
            int itemIndex = subFeed.reservedLeadingSlots() > 0
                    ? wireIndex(items, s, subFeed.reservedLeadingSlots())
                    : (int) subFeed.offset() + s;
            String id = baseId + itemIndex;
            String name = displayName(item);

            if (menuMode) {
                if (!drawMenuItem(request, loopname, cnt, item, itemIndex, id, name, interim, cursor.quantity(),
                        query, client, defeat, baseConfig, state)) {
                    continue;
                }
            } else {
                drawCliItem(request, loopname, cnt, item, id, name);
            }
            cnt++;
        }
        return false;
    }

    private PageCursor prependInterimContextMenu(Request request, Feed subFeed, int count, String interim,
                                                 Object index, Object quantity, DrawState state) {
        request.addResult("offset", index);
        boolean firstChunk = !isTrue(index);
        int cnt = 0;
        if (isTrue(interim) && subFeed.item() != null) {
            for (Map<String, Object> eachmenu : playlistControlContextMenu(request, subFeed.item(), null, null,
                    null, false, false)) {
                state.totalCount++;
                if (count != 0) {
                    if (!isTrue(index) && count == PerlUtils.toNumber(quantity)) {
                        // count and qty are the same, keep index and quantity unchanged
                    } else if (!isTrue(index)) {
                        quantity = (long) PerlUtils.toNumber(quantity) - 1;
                    } else {
                        index = (long) PerlUtils.toNumber(index) - 1;
                    }
                }
                if (firstChunk) {
                    request.setResultLoopHash("item_loop", cnt, eachmenu);
                    cnt++;
                }
            }
        }
        return new PageCursor(index, quantity, cnt);
    }

    private static void applyFeedTitle(Request request, Feed subFeed, boolean menuMode) {
        String title = subFeed.title();
        if (isTrue(title)) {
            if (menuMode && subFeed.item() != null && isTrue(subFeed.item().name2())) {
                title = title + "\n" + subFeed.item().name2();
            }
            request.addResult("title", title);
        }
    }

    private BaseConfig buildBaseActions(Request request, Feed subFeed, String query, Player client) {
        MenuActions feedActions = subFeed.actions();
        boolean feedAllDefined = feedActions != null && feedActions.allDefined();
        Map<String, List<Variable>> actionParamsNeeded = new LinkedHashMap<>();
        Map<String, Object> defaultParams = new LinkedHashMap<>();
        Map<String, Object> baseActions = new LinkedHashMap<>();

        if (!feedAllDefined) {
            defaultParams.put("menu", query);
            if (isTrue(request.getParam("url"))) defaultParams.put("url", request.getParam("url"));
            if (subFeed.query() != null) {
                defaultParams.putAll(subFeed.query());
            } else if (isTrue(request.getParam("track_id"))) {
                defaultParams.put("track_id", request.getParams().get("track_id"));
            }
            baseActions.put("go", map("cmd", List.of(query, "items"), "params", defaultParams, "itemsParams", "params"));
            baseActions.put("play", map("player", 0, "cmd", List.of(query, "playlist", "play"),
                    "itemsParams", "params", "params", defaultParams, "nextWindow", "nowPlaying"));
            baseActions.put("add", map("player", 0, "cmd", List.of(query, "playlist", "add"),
                    "itemsParams", "params", "params", defaultParams));
            baseActions.put("add-hold", map("player", 0, "cmd", List.of(query, "playlist", "insert"),
                    "itemsParams", "params", "params", defaultParams));
            baseActions.put("more", map("player", 0, "cmd", List.of(query, "items"),
                    "itemsParams", "params", "params", defaultParams, "window", map("isContextMenu", 1)));
        }

        if (feedActions != null) {
            int n = 0;
            Object action;
            boolean playalbum = jive.playWholeAlbum(client);
            if ((action = JiveSupport.makeAction(feedActions, INFO, actionParamsNeeded, true, null)) != null) {
                baseActions.put("more", action); n++;
            }
            if ((action = JiveSupport.makeAction(feedActions, ITEMS, actionParamsNeeded, false, null)) != null) {
                baseActions.put("go", action); n++;
            }
            if (playalbum && (action = JiveSupport.makeAction(feedActions, PLAYALL, actionParamsNeeded, false, "nowPlaying")) != null) {
                baseActions.put("play", action); n++;
            } else if ((action = JiveSupport.makeAction(feedActions, PLAY, actionParamsNeeded, false, "nowPlaying")) != null) {
                baseActions.put("play", action); n++;
            }
            if (playalbum && (action = JiveSupport.makeAction(feedActions, ADDALL, actionParamsNeeded, false, null)) != null) {
                baseActions.put("add", action); n++;
            } else if ((action = JiveSupport.makeAction(feedActions, ADD, actionParamsNeeded, false, null)) != null) {
                baseActions.put("add", action); n++;
            }
            if ((action = JiveSupport.makeAction(feedActions, INSERT, actionParamsNeeded, false, null)) != null) {
                baseActions.put("add-hold", action); n++;
            }
            if (n >= 5) feedAllDefined = true;
        }

        List<String> cmd = new ArrayList<>();
        for (int r = 0; r < request.getRequestCount(); r++) cmd.add(request.getRequest(r));
        baseActions.put("playControl", map("player", 0, "window", map("isContextMenu", 1), "cmd", cmd,
                "itemsParams", "playControlParams", "params", request.getParamsCopy()));

        return new BaseConfig(map("actions", baseActions), baseActions, defaultParams, actionParamsNeeded,
                feedAllDefined);
    }

    private static void drawSlideshow(Request request, List<JiveItem> items) {
        List<Map<String, Object>> images = new ArrayList<>();
        for (JiveItem item : items) {
            if (!isTrue(item.image())) continue;
            images.add(map("image", item.image(), "caption", item.name(), "date", null, "owner", null));
        }
        request.addResult("data", images);
    }

    private String displayName(JiveItem item) {
        String name = item.name();
        if (name != null && !name.isEmpty() && item.info().label() != null) {
            return translations.text(item.info().label()) + translations.text("COLON") + " " + name;
        }
        return name;
    }

    /**
     * Renders one item into {@code item_loop} in menu mode. Returns {@code false} if the item was omitted or folded
     * into the window textarea.
     */
    private boolean drawMenuItem(Request request, String loopname, int cnt, JiveItem item, int itemIndex, String id,
                                 String name, String interim, Object quantity, String query, Player client,
                                 boolean defeat, BaseConfig baseConfig, DrawState state) {
        // Avoid including album tracks and the like in context-menus
        if (isTrue(interim) && "audio".equals(item.type()) && state.totalCount < PerlUtils.toNumber(quantity)) {
            state.totalCount--;
            return false;
        }

        // wrap = 1 renders in the single textarea above the items
        if (item.info().wrap() && isTrue(item.name())) {
            if (state.window == null) state.window = new LinkedHashMap<>();
            state.window.put("textarea", item.name());
            state.totalCount--;
            request.setResultLoopHash(loopname, 0, new LinkedHashMap<>());
            return false;
        }

        Map<String, Object> hash = new LinkedHashMap<>();
        if (item.type() != null) hash.put("type", item.type());
        String nameOrTitle = name != null && !name.isEmpty() ? name : item.title() != null ? item.title() : "";
        boolean touchToPlay = "audio".equals(item.type());

        applyPlayControlStyle(item, client, hash);

        String itemText = nameOrTitle;
        if (isTrue(item.name2())) {
            itemText += "\n" + item.name2();
            if (state.windowStyle == null) state.windowStyle = "icon_list";
        }
        hash.put("text", itemText);

        if (item.playable()) {
            Map<String, Object> presetParams = favoritesParams(item);
            if (presetParams != null && !isTrue(interim)) {
                hash.put("presetParams", presetParams);
                state.presetFavSet = true;
            }
        }

        Map<String, Object> itemParams = new LinkedHashMap<>();
        if (!"text".equals(item.type())) itemParams.put("item_id", id);
        if (item.playable() || item.info().contextMenu()) itemParams.put("isContextMenu", 1);

        applyMedia(item, hash, state);

        if ("text".equals(item.type()) && !item.info().wrap() && item.info().jive() == null) {
            if (!isTrue(hash.get("style"))) hash.put("style", "itemNoAction");
            hash.put("action", "none");
        }

        Map<String, Object> itemActionsMap = applyNavigationActions(item, itemIndex, id, touchToPlay, defeat, query,
                baseConfig.defaultParams(), itemParams, hash, state);

        boolean itemAllDefined = applyItemActions(item, hash, itemActionsMap);

        if (!itemAllDefined && !baseConfig.actionParamsNeeded().isEmpty()) {
            for (Map.Entry<String, List<Variable>> e : baseConfig.actionParamsNeeded().entrySet()) {
                Map<String, Object> p = new LinkedHashMap<>();
                for (Variable v : e.getValue()) p.put(v.param(), item.field(v.field()));
                if (!p.isEmpty()) hash.put(e.getKey(), p);
            }
        }

        if (!itemAllDefined && !baseConfig.feedAllDefined() && !itemParams.isEmpty()
                && (item.playable() || touchToPlay)) {
            hash.put("params", itemParams);
        }

        itemActionsMap = applyJiveActions(item, hash, itemActionsMap);

        if (itemActionsMap != null && !itemActionsMap.isEmpty()) {
            hash.remove("action");
            if ("itemNoAction".equals(hash.get("style"))) hash.remove("style");
        }

        if (item.textkey() != null) hash.put("textkey", item.textkey());

        request.setResultLoopHash(loopname, cnt, hash);
        return true;
    }

    private static void applyPlayControlStyle(JiveItem item, Player client, Map<String, Object> hash) {
        if (item.info().playcontrol() == null) return;
        switch (item.info().playcontrol()) {
            case "play" -> hash.put("style", "item_play");
            case "add" -> hash.put("style", "item_add");
            case "insert" -> {
                if (JiveSupport.canIcons(client)) hash.put("style", "item_insert");
            }
            default -> { }
        }
    }

    private static void applyMedia(JiveItem item, Map<String, Object> hash, DrawState state) {
        if (isTrue(item.icon())) {
            hash.put(HTTP.matcher(item.icon()).find() ? "icon" : "icon-id", ImageProxy.proxiedImage(item.icon()));
            state.hasImage = true;
        } else if (isTrue(item.image())) {
            hash.put("icon", ImageProxy.proxiedImage(item.image()));
            state.hasImage = true;
        }
        if (isTrue(item.artworkTrackId())) {
            hash.put("icon-id", item.artworkTrackId());
            state.hasImage = true;
        }
    }

    private Map<String, Object> applyNavigationActions(JiveItem item, int itemIndex, String id, boolean touchToPlay,
                                                       boolean defeat, String query, Map<String, Object> defaultParams,
                                                       Map<String, Object> itemParams, Map<String, Object> hash,
                                                       DrawState state) {
        if ("search".equals(item.type())) {
            Map<String, Object> goParams = new LinkedHashMap<>(defaultParams);
            goParams.put("item_id", id);
            goParams.put("search", "__TAGGEDINPUT__");
            goParams.put("cachesearch", item.cachesearch() != null ? item.cachesearch() : 1);
            Map<String, Object> actions = map("go", map("cmd", List.of(query, "items"), "params", goParams));
            hash.put("actions", actions);
            hash.put("input", map(
                    "len", 1,
                    "processingPopup", map("text", translations.text("SEARCHING")),
                    "help", map("text", translations.text("JIVE_SEARCHFOR_HELP")),
                    "softbutton1", translations.text("INSERT"),
                    "softbutton2", translations.text("DELETE"),
                    "title", isTrue(item.title()) ? item.title() : item.name()));
            state.allTouchToPlay = false;
            return actions;
        }
        if (!item.playable() && !touchToPlay && !"itemNoAction".equals(hash.get("style"))) {
            Map<String, Object> merged = new LinkedHashMap<>(defaultParams);
            merged.putAll(itemParams);
            Map<String, Object> go = map("cmd", List.of(query, "items"), "params", merged);
            if (item.info().nextWindow() != null) {
                go.put("nextWindow", item.info().nextWindow());
                if ("nowPlaying".equals(item.info().nextWindow())) hash.put("style", "itemplay");
            }
            Map<String, Object> actions = map("go", go);
            hash.put("actions", actions);
            hash.put("addAction", "go");
            state.allTouchToPlay = false;
            return actions;
        }
        if (touchToPlay) {
            if (!defeat) {
                itemParams.put("touchToPlay", id);
                if (!item.playall()) itemParams.put("touchToPlaySingle", 1);
                hash.put("goAction", "play");
                hash.put("style", "itemplay");
            } else {
                hash.put("goAction", "playControl");
                hash.put("playControlParams", map("xmlbrowserPlayControl", String.valueOf(itemIndex)));
            }
        } else {
            state.allTouchToPlay = false;
        }
        return null;
    }

    private static boolean applyItemActions(JiveItem item, Map<String, Object> hash, Map<String, Object> existingActions) {
        MenuActions itemActions = item.itemActions();
        if (itemActions == null) return false;
        Map<String, Object> actions = !itemActions.allDefined() && existingActions != null
                ? existingActions : new LinkedHashMap<>();
        int n = 0;
        Object goAction = hash.get("goAction");
        Object action;
        if ((action = JiveSupport.makeAction(itemActions, INFO, null, true, null)) != null) {
            actions.put("more", action); n++;
        }
        if ((action = JiveSupport.makeAction(itemActions, ITEMS, null, false, item.info().nextWindow())) != null) {
            if (!isTrue(goAction)) {
                actions.put("go", action); n++;
            }
        }
        if ((action = JiveSupport.makeAction(itemActions, PLAY, null, false, "nowPlaying")) != null) {
            actions.put("play", action); n++;
            if ("play".equals(goAction)) actions.put("go", action);
        }
        if ((action = JiveSupport.makeAction(itemActions, ADD, null, false, null)) != null) {
            actions.put("add", action); n++;
        }
        if ((action = JiveSupport.makeAction(itemActions, INSERT, null, false, null)) != null) {
            actions.put("add-hold", action); n++;
        }
        hash.put("actions", actions);
        return itemActions.allDefined() || n >= 5;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> applyJiveActions(JiveItem item, Map<String, Object> hash,
                                                        Map<String, Object> existingActions) {
        JiveActions jiveActions = item.info().jive();
        Map<String, Object> actions = hash.get("actions") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : existingActions;
        if (jiveActions == null) return actions;
        if (actions == null) actions = new LinkedHashMap<>();
        for (Map.Entry<Button, JiveCommand> entry : jiveActions.actions().entrySet()) {
            actions.put(entry.getKey().key, entry.getValue().json());
        }
        hash.put("actions", actions);
        if (jiveActions.showBigArtwork()) hash.put("showBigArtwork", 1);
        if (jiveActions.style() != null) hash.put("style", jiveActions.style());
        return actions;
    }

    private static void drawCliItem(Request request, String loopname, int cnt, JiveItem item, String id, String name) {
        Map<String, Object> hash = new LinkedHashMap<>();
        hash.put("id", id);
        if (name != null) hash.put("name", name);
        if (item.type() != null) hash.put("type", item.type());
        if (item.title() != null) hash.put("title", item.title());
        if (item.image() != null) hash.put("image", item.image());
        if (!isTrue(hash.get("image")) && item.icon() != null) hash.put("image", item.icon());
        if (isTrue(request.getParam("want_url")) && item.url() != null) hash.put("url", item.url());
        hash.put("isaudio", "audio".equals(item.type()) || "playlist".equals(item.type()) ? 1 : 0);
        // Unlike Perl: a stream of a directory also tells its second line and bitrate here for the WebUI
        if (item.source() instanceof BrowseNode.UrlEntry u && u.info() != null) {
            if (item.name2() != null) hash.put("line2", item.name2());
            if (u.info().bitrate() > 0) hash.put("bitrate", u.info().bitrate());
        }
        // Bug 7684, set hasitems to 1 if the type is not text or audio
        hash.put("hasitems", item.type() == null || !item.type().matches("(?i)^(?:text|audio)$") ? 1 : 0);
        request.setResultLoopHash(loopname, cnt, hash);
    }

    private static void finalizeMenuResponse(Request request, DrawState state, boolean defeat) {
        if (state.baseActions != null) {
            if (state.presetFavSet) JiveSupport.jivePresetBase(state.baseActions);
            if (state.allTouchToPlay) {
                state.baseActions.put("go", defeat ? state.baseActions.get("playControl") : state.baseActions.get("play"));
            }
        }
        Map<String, Object> window = state.window != null ? state.window : new LinkedHashMap<>();
        if (state.windowStyle != null) window.put("windowStyle", state.windowStyle);
        else if (state.hasImage) window.put("windowStyle", "home_menu");
        else window.put("windowStyle", "text_list");
        request.addResult("window", window);
    }

    /** Perl: _cliQuery_done, the leaf: an audio item shows its details */
    void drawLeaf(Request request, JiveItem item, boolean menuMode, String itemId, Object index, Object quantity) {
        String interim = request.getParam("xmlBrowseInterimCM");
        Request.Normalized norm = request.normalize(index, quantity, 1);
        int cnt = 0;
        if (menuMode) {
            if (isTrue(interim)) {
                for (Map<String, Object> eachmenu : playlistControlContextMenu(request, item, null, null, null, false,
                        false)) {
                    request.setResultLoopHash("item_loop", cnt, eachmenu);
                    cnt++;
                }
            }
        } else {
            request.addResult("count", 1);
        }

        if (norm.valid()) {
            String loopname = menuMode ? "item_loop" : "loop_loop";
            if (menuMode) request.addResult("offset", norm.start());

            Map<String, Object> hash = new LinkedHashMap<>();
            hash.put("id", itemId);
            if (item.name() != null) hash.put("name", item.name());
            if (item.title() != null) hash.put("title", item.title());
            hash.put("isaudio", 1);
            for (Map.Entry<String, Object> e : leaf.fields(item).entrySet()) {
                if (e.getValue() instanceof List<?>) continue;
                if (isTrue(e.getValue()) && !e.getKey().matches("^(name|title|parser|fetched)$")) {
                    hash.put(e.getKey(), e.getValue());
                }
            }

            if (menuMode) {
                for (MapAttribute att : MAP_ATTRIBUTES) {
                    Object value = hash.get(att.key());
                    if (value == null || !isTrue(value) || value instanceof Map) continue;
                    BiFunction<Object, List<String>, String> func = att.func() != null ? att.func() : DEFAULT_FUNC;
                    request.addResultLoop(loopname, cnt, "text",
                            func.apply(value, att.args().stream().map(translations::text).toList()));
                    request.addResultLoop(loopname, cnt, "style", "itemNoAction");
                    request.addResultLoop(loopname, cnt, "action", "none");
                    cnt++;
                }
                request.addResult("count", cnt);
            } else {
                request.setResultLoopHash(loopname, cnt, hash);
            }
        }
    }

    // =================================================================================================================
    // Helpers (Perl: XMLBrowser)
    // =================================================================================================================

    /** Perl: _favoritesParams($item) */
    private static Map<String, Object> favoritesParams(JiveItem item) {
        String favoritesUrl = isTrue(item.favoritesUrl()) ? item.favoritesUrl()
                : item.source() instanceof DisplayEntry.Browse ? BROWSE_PRESET_URL : item.url();
        String favoritesTitle = isTrue(item.title()) ? item.title() : item.name();
        if (!isTrue(favoritesUrl) || !isTrue(favoritesTitle)) return null;

        Map<String, Object> presetParams = new LinkedHashMap<>();
        presetParams.put("favorites_url", favoritesUrl);
        presetParams.put("favorites_title", favoritesTitle);
        boolean play = item.source() instanceof BrowseNode.UrlEntry u && u.opens() != null;
        presetParams.put("favorites_type", !play && isTrue(item.type()) ? item.type() : "audio");
        String icon = isTrue(item.image()) ? item.image() : item.icon();
        if (isTrue(icon)) presetParams.put("icon", icon);
        return presetParams;
    }

    private static Optional<Action> findAction(Feed subFeed, JiveItem item, Name name) {
        MenuActions itemActions = item != null ? item.itemActions() : null;
        if (itemActions != null) {
            Optional<Action> own = itemActions.find(name);
            if (own.isPresent() || itemActions.allDefined()) return own;
        }
        return subFeed != null && subFeed.actions() != null ? subFeed.actions().find(name) : Optional.empty();
    }

    private static Map<String, Object> makePlayAction(Feed subFeed, JiveItem item, Name name, String nextWindow,
                                                      String query, String mode, String itemId, Object playIndex) {
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> cmd;
        Optional<Action> found = findAction(subFeed, item, name);
        if (found.isPresent()) {
            params.putAll(found.get().fixedParams());
            for (Variable v : found.get().variables()) params.put(v.param(), item.field(v.field()));
            cmd = found.get().command();
        } else {
            params.put("item_id", itemId);
            if (playIndex != null) params.put("playIndex", playIndex);
            if (mode != null) params.put("mode", mode);
            cmd = List.of(query, "playlist", name.key());
        }
        params.put("menu", 1);
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("player", 0);
        action.put("cmd", cmd);
        action.put("params", params);
        if (nextWindow != null) action.put("nextWindow", nextWindow);
        return action;
    }

    private List<Map<String, Object>> playlistControlContextMenu(Request request, JiveItem item, Feed subFeed,
                                                                 String argItemId, Object subId, boolean noFavorites,
                                                                 boolean playalbum) {
        List<Map<String, Object>> contextMenu = new ArrayList<>();
        if (item == null) return contextMenu;
        boolean canIcons = JiveSupport.canIcons(request.getPlayer());

        if (item.playable()) {
            String itemId = isTrue(argItemId) ? argItemId
                    : isTrue(request.getParam("item_id")) ? request.getParam("item_id") : "";
            String mode = request.getParam("mode");
            if (subId != null) {
                if (!itemId.isEmpty()) itemId += ".";
                itemId += subId;
            }

            boolean addPlayAll = playalbum && subId != null && subFeed != null && subFeed.items().size() > 1
                    && item.playall();

            String query = request.getRequest(0);
            contextMenu.add(map("text", translations.text("ADD_TO_END"), "style", "item_add", "actions",
                    map("go", makePlayAction(subFeed, item, ADD, "parentNoRefresh", query, mode, itemId, null))));
            contextMenu.add(map("text", translations.text("PLAY_NEXT"), "style", canIcons ? "item_insert" : "itemNoAction",
                    "actions", map("go", makePlayAction(subFeed, item, INSERT, "parentNoRefresh", query, mode, itemId,
                            null))));
            contextMenu.add(map("text", translations.text(addPlayAll ? "PLAY_THIS_SONG" : "PLAY"), "style", "item_play",
                    "actions", map("go", makePlayAction(subFeed, item, PLAY, "nowPlaying", query, mode, itemId, null))));
            if (addPlayAll) {
                contextMenu.add(map("text", translations.text("JIVE_PLAY_ALL_SONGS"), "style",
                        canIcons ? "item_playall" : "itemNoAction", "actions", map("go", makePlayAction(subFeed, item,
                                PLAYALL, "nowPlaying", query, mode,
                                isTrue(argItemId) ? argItemId : request.getParam("item_id"), subId))));
            }
        }

        Map<String, Object> favParams = favoritesParams(item);
        if (favParams != null && !noFavorites) {
            Optional<FavoritePath> favIndex = favorites.find(String.valueOf(favParams.get("favorites_url")));
            Map<String, Object> goParams = new LinkedHashMap<>();
            goParams.put("title", favParams.get("favorites_title"));
            goParams.put("url", favParams.get("favorites_url"));
            goParams.put("type", favParams.get("favorites_type"));
            goParams.put("parser", null);
            goParams.put("isContextMenu", 1);
            favIndex.ifPresent(path -> goParams.put("item_id", path.toString()));
            Object icon = isTrue(favParams.get("icon")) ? favParams.get("icon") : request.getParam("icon");
            if (isTrue(icon)) goParams.put("icon", icon);
            contextMenu.add(map("text", translations.text(favIndex.isPresent() ? "JIVE_DELETE_FROM_FAVORITES"
                            : "JIVE_SAVE_TO_FAVORITES"), "style", canIcons ? "item_fav" : "itemNoAction",
                    "actions", map("go", map("player", 0, "cmd", List.of("jivefavorites",
                            favIndex.isPresent() ? "delete" : "add"), "params", goParams))));
        }
        return contextMenu;
    }
}
