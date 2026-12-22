package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.home.HomeMenu;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The home menu on a player's display (Perl: Slim::Buttons::Home): the mode "home" with its list on top (INPUT.List),
 * a list per submenu (the music library, the settings and their groups), the overlay arrow on every entry; right
 * opens, play and add pass back to "home", where they go right — add on Now Playing clears the queue instead (Bug
 * 8929). Also the common functions that lead into it: home, menu_*, browse, globalsearch (Perl:
 * Slim::Buttons::Common %functions).
 */
@Component
public class HomeScreens {

    private static final Logger LOGGER = LoggerFactory.getLogger(HomeScreens.class);

    /** The names the button maps know the screens by */
    public static final String NAME = "home";
    private static final String LIST = "INPUT.List";
    private static final String CHOICE = "INPUT.Choice";
    /** Perl: curSelection of depth "" — the key the selection of the home menu is remembered by */
    private static final String ROOT = "home";

    private final HomeMenu homeMenu;
    private final Widgets widgets;
    private final MenuScreens menuScreens;
    private final SettingScreens settingScreens;
    private final AlarmMenu alarmMenu;
    private final RescanScreens rescanScreens;
    private final RandomMixMenu randomMixMenu;
    private final NowPlaying nowPlaying;
    private final PlayerControl control;
    private final Translations translations;
    private final MenuTexts menuTexts;
    private final LineIn lineIn;
    private final DigitalInput digitalInput;
    private final Players players;
    private final MusicSourceMenu musicSourceMenu;

    /** Perl: the modeParam HOME-MENU — the lists of the home menu, and the global search pushed by its function */
    private final Set<Screen> homeLists = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<Screen> globalSearches = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Perl: mode FAVORITES — the lists of the favorites opened from the home menu or the button */
    private final Set<Screen> favoriteLists = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public HomeScreens(HomeMenu homeMenu, Widgets widgets, MenuScreens menuScreens, SettingScreens settingScreens,
                       AlarmMenu alarmMenu, RescanScreens rescanScreens, RandomMixMenu randomMixMenu, NowPlaying nowPlaying, PlayerControl control,
                       Translations translations, MenuTexts menuTexts, LineIn lineIn,
                       DigitalInput digitalInput, Players players, MusicSourceMenu musicSourceMenu) {
        this.musicSourceMenu = musicSourceMenu;
        this.menuTexts = menuTexts;
        this.lineIn = lineIn;
        this.digitalInput = digitalInput;
        this.players = players;
        this.translations = translations;
        this.homeMenu = homeMenu;
        this.widgets = widgets;
        this.menuScreens = menuScreens;
        this.settingScreens = settingScreens;
        this.alarmMenu = alarmMenu;
        this.rescanScreens = rescanScreens;
        this.randomMixMenu = randomMixMenu;
        this.nowPlaying = nowPlaying;
        this.control = control;
    }

    // =================================================================================================================
    // the home menu
    // =================================================================================================================

    /**
     * Perl: setMode($client, 'home') and Home::jump($client, $item) — the home menu alone on the stack, at the entry of
     * this id (the first entry if it has none); without an id at the entry selected last
     */
    public void show(Player player, String item) {
        ScreenStack.of(player).set(new Home(player, item));
    }

    /** Perl: the mode 'home' — it pushes its list when it is entered; play and add of the lists come back to it */
    private final class Home implements Screen {

        private final Player player;
        private final String jump;

        Home(Player player, String jump) {
            this.player = player;
            this.jump = jump;
        }

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public void entered(Move how) {
            ScreenStack.of(player).push(root(player, jump));
        }

        /** Perl: %functions of Slim::Buttons::Home — play goes right, add too, on Now Playing it clears the queue */
        @Override
        public boolean button(String function) {
            String base = function.contains("_") ? function.substring(0, function.indexOf('_')) : function;
            if (!base.equals("play") && !base.equals("add")) return false;
            Optional<Screen> top = ScreenStack.of(player).top();
            if (top.isEmpty() || !(top.get() instanceof ChoiceList<?> list)) return true;
            if (base.equals("add") && list.selected() instanceof HomeMenu.Entry e
                    && HomeMenu.NOW_PLAYING.equals(e.id())) {
                Display.of(player).ifPresent(d -> d.showBriefly(
                        DisplayParts.ofPhysicalOnly("", translations.text(player.profile(), "CLEARING_PLAYLIST")), 0));
                control.execute(player.id(), new PlayerCommand.Clear());
            } else {
                list.exit("right");
            }
            return true;
        }
    }

