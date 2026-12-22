package net.haraldkreuzer.jslimserver.core.menu;

import java.util.List;
import java.util.function.Supplier;

/**
 * An entry of the home or settings menu on a display player (Perl: Slim::Buttons::Home and Slim::Buttons::Settings):
 * submenus, library nodes, player settings, plugin choices, plugin feeds, or dedicated screens.
 */
public sealed interface HomeEntry extends MenuItem {

    /** A submenu in the home or settings hierarchy */
    record Folder(MenuText title, List<HomeEntry> items) implements HomeEntry {
    }

    /** A plugin feed mounted on the home menu, loaded lazily as a browsable feed when opened */
    record PluginFeed(MenuText title, Supplier<List<BrowseNode>> items) implements HomeEntry {
    }

    /**
     * A node of My Music as an entry of the home menu: it opens the node's list (Perl: the modes of
     * Slim::Menu::BrowseLibrary _addMode in BROWSE_MUSIC and as menu options).
     */
    record LibraryNode(MenuText title, LibraryRef opens) implements HomeEntry {
    }

    /** An entry that shows a setting of the player and changes it (Perl: an INPUT.Choice or INPUT.Bar of the settings) */
    record Setting(PlayerSetting setting) implements HomeEntry {
        @Override
        public MenuText title() {
            return setting.title();
        }
    }

    /**
     * One option of a choice that a plugin offers (Perl: a radio item of a plugin's settings menu): the option in
     * effect is chosen; choosing it runs the action of the plugin with these parameters, the command
     * {@code <plugin> <action> key:value …}.
     *
     * @param plugin the plugin whose action it runs
     * @param action the name of the action
     * @param params its parameters, a record of the action's parameter type
     */
    record Option(MenuText title, boolean chosen, String plugin, String action, Record params) {
    }

    /** A choice among plugin options, one of them in effect (Perl: a plugin's INPUT.List with radio buttons) */
    record Choice(MenuText title, List<Option> options) implements HomeEntry {
        public Choice {
            options = List.copyOf(options);
        }
    }

    /** An entry that opens a screen which is not a menu of this model (Perl: useMode of %home and the settings) */
    record Open(MenuText title, Opens screen) implements HomeEntry {
    }

    /** The screens an {@link Open} entry opens */
    enum Opens {
        /** the play queue (Perl: the mode 'playlist', NOW_PLAYING of the home menu) */
        NOW_PLAYING,
        /** the global search (Perl: Slim::Buttons::GlobalSearch) */
        GLOBAL_SEARCH,
        /** the alarm clock menu (Perl: Slim::Buttons::Alarm) */
        ALARM,
        /** the system information (Perl: Slim::Buttons::Information) */
        INFORMATION,
        /** the favorites (Perl: the mode FAVORITES of Slim::Plugin::Favorites::Plugin) */
        FAVORITES,
        /** the line in: plays it (Perl: the mode of Slim::Plugin::LineIn::Plugin, setMode → updateLineIn) */
        LINE_IN,
        /** the digital inputs: a list of them, play plays one (Perl: Slim::Plugin::DigitalInput::Plugin setMode) */
        DIGITAL_INPUT,
        /** the scheduled rescan and the rescan now (Perl: Slim::Plugin::Rescan setMode) */
        RESCAN,
        /** the mixes of Random Mix and its genres (Perl: Slim::Plugin::RandomPlay::Plugin setMode) */
        RANDOM_MIX,
        /** the servers in the network, to go to another one (Perl: MUSICSOURCE of Slim::Buttons::Settings) */
        MUSIC_SOURCE
    }
}
