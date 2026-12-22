package net.haraldkreuzer.jslimserver.core.menu.home;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The home menu of a player with a display (Perl: Slim::Buttons::Home — the menu options of %home, chosen and ordered
 * by the player setting menuItem, updateMenu): Now Playing, the music library with the nodes of My Music, the nodes
 * that can stand on the home menu themselves, the search, the settings, the alarm clock, the music source.
 * <p>
 * The menus of the plugins that stand in the node home come in by their weight between the options (the weights the
 * LMS gives these options in the controllers' menu); an option of a plugin opens its menu (Perl: OPMLBased addMenuOption
 * — its feed in the xmlbrowser). Its id is the plugin menu's tag.
 * TODO Perl: PLUGIN_LINE_OUT — it comes with a plugin that needs it.
 */
@Component
public class HomeMenu {

    /**
     * The ids of the options (Perl: the keys of %home) — the values of the LMS setting menuItem, so the inputs and
     * Random Mix keep Perl's plugin names; their texts are the core's tokens below
     */
    public static final String NOW_PLAYING = "NOW_PLAYING";
    public static final String BROWSE_MUSIC = "BROWSE_MUSIC";
    public static final String SETTINGS = "SETTINGS";
    public static final String GLOBAL_SEARCH = "GLOBAL_SEARCH";
    public static final String ALARM = "ALARM";
    public static final String FAVORITES = "FAVORITES";
    public static final String LINE_IN = "PLUGIN_LINE_IN";
    public static final String DIGITAL_INPUT = "PLUGIN_DIGITAL_INPUT";
    public static final String RANDOM_MIX = "PLUGIN_RANDOMPLAY";

    /** The tokens of the names of the line in, the digital input and Random Mix */
    public static final String LINE_IN_TEXT = "LINE_IN";
    public static final String DIGITAL_INPUT_TEXT = "DIGITAL_INPUT";
    public static final String RANDOM_MIX_TEXT = "RANDOMMIX";

    /** Perl: RandomPlay weight — its place among the submenus of BROWSE_MUSIC */
    private static final int RANDOM_MIX_WEIGHT = 60;

    /**
     * The weights of the options, for the place of a plugin's menu among them (Perl: the weights of the same entries in
     * Slim::Control::Jive mainMenu — My Music 11, the search 22, line in and digital input 45, the favorites 100, the
     * settings 1005); an option without one stays where it is
     */
    private static final Map<String, Integer> WEIGHTS = Map.of(NOW_PLAYING, 1, BROWSE_MUSIC, 11,
            GLOBAL_SEARCH, 22, LINE_IN, 45, DIGITAL_INPUT, 45, FAVORITES, 100, ALARM, 1000, SETTINGS, 1005);

    /**
     * An entry of the home menu.
     *
     * @param id   the option's id, as the setting menuItem names it (Perl: the key in %home)
     * @param item what it shows and opens
     */
    public record Entry(String id, HomeEntry item) {
    }

    /** The home menu: its title (Perl: homeheader — by the model) and its entries */
    public record Home(MenuText title, List<Entry> entries) {
    }

    private final MyMusic myMusic;
    private final PlayerSettingsMenu settingsMenu;
    private final PlayerSettingsService settings;
    private final MenuTexts menuTexts;
    private final MenuFeeds menuFeeds;

    public HomeMenu(MyMusic myMusic, PlayerSettingsMenu settingsMenu, PlayerSettingsService settings,
                    MenuTexts menuTexts, MenuFeeds menuFeeds) {
        this.menuTexts = menuTexts;
        this.menuFeeds = menuFeeds;
        this.myMusic = myMusic;
        this.settingsMenu = settingsMenu;
        this.settings = settings;
    }

    /**
     * Perl: updateMenu — the options of the setting menuItem the server has, in its order; an option with a submenu
     * only if the submenu has entries; Now Playing if nothing is left
     */
    public Home home(MenuContext context) {
        Player player = context.player();
        List<Entry> entries = new ArrayList<>();
        for (String id : settings.get(PlayerSettings.AREA, player.id()).homeMenu()) {
            // Perl: more leakage of the LineIn plugin — only with a cable in the line in
            if (id.equals(LINE_IN) && !player.lineInConnected()) continue;
            option(context, id).filter(item -> !(item instanceof HomeEntry.Folder f && f.items().isEmpty()))
                    .ifPresent(item -> entries.add(new Entry(id, item)));
        }
        for (MenuFeed feed : menuFeeds.in(MenuFeed.Node.HOME)) {
            if (entries.stream().anyMatch(e -> e.id().equals(feed.tag()))) continue;   // named by the setting
            int at = 0;
            while (at < entries.size() && WEIGHTS.getOrDefault(entries.get(at).id(), 0) <= feed.weight()) at++;
            entries.add(at, new Entry(feed.tag(), pluginMenu(context, feed)));
        }
        if (entries.isEmpty()) entries.add(new Entry(NOW_PLAYING, nowPlaying()));
        return new Home(MenuText.token(header(player)), entries);
    }

