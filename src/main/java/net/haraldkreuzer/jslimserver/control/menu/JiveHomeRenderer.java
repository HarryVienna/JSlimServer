package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu;
import net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Entry;
import net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Place;
import net.haraldkreuzer.jslimserver.core.menu.search.RecentSearches;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.control.dispatch.BrowseFilterCodec;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The home menu of a controller as Jive gets it (Perl: Slim::Control::Jive mainMenu, playerSettingsMenu, playerPower,
 * myMusicMenu, recentSearchMenu, globalSearchMenu, albumSortSettingsItem): the entries and their places come from the
 * core ({@link ControllerMenu}); here the ids, weights, nodes, icon styles and actions, in Perl's key order.
 * <p>
 * The recent searches are the core's ({@link RecentSearches}); a controller repeats one with the action it asked
 * with, which only the wire knows (the item_id of its XMLBrowser session), so it is kept here beside the core's entry.
 */
@Component
public class JiveHomeRenderer {

    /**
     * Perl: DigitalInput install.xml icon. Unlike Perl: an image of the core, not under the plugin
     * path of the LMS (plugins/DigitalInput/html/images/icon.png) — Digital-In is core, and clients fetch the URL
     * they get
     */
    private static final String DIGITAL_INPUT_ICON = "html/images/digitalinput.png";

    private final ControllerMenu controllerMenu;
    private final RecentSearches recentSearches;
    private final JiveSettingsRenderer jiveSettings;
    private final Translations translations;
    private final MenuTexts menuTexts;
    private final JiveRandomMixRenderer randomMix;

    /** Perl: the item cacheSearch stores — the go action of each remembered search */
    private final Map<RecentSearches.Search, Map<String, Object>> searchItems =
            Collections.synchronizedMap(new IdentityHashMap<>());

    public JiveHomeRenderer(ControllerMenu controllerMenu, RecentSearches recentSearches,
                            JiveSettingsRenderer jiveSettings,
                            Translations translations, MenuTexts menuTexts, JiveRandomMixRenderer randomMix) {
        this.menuTexts = menuTexts;
        this.randomMix = randomMix;
        this.translations = translations;
        this.controllerMenu = controllerMenu;
        this.recentSearches = recentSearches;
        this.jiveSettings = jiveSettings;
    }

    // =================================================================================================================
    // the menus
    // =================================================================================================================

    /** Perl: mainMenu — the items of the home menu, with their texts */
    public List<Map<String, Object>> mainMenu(Player player) {
        return items(player, controllerMenu.entries(new MenuContext(player, true)));
    }

    /** Perl: playerSettingsMenu */
    public List<Map<String, Object>> playerSettingsMenu(Player player) {
        return items(player, controllerMenu.settings(player));
    }

    /** Perl: playerPower */
    public List<Map<String, Object>> playerPower(Player player) {
        return items(player, List.of(controllerMenu.power(player)));
    }

    /** Perl: recentSearchMenu — with exactly one remembered search its two entries, else none */
    public List<Map<String, Object>> recentSearchMenu(Player player) {
        return items(player, controllerMenu.recentSearchEntries());
    }