    /** Perl: the INPUT.List of the home menu — its title by the model, the count, the arrow; left at the top bumps */
    private Screen root(Player player, String jump) {
        HomeMenu.Home home = homeMenu.home(new MenuContext(player, false));
        List<HomeMenu.Entry> entries = home.entries();
        String header = menuTexts.render(home.title(), TextForm.of(player.profile()));
        ChoiceList<HomeMenu.Entry> list = widgets.choiceList(player, LIST, entries)
                .header(() -> header)
                .label(e -> menuTexts.render(e.item().title(), TextForm.of(player.profile())))
                .overlay(e -> arrow(player))
                .count()
                .parentMode(NAME)
                .blockPop(true)
                .remember(ROOT, HomeMenu.Entry::id);
        if (jump != null) {
            // Perl: jump — the entry of the id, else the first one; it is curSelection, kept for the next time
            HomeMenu.Entry target = entries.stream().filter(e -> e.id().equals(jump)).findFirst()
                    .orElse(entries.getFirst());
            list.initial(e -> e == target);
            ScreenStack.of(player).remember(ROOT, target.id());
        }
        list.onRight(e -> {
            if (e != null) open(player, e.item(), ROOT + "-" + e.id());
        });
        homeLists.add(list);
        return list;
    }

    /** Perl: getNextList and the INPUT.List of a submenu — header its name, the count, the arrow */
    private Screen submenu(Player player, HomeEntry.Folder folder, String depth) {
        String header = menuTexts.render(folder.title(), TextForm.of(player.profile()));
        ChoiceList<HomeEntry> list = widgets.choiceList(player, LIST, folder.items())
                .header(() -> header)
                .label(item -> menuTexts.render(item.title(), TextForm.of(player.profile())))
                .overlay(item -> arrow(player))
                .count()
                .parentMode(NAME)
                .remember(depth, item -> menuTexts.render(item.title(), TextForm.of(player.profile())));
        list.onRight(item -> {
            if (item != null) open(player, item, depth + "-" + menuTexts.render(item.title(),
                    TextForm.of(player.profile())));
        });
        homeLists.add(list);
        return list;
    }

    private static Overlay arrow(Player player) {
        return Overlay.text(Display.of(player).map(d -> d.symbols("rightarrow")).orElse(null));
    }

    /** Perl: homeExitHandler RIGHT — a submenu, else the mode of the entry */
    private void open(Player player, HomeEntry item, String depth) {
        String title = menuTexts.render(item.title(), TextForm.of(player.profile()));
        switch (item) {
            // Perl: OPMLBased addSubMenu — load plugin feeds (which may do network I/O) off the player's mailbox
            case HomeEntry.PluginFeed feed -> menuScreens.openLazyBrowse(player, feed.title(), feed.items(), null);
            case HomeEntry.Folder f -> ScreenStack.of(player).push(submenu(player, f, depth));
            case HomeEntry.LibraryNode n -> ScreenStack.of(player).push(menuScreens.node(player, n.opens(), title));
            case HomeEntry.Setting s -> ScreenStack.of(player).push(settingScreens.screen(player, s.setting()));
            case HomeEntry.Choice c -> ScreenStack.of(player).push(settingScreens.choice(player, c));
            case HomeEntry.Open o -> ScreenStack.of(player).push(open(player, o.screen()));
        }
    }

    /** The screen an Open entry opens */
    private Screen open(Player player, HomeEntry.Opens screen) {
        return switch (screen) {
            case NOW_PLAYING -> nowPlaying.screen(player);
            case GLOBAL_SEARCH -> globalSearch(player);
            case ALARM -> alarmMenu.screen(player);
            case INFORMATION -> menuScreens.information(player);
            case FAVORITES -> favorites(player);
            case LINE_IN -> lineIn(player);
            case DIGITAL_INPUT -> digitalInputs(player);
            case RESCAN -> rescanScreens.screen(player);
            case RANDOM_MIX -> randomMixMenu.screen(player);
            case MUSIC_SOURCE -> musicSourceMenu.screen(player);
        };
    }

