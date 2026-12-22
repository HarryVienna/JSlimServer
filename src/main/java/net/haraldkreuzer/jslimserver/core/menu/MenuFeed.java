package net.haraldkreuzer.jslimserver.core.menu;

import java.util.List;
import java.util.function.Function;

/**
 * The menu of a plugin (Perl: Slim::Plugin::OPMLBased — tag, feed, weight): either a browsable tree mounted under
 * {@link Node#HOME} or a player setting choice mounted under {@link Node#PLAYER_SETTINGS}. A bean of the working part
 * of a plugin, so it exists only while the plugin is on.
 *
 * @param pluginId   the plugin it belongs to
 * @param tag        the word of its commands, e.g. {@code radiobrowser} (Perl: tag)
 * @param titleToken its title on the menu as a string token
 * @param node       the node of the core it stands in
 * @param weight     its place in the node, small first; the core's entries have the weights of the LMS (My Music 11,
 *                   search 22, favorites 100, settings 1005)
 * @param icon       the path of its icon below the web root; null in {@link Node#PLAYER_SETTINGS}, where none shows
 * @param source     the typed content supplier matching {@link #node}
 */
public record MenuFeed(String pluginId, String tag, String titleToken, Node node, int weight, String icon,
                       Source source) {

    /** Typed content supplier of a plugin menu feed */
    public sealed interface Source {
        /** A browsable feed mounted under {@link Node#HOME} */
        record Browse(Function<MenuContext, BrowseNode.Folder> feed) implements Source {
        }

        /** A player-level choice mounted under {@link Node#PLAYER_SETTINGS} */
        record PlayerChoice(Function<MenuContext, List<HomeEntry.Option>> options) implements Source {
        }
    }

    /** The nodes of the core a plugin can stand in (Perl: the node of a Jive item). */
    public enum Node {
        /** the home menu: the menu opens with the feed as its entries */
        HOME,
        /**
         * the settings of a player: on the display in Settings, at a controller in Advanced Settings (Perl: playerMenu
         * SETTINGS, a jiveSettings item in the node advancedSettings); a feed without options is not shown.
         */
        PLAYER_SETTINGS
    }

    public MenuFeed {
        if (!tag.matches("[a-z][a-z0-9]*")) throw new IllegalArgumentException("not a menu tag: " + tag);
        if (node == Node.HOME && (icon == null || icon.isBlank()))
            throw new IllegalArgumentException("a menu needs an icon: " + tag);
        if (node == Node.HOME && !(source instanceof Source.Browse))
            throw new IllegalArgumentException("home feed must supply BrowseNode.Folder: " + tag);
        if (node == Node.PLAYER_SETTINGS && !(source instanceof Source.PlayerChoice))
            throw new IllegalArgumentException("player setting feed must supply HomeEntry.Option list: " + tag);
    }

    /** Creates a browsable plugin menu mounted under {@link Node#HOME}. */
    public static MenuFeed home(String pluginId, String tag, String titleToken, int weight, String icon,
                                Function<MenuContext, BrowseNode.Folder> feed) {
        return new MenuFeed(pluginId, tag, titleToken, Node.HOME, weight, icon, new Source.Browse(feed));
    }

    /** Creates a player-setting choice mounted under {@link Node#PLAYER_SETTINGS}. */
    public static MenuFeed playerSetting(String pluginId, String tag, String titleToken, int weight,
                                         Function<MenuContext, List<HomeEntry.Option>> options) {
        return new MenuFeed(pluginId, tag, titleToken, Node.PLAYER_SETTINGS, weight, null,
                new Source.PlayerChoice(options));
    }

    /** Evaluates a {@link Node#HOME} feed for the given context. */
    public BrowseNode.Folder browse(MenuContext context) {
        if (source instanceof Source.Browse b) return b.feed().apply(context);
        throw new IllegalStateException("MenuFeed " + tag + " is not a browse feed");
    }

    /** Evaluates a {@link Node#PLAYER_SETTINGS} choice for the given context. */
    public List<HomeEntry.Option> playerOptions(MenuContext context) {
        if (source instanceof Source.PlayerChoice p) {
            List<HomeEntry.Option> opts = p.options().apply(context);
            return opts != null ? opts : List.of();
        }
        throw new IllegalStateException("MenuFeed " + tag + " is not a player setting");
    }
}