    /**
     * Perl: $home{$id} — the option of this id, also one the player's home menu does not show (jumpToMenu); empty if
     * the server has none of that id
     */
    public Optional<HomeEntry> option(MenuContext context, String id) {
        return Optional.ofNullable(switch (id) {
            case NOW_PLAYING -> nowPlaying();
            // Perl: next if BROWSE_MUSIC && !Slim::Schema::hasLibrary() — Java always has a library
            case BROWSE_MUSIC -> musicLibrary(context);
            case GLOBAL_SEARCH -> new HomeEntry.Open(MenuText.token(GLOBAL_SEARCH), HomeEntry.Opens.GLOBAL_SEARCH);
            case SETTINGS -> settingsMenu.menu(context);
            case ALARM -> new HomeEntry.Open(MenuText.token(ALARM), HomeEntry.Opens.ALARM);
            // Perl: Slim::Plugin::Base initPlugin — the favorites are a menu option of their name (playerMenu HOME)
            case FAVORITES -> new HomeEntry.Open(MenuText.token(FAVORITES), HomeEntry.Opens.FAVORITES);
            // Perl: Slim::Plugin::LineIn::Plugin — a menu option where it is enabled (the player has a line in)
            case LINE_IN -> LineIn.has(context.player())
                    ? new HomeEntry.Open(MenuText.token(LINE_IN_TEXT), HomeEntry.Opens.LINE_IN) : null;
            // Perl: Slim::Plugin::DigitalInput::Plugin — where it is enabled (the player has digital inputs)
            case DIGITAL_INPUT -> DigitalInput.has(context.player())
                    ? new HomeEntry.Open(MenuText.token(DIGITAL_INPUT_TEXT), HomeEntry.Opens.DIGITAL_INPUT) : null;
            // Perl: Slim::Plugin::Base initPlugin — Random Mix is a menu option of its name (a part of the core here)
            case RANDOM_MIX -> randomMix();
            // Perl: _addMode — a node with a homeMenuText is a menu option of its name
            default -> menuFeeds.in(MenuFeed.Node.HOME).stream().filter(feed -> feed.tag().equals(id)).findFirst()
                    .map(feed -> pluginMenu(context, feed))
                    .orElseGet(() -> myMusic.registeredNodes().stream()
                    .filter(node -> node.homeMenuText() != null && node.name().equals(id))
                    .map(node -> (HomeEntry) new HomeEntry.LibraryNode(MenuText.token(node.homeMenuText()), node.ref()))
                    .findFirst().orElse(null));
        });
    }

    /** the menu of a plugin, read when it is opened (Perl: OPMLBased addMenuOption — its feed in the xmlbrowser) */
    private static HomeEntry pluginMenu(MenuContext context, MenuFeed feed) {
        return new HomeEntry.PluginFeed(MenuText.token(feed.titleToken()), () -> feed.browse(context).items());
    }

    private static HomeEntry nowPlaying() {
        return new HomeEntry.Open(MenuText.token(NOW_PLAYING), HomeEntry.Opens.NOW_PLAYING);
    }

    /**
     * Perl: BROWSE_MUSIC with the submenus of _addMode and of RandomPlay (playerMenu BROWSE_MUSIC) — by their weight,
     * then by name (Home createList, weighted)
     */
    private HomeEntry.Folder musicLibrary(MenuContext context) {
        List<Submenu> submenus = new ArrayList<>();
        for (MyMusic.Node node : myMusic.nodes(context)) {
            submenus.add(new Submenu(node.weight(), node.name(),
                    new HomeEntry.LibraryNode(MenuText.token(node.name()), node.ref())));
        }
        submenus.add(new Submenu(RANDOM_MIX_WEIGHT, RANDOM_MIX_TEXT, randomMix()));
        List<HomeEntry> items = submenus.stream()
                .sorted(Comparator.comparingInt(Submenu::weight).thenComparing(
                        submenu -> menuTexts.render(MenuText.token(submenu.name()), TextForm.FULL).toLowerCase(Locale.ROOT)))
                .map(Submenu::item)
                .toList();
        return new HomeEntry.Folder(MenuText.token(BROWSE_MUSIC), items);
    }

    /** A submenu of BROWSE_MUSIC: its weight, the token of its name, what it opens */
    private record Submenu(int weight, String name, HomeEntry item) {
    }

    private static HomeEntry randomMix() {
        return new HomeEntry.Open(MenuText.token(RANDOM_MIX_TEXT), HomeEntry.Opens.RANDOM_MIX);
    }

    /** Perl: homeheader — the title of the home menu by the player's class (no SLIMP3 here) */
    private static String header(Player player) {
        return player.profile().home().title();
    }
}