    /**
     * Perl: Slim::Plugin::DigitalInput::Plugin setMode — INPUT.Choice of the inputs with the header "Digital Input" and
     * the count, the note symbol; play plays one
     */
    private Screen digitalInputs(Player player) {
        String header = translations.text(player.profile(), HomeMenu.DIGITAL_INPUT_TEXT);
        return widgets.choiceList(player, CHOICE, List.of(DigitalInput.Input.values()))
                .header(() -> header)
                .label(input -> translations.text(player.profile(), input.token()))
                .overlay(input -> Overlay.text(Display.of(player).map(d -> d.symbols("notesymbol")).orElse(null)))
                .count()
                // Perl: modeName 'Digital Input Plugin' — INPUT.Choice comes back at the input chosen last
                .remember("Digital Input Plugin", DigitalInput.Input::id)
                .onPlay((input, arg) -> digitalInput.play(player, input));
    }

    /**
     * Perl: Slim::Plugin::LineIn::Plugin setMode — play the line in, then the list "Line In in use" with the header
     * "Line In" (INPUT.List, modeName 'Line In Plugin')
     */
    private Screen lineIn(Player player) {
        lineIn.play(player);
        String header = translations.text(player.profile(), HomeMenu.LINE_IN_TEXT);
        return widgets.choiceList(player, LIST, List.of(translations.text(player.profile(), "LINE_IN_IN_USE")))
                .header(() -> header)
                .label(text -> text);
    }

    /**
     * Perl: Slim::Buttons::Home::updateMenu — the options of the home menu again (Line In comes and goes with its
     * cable): on the home menu's own list (the stack is home and its list) the list gets them, which shows at the next
     * redraw; deeper in, the screen is drawn again ($client->update)
     */
    @EventListener
    public void on(PlayerEvent.LineInPlugged event) {
        players.connected(event.playerId()).filter(player -> Display.of(player).isPresent())
                .ifPresent(this::updateMenu);
    }

    @SuppressWarnings("unchecked")
    private void updateMenu(Player player) {
        List<Screen> stack = ScreenStack.of(player).all();
        if (stack.size() > 2) {
            ScreenStack.of(player).refresh();
            return;
        }
        ScreenStack.of(player).top().filter(homeLists::contains)
                .filter(top -> top instanceof ChoiceList<?> list && !list.items().isEmpty()
                        && list.items().getFirst() instanceof HomeMenu.Entry)
                .ifPresent(top -> ((ChoiceList<HomeMenu.Entry>) top)
                        .items(homeMenu.home(new MenuContext(player, false)).entries()));
    }

    private Screen favorites(Player player) {
        Screen screen = menuScreens.favorites(player);
        favoriteLists.add(screen);
        return screen;
    }

    private Screen globalSearch(Player player) {
        Screen search = menuScreens.globalSearch(player);
        globalSearches.add(search);
        return search;
    }

    // =================================================================================================================
    // the common functions into the home menu — Perl: Slim::Buttons::Common %functions
    // =================================================================================================================

    /** Perl: the modeParam HOME-MENU — a list of the home menu is shown */
    private boolean inHomeMenu(Player player) {
        return ScreenStack.of(player).top().map(homeLists::contains).orElse(false);
    }

    /**
     * Perl: 'home', 'menu', 'browse', 'globalsearch', 'favorites' (and 'search', which comes with another building
     * block); false if the function is none of them
     */
    public boolean function(Player player, String function) {
        int underscore = function.indexOf('_');
        String base = underscore > 0 ? function.substring(0, underscore) : function;
        switch (base) {
            case "home" -> home(player);
            case "menu" -> menu(player, function);
            case "browse" -> browse(player);
            case "globalsearch" -> globalSearchFunction(player);
            case "favorites" -> favoritesFunction(player);
            // TODO Perl: the 'search' mode (Slim::Buttons::Search)
            case "search" -> LOGGER.info("{}: '{}' comes with the search mode", player.id(), function);
            default -> {
                return false;
            }
        }
        return true;
    }

    /**
     * Perl: 'favorites' without an argument — unless the favorites are shown: the home menu at FAVORITES, and the
     * favorites pushed from the left
     */
    private void favoritesFunction(Player player) {
        if (ScreenStack.of(player).top().map(favoriteLists::contains).orElse(false)) return;
        show(player, HomeMenu.FAVORITES);
        ScreenStack.of(player).push(favorites(player));
    }