    private List<Map<String, Object>> items(Player player, List<Entry> entries) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Entry entry : entries) items.addAll(items(player, entry));
        return items;
    }

    private List<Map<String, Object>> items(Player player, Entry entry) {
        return switch (entry) {
            case Entry.MyMusicNode m -> List.of(map("text", translations.text("MY_MUSIC"), "weight", 11,
                    "id", "myMusic", "isANode", 1, "node", node(Place.HOME)));
            case Entry.Favorites f -> List.of(map("text", translations.text("FAVORITES"), "id", "favorites",
                    "node", node(Place.HOME), "weight", 100, "actions", map("go", map("cmd", List.of("favorites", "items"),
                            "params", map("menu", "favorites")))));
            case Entry.Power p -> List.of(map("text", String.format(translations.lookup(p.on() ? "JIVE_TURN_PLAYER_OFF"
                            : "JIVE_TURN_PLAYER_ON"), p.playerName()), "id", "playerpower", "node", node(Place.HOME),
                    "weight", 100, "actions", map("do", map("player", 0, "cmd", List.of("power", p.on() ? 0 : 1)))));
            case Entry.AudioSettings a -> List.of(map("text", translations.lookup("AUDIO_SETTINGS"), "id", "settingsAudio",
                    "node", node(Place.SETTINGS), "isANode", 1, "weight", 35));
            case Entry.DisplaySettings d -> List.of(map("text", translations.text("JIVE_PLAYER_DISPLAY_SETTINGS"),
                    "id", "squeezeboxDisplaySettings", "iconStyle", "hm_advancedSettings", "isANode", 1,
                    "node", node(Place.ADVANCED)));
            case Entry.Setting s -> List.of(setting(player, s));
            case Entry.PlayerName n -> List.of(playerName(player, n));
            case Entry.Opens o -> List.of(dialog(player, o));
            case Entry.LibraryNodes n -> libraryNodes(n.nodes(), "myMusic");
            case Entry.RecentSearches r -> recentSearchItems();
            case Entry.GlobalSearch g -> List.of(globalSearch());
            case Entry.LineIn l -> List.of(lineInItem(player));
            case Entry.RandomMix r -> randomMix.menu();
            case Entry.DigitalInput d -> List.of(map("text", translations.text("DIGITAL_INPUT"), "weight", 45,
                    "id", "digitalinput", "node", node(Place.HOME), "icon-id", DIGITAL_INPUT_ICON, "displayWhenOff", 0,
                    "window", map("titleStyle", "album", "icon-id", DIGITAL_INPUT_ICON),
                    "actions", map("go", map("player", 0, "cmd", List.of("digitalinputmenu")))));
            case Entry.LineInLevel l -> List.of(map("text", translations.text(player.profile(), "LINE_IN_LEVEL"),
                    "id", "settingsLineInLevel", "node", node(Place.AUDIO), "weight", 83,
                    "actions", map("go", map("cmd", List.of("lineinlevel"), "player", 0)),
                    "window", map("titleStyle", "settings")));
            case Entry.LineInAlwaysOn a -> List.of(lineInAlwaysOn(player, a.on()));
            // Perl: OPMLBased initJive / registerPluginMenu — the menu of a plugin in the node and with the weight
            // it chose; go opens its feed (uuid null as the LMS sends it for its own plugins)
            case Entry.PluginMenu p -> List.of(map("text", translations.lookup(p.feed().titleToken()),
                    "id", "opml" + p.feed().tag(), "node", node(place(p.feed().node())), "weight", p.feed().weight(),
                    "displayWhenOff", 0, "uuid", null,
                    "window", map("titleStyle", "album", "icon-id", "/" + p.feed().icon().replaceFirst("^/", "")),
                    "actions", map("go", map("cmd", List.of(p.feed().tag(), "items"), "player", 0,
                            "params", map("menu", p.feed().tag())))));
            // Perl: AudioScrobbler::Plugin::jiveSettings — go asks for the choice with <tag> settings
            case Entry.PluginSetting p -> List.of(map("text", translations.text(p.feed().titleToken()),
                    "id", p.feed().tag(), "node", node(place(p.feed().node())), "weight", p.feed().weight(),
                    "actions", map("go", map("player", 0, "cmd", List.of(p.feed().tag(), "settings")))));
        };
    }

    /** the place of the controllers' menu for the node a plugin chose */
    private static Place place(MenuFeed.Node node) {
        return switch (node) {
            case HOME -> Place.HOME;
            case PLAYER_SETTINGS -> Place.ADVANCED;
        };
    }

    /** Perl: LineIn::Plugin::lineInItem — the line in on the home menu: plays it */
    public Map<String, Object> lineInItem(Player player) {
        Map<String, Object> setLineIn = map("player", 0, "cmd", List.of("setlinein", "linein"));
        return map("text", translations.text(player.profile(), "LINE_IN"), "weight", 45, "style", "itemplay", "id",
                "linein",
                "node", node(Place.HOME), "actions", map("do", setLineIn, "play", setLineIn));
    }

    /** Perl: lineInItem — settingsLineInAlwaysOn, a choice of OFF and ON (ucfirst) */
    private Map<String, Object> lineInAlwaysOn(Player player, boolean on) {
        List<String> strings = List.of("OFF", "ON");
        List<Object> choices = new ArrayList<>();
        List<String> translated = new ArrayList<>();
        for (int i = 0; i < strings.size(); i++) {
            String text = translations.text(player.profile(), strings.get(i));
            translated.add(text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1));
            choices.add(map("player", 0, "cmd", List.of("lineinalwaysoncommand"), "params", map("value", i)));
        }
        return map("text", translations.text(player.profile(), "LINE_IN_ALWAYS_ON"), "id", "settingsLineInAlwaysOn",
                "node", node(Place.AUDIO), "selectedIndex", on ? 2 : 1, "weight", 86, "choiceStrings", translated,
                "actions", map("do", map("choices", choices)));
    }

    /** Perl: the node of an item */
    private static String node(Place place) {
        return switch (place) {
            case HOME -> "home";
            case SETTINGS -> "settings";
            case AUDIO -> "settingsAudio";
            case ADVANCED -> "advancedSettings";
            case PLAYER_DISPLAY -> "squeezeboxDisplaySettings";
        };
    }

    /** Perl: the settings items of playerSettingsMenu — repeat and shuffle are choice items */
    private Map<String, Object> setting(Player player, Entry.Setting s) {
        String node = node(s.place());
        return switch (s.setting()) {
            case REPEAT -> jiveSettings.repeat(player);
            case SHUFFLE -> jiveSettings.shuffle(player);
            case BASS -> settingsItem(player, "BASS", "settingsBass", node, "hm_settingsAudio", 10,
                    map("go", map("cmd", List.of("jivetonesettings"), "player", 0, "params", map("cmd", "bass"))));
            // Perl: an option for fixed 100% volume for any player that has a digital out
            case FIXED_VOLUME -> settingsItem(player, "FIXED_VOLUME", "settingsFixedVolume", node, "hm_settingsAudio",
                    100, map("go", map("cmd", List.of("jivefixedvolumesettings"), "player", 0)));
            case TREBLE -> settingsItem(player, "TREBLE", "settingsTreble", node, "hm_settingsAudio", 20,
                    map("go", map("cmd", List.of("jivetonesettings"), "player", 0, "params", map("cmd", "treble"))));
            case STEREO_XL -> settingsItem(player, "STEREOXL", "settingsStereoXL", node, "hm_settingsAudio", 90,
                    map("go", map("cmd", List.of("jivestereoxl"), "player", 0)));
            case ANALOG_OUT -> settingsItem(player, "SETUP_ANALOGOUTMODE", "settingsLineOut", node, "hm_settingsAudio",
                    80, map("go", map("cmd", List.of("jivelineout"), "player", 0)));
            // transition only for Sb2 and beyond (aka 'crossfade')
            case TRANSITION -> settingsItem(player, "SETUP_TRANSITIONTYPE", "settingsXfade", node, "hm_settingsAudio",
                    30, map("go", map("cmd", List.of("crossfadesettings"), "player", 0)));
            // replay gain (aka volume adjustment)
            case REPLAY_GAIN -> settingsItem(player, "REPLAYGAIN", "settingsReplayGain", node, "hm_settingsAudio", 40,
                    map("go", map("cmd", List.of("replaygainsettings"), "player", 0)));
            case TEXT_SIZE -> map("text", translations.lookup("TEXTSIZE"), "id", "settingsPlayerTextsize", "node", node,
                    "iconStyle", "hm_advancedSettings", "actions", map("go", map("cmd",
                            List.of("jiveplayertextsettings", "activeFont"), "player", 0)));
            case TEXT_SIZE_OFF -> map("text", translations.lookup("OFFDISPLAYSIZE"), "id", "settingsPlayerOffTextsize",
                    "node", node, "iconStyle", "hm_advancedSettings", "actions", map("go", map("cmd",
                            List.of("jiveplayertextsettings", "idleFont"), "player", 0)));
            default -> throw new IllegalStateException("no Jive item for the setting " + s.setting());
        };
    }

    /** Perl: the player name change, always displayed — a text input with the name */
    private Map<String, Object> playerName(Player player, Entry.PlayerName n) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("initialText", n.name());
        input.put("len", 1); // Perl: For those that want to name their player "X"
        input.put("allowedChars", translations.lookup("JIVE_ALLOWEDCHARS_WITHCAPS"));
        input.put("help", map("text", translations.lookup("JIVE_CHANGEPLAYERNAME_HELP")));
        input.put("softbutton1", translations.lookup("INSERT"));
        input.put("softbutton2", translations.lookup("DELETE"));
        Map<String, Object> item = settingsItem(player, "INFORMATION_PLAYER_NAME", "settingsPlayerNameChange",
                node(Place.SETTINGS), null, 67,
                map("do", map("cmd", List.of("name"), "player", 0, "params", map("playername", "__INPUT__"))));
        item.put("input", input);
        return item;
    }

    /** The items of the dialogs */
    private Map<String, Object> dialog(Player player, Entry.Opens o) {
        String node = node(o.place());
        return switch (o.dialog()) {
            case ALARM -> settingsItem(player, "ALARM", "settingsAlarm", node, null, 29,
                    map("go", map("cmd", List.of("alarmsettings"), "player", 0)));
            case SLEEP -> settingsItem(player, "SLEEP", "settingsSleep", node, null, 65,
                    map("go", map("cmd", List.of("sleepsettings"), "player", 0)));
            case INFORMATION -> settingsItem(player, "JIVE_SQUEEZEBOX_INFORMATION", "settingsInformation", node, null,
                    100, map("go", map("cmd", List.of("systeminfo", "items"), "params", map("menu", 1))));
            case BRIGHTNESS -> map("text", translations.lookup("PLAYER_BRIGHTNESS"), "id", "settingsPlayerBrightness",
                    "iconStyle", "hm_settingsBrightness", "node", node,
                    "actions", map("go", map("cmd", List.of("jiveplayerbrightnesssettings"), "player", 0)));
            // Perl: albumSortSettingsItem
            // Perl: Slim::Plugin::Rescan initPlugin, registerPluginMenu (no weight; Perl's command rescanplugin menu)
            case RESCAN -> map("text", translations.lookup("RESCAN_MUSIC_LIBRARY"), "id", "settingsRescan",
                    "node", node, "actions", map("go", map("cmd", List.of("rescansettings"), "player", 0)));
            case ALBUM_SORT -> map("text", translations.lookup("ALBUMS_SORT_METHOD"), "id", "settingsAlbumSettings",
                    "node", node, "iconStyle", "hm_advancedSettings", "weight", 105,
                    "actions", map("go", map("cmd", List.of("jivealbumsortsettings"), "params", map("menu", "radio"))));
        };
    }

    /**
     * One playerSettingsMenu entry: text, id, node, [iconStyle], weight, actions — in Perl's key order; the text as
     * the player shows it, short on a Boom (Perl: $client->string)
     */
    private Map<String, Object> settingsItem(Player player, String token, String id, String node, String iconStyle,
                                                    int weight, Map<String, Object> actions) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("text", translations.text(player.profile(), token));
        item.put("id", id);
        item.put("node", node);
        if (iconStyle != null) item.put("iconStyle", iconStyle);
        item.put("weight", weight);
        item.put("actions", actions);
        return item;
    }

    /** Perl: globalSearchMenu */
    private Map<String, Object> globalSearch() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("len", 1); // Perl: bug 5318
        input.put("processingPopup", map("text", translations.lookup("SEARCHING")));
        input.put("help", map("text", translations.lookup("JIVE_SEARCHFOR_HELP")));
        return map("text", translations.lookup("SEARCH"), "homeMenuText", translations.lookup("SEARCH"),
                "id", "globalSearch", "node", node(Place.HOME), "weight", 22, // after internet radio
                "input", input,
                "actions", map("go", map("cmd", List.of("globalsearch", "items"),
                        "params", map("menu", "globalsearch", "search", "__TAGGEDINPUT__"))),
                "window", map("text", translations.lookup("SEARCH")));
    }

    // =================================================================================================================
    // the recent searches
    // =================================================================================================================

    /** Perl: recentSearchMenu — the entry on the home menu and the one under the search of My Music */
    private List<Map<String, Object>> recentSearchItems() {
        return List.of(
                map("text", translations.lookup("RECENT_SEARCHES"), "id", "homeSearchRecent", "node", node(Place.HOME),
                        "weight", 111, "actions", map("go", map("cmd", List.of("jiverecentsearches"))),
                        "window", map("text", translations.lookup("RECENT_SEARCHES"))),
                map("text", translations.lookup("RECENT_SEARCHES"), "id", "myMusicSearchRecent", "node", "myMusicSearch",
                        "noCustom", 1, "weight", 50, "actions", map("go", map("cmd", List.of("jiverecentsearches"))),
                        "window", map("text", translations.lookup("RECENT_SEARCHES"))));
    }

    /**
     * Perl: cacheSearch — the core remembers the search; the item (its go action) is what a controller gets to repeat
     * it. Perl keeps only an item with a text and a go command.
     *
     * @return whether it was remembered
     */
    @SuppressWarnings("unchecked")
    public boolean remember(String kind, String words, LibraryRef searched, Map<String, Object> item) {
        if (!(item.get("actions") instanceof Map<?, ?> actions && actions.get("go") instanceof Map<?, ?> go
                && go.get("cmd") != null)) {
            return false;
        }
        RecentSearches.Search search = recentSearches.remember(kind, words, searched);
        if (search == null) return false;
        Map<String, Object> copy = new LinkedHashMap<>(item);
        copy.put("text", menuTexts.render(search.title(), TextForm.FULL));
        searchItems.put(search, copy);
        return true;
    }

    /** Perl: jiveRecentSearchQuery — the remembered searches as items, at most RecentSearches.SHOWN */
    public List<Map<String, Object>> recentSearches() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (RecentSearches.Search search : recentSearches.all()) {
            Map<String, Object> item = searchItems.get(search);
            items.add(item != null ? item : map("text", menuTexts.render(search.title(), TextForm.FULL)));
        }
        return items;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    // =================================================================================================================
    // the nodes of My Music on Jive's home menu
    // =================================================================================================================

    /** Perl: getJiveMenu($client, $baseNode) — the nodes of My Music as entries of Jive's home menu */
    private List<Map<String, Object>> libraryNodes(List<MyMusic.Node> nodes, String baseNode) {
        List<Map<String, Object>> menu = new ArrayList<>();
        for (MyMusic.Node node : nodes) {
            Map<String, Object> goParams = new LinkedHashMap<>();
            goParams.put("menu", 1);
            goParams.putAll(nodeParams(node));

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("text", translations.text(node.name()));
            entry.put("id", node.id());
            entry.put("node", baseNode);
            entry.put("weight", node.weight());
            entry.put("actions", Map.of("go", map("cmd", List.of(BrowseLibraryRequests.QUERY, "items"), "params", goParams)));
            if (node.homeMenuText() != null) entry.put("homeMenuText", translations.text(node.homeMenuText()));
            if (node.icon() != null) entry.put("icon", node.icon());
            menu.add(entry);
        }
        return menu;
    }

    /** The params of a node as Perl registers them (mode and the searchTags; New Music with wantMetadata, a hack for ip3k) */
    static Map<String, Object> nodeParams(MyMusic.Node node) {
        Map<String, Object> p = new LinkedHashMap<>();
        switch (node.ref()) {
            case LibraryRef.Artists a -> {
                p.put("mode", "artists");
                p.putAll(BrowseFilterCodec.params(a.filter()));
            }
            case LibraryRef.Albums a -> {
                p.put("mode", "albums");
                if (a.sort() != null) p.put("sort", a.sort().name().toLowerCase(Locale.ROOT));
                // Perl: including wantMetadata is a hack for ip3k (LMS 8.3.0 outputs it as the string "1")
                if (a.sort() == AlbumSort.NEW) p.put("wantMetadata", "1");
            }
            case LibraryRef.Genres g -> p.put("mode", "genres");
            case LibraryRef.Years y -> p.put("mode", "years");
            case LibraryRef.Folder f -> p.put("mode", "bmf");
            case LibraryRef.Playlists pl -> p.put("mode", "playlists");
            case LibraryRef.Search s -> p.put("mode", "search");
            default -> throw new IllegalStateException("no node: " + node.ref());
        }
        return p;
    }
}