    /**
     * Perl: 'home' — in the home menu: to Now Playing, else to the home menu.
     * TODO Perl: the pushLeft/pushRight animation with the old and new lines and the screen2 handling
     */
    private void home(Player player) {
        if (inHomeMenu(player)) {
            show(player, HomeMenu.NOW_PLAYING);
            ScreenStack.of(player).push(nowPlaying.screen(player));
        } else {
            show(player, null);
        }
    }

    /**
     * Perl: 'menu' — the menu buttons of some remotes: home, then the menu of the button, the home menu at its entry.
     * menu_settings opens no mode (Perl pushes the mode 'settings', which is not registered) and selects Settings;
     * menu_synchronize the same (synchronizing is not in scope); menu_plugins comes with the plugins.
     */
    private void menu(Player player, String button) {
        String jump = ScreenStack.of(player).top().filter(homeLists::contains)
                .map(top -> top instanceof ChoiceList<?> l && l.selected() instanceof HomeMenu.Entry e ? e.id() : "")
                .orElse(null);
        LibraryRef browse = switch (button) {
            case "menu_browse_genre" -> new LibraryRef.Genres(LibraryFilter.NONE, null);
            case "menu_browse_artist" -> new LibraryRef.Artists(LibraryFilter.NONE, null);
            case "menu_browse_album" -> new LibraryRef.Albums(LibraryFilter.NONE, null, null);
            case "menu_browse_song" -> new LibraryRef.Tracks(LibraryFilter.NONE, TrackSort.ALBUMTRACK, null);
            case "menu_browse_music" -> new LibraryRef.Folder(LibraryFilter.NONE);
            case "menu_browse_playlists" -> new LibraryRef.Playlists(LibraryFilter.NONE, null);
            default -> null;
        };
        switch (button) {
            case "menu_playlist" -> jump = HomeMenu.NOW_PLAYING;
            case "menu_settings", "menu_synchronize" -> jump = HomeMenu.SETTINGS;
            case "menu_plugins" -> {
                LOGGER.info("{}: '{}' comes with the plugins", player.id(), button);
                jump = "PLUGINS";
            }
            default -> {
                if (browse != null) jump = null;
            }
        }
        show(player, jump);
        if (button.equals("menu_playlist")) ScreenStack.of(player).push(nowPlaying.screen(player));
        if (browse != null) ScreenStack.of(player).push(menuScreens.node(player, browse, title(player, button)));
    }

    /** Perl: the name of the list a menu_browse_* button opens (BrowseLibrary setMode with its name) */
    private String title(Player player, String button) {
        return menuTexts.render(MenuText.token(switch (button) {
            case "menu_browse_genre" -> "BROWSE_BY_GENRE";
            case "menu_browse_artist" -> "BROWSE_BY_ARTIST";
            case "menu_browse_album" -> "BROWSE_BY_ALBUM";
            case "menu_browse_song" -> "BROWSE_BY_SONG";
            case "menu_browse_music" -> "BROWSE_MUSIC_FOLDER";
            default -> "SAVED_PLAYLISTS";
        }), TextForm.of(player.profile()));
    }

    /**
     * Perl: 'browse' — repeated presses step through the music library; else home at the music library and into it
     * (Home::jumpToMenu, also when the home menu does not show it). Java always has a library (Perl: hasLibrary, else
     * bumpRight).
     */
    private void browse(Player player) {
        Optional<Screen> top = ScreenStack.of(player).top();
        if (top.isPresent() && homeLists.contains(top.get()) && top.get() instanceof ChoiceList<?> list
                && !list.items().isEmpty() && list.items().getFirst() instanceof HomeEntry.LibraryNode) {
            list.button("down");
            return;
        }
        show(player, HomeMenu.BROWSE_MUSIC);
        homeMenu.option(new MenuContext(player, false), HomeMenu.BROWSE_MUSIC)
                .ifPresent(item -> open(player, item, ROOT + "-" + HomeMenu.BROWSE_MUSIC));
    }

    /** Perl: 'globalsearch' — home (at the first entry) and into the search, unless it is shown */
    private void globalSearchFunction(Player player) {
        if (ScreenStack.of(player).top().map(globalSearches::contains).orElse(false)) return;
        show(player, "globalsearch");
        ScreenStack.of(player).push(globalSearch(player));
    }
}
