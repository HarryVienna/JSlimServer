package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The menus the plugins add (Perl: the OPMLBased plugins' menus): the {@link MenuFeed} beans of the loaded plugins —
 * a plugin that is not loaded has no beans —, by weight. Each belongs to a plugin the server knows, each has its own
 * tag.
 */
@Component
public class MenuFeeds {

    private final ObjectProvider<MenuFeed> beans;
    private final Plugins plugins;
    /** Read at the first use: a menu may need the core itself */
    private volatile List<MenuFeed> feeds;

    public MenuFeeds(ObjectProvider<MenuFeed> beans, Plugins plugins) {
        this.beans = beans;
        this.plugins = plugins;
    }

    private List<MenuFeed> feeds() {
        List<MenuFeed> known = feeds;
        if (known == null) {
            List<MenuFeed> all = beans.orderedStream().toList();
            Set<String> tags = new HashSet<>();
            for (MenuFeed feed : all) {
                if (plugins.find(feed.pluginId()).isEmpty())
                    throw new IllegalStateException("menu " + feed.tag() + " of an unknown plugin " + feed.pluginId());
                if (!tags.add(feed.tag())) throw new IllegalStateException("two menus with the tag " + feed.tag());
            }
            known = all.stream().sorted(Comparator.comparingInt(MenuFeed::weight).thenComparing(MenuFeed::tag))
                    .toList();
            feeds = known;
        }
        return known;
    }

    /** the menus of all loaded plugins, by weight */
    public List<MenuFeed> all() {
        return feeds();
    }

    /** the menus that stand in a node of the core, by weight */
    public List<MenuFeed> in(MenuFeed.Node node) {
        return feeds().stream().filter(feed -> feed.node() == node).toList();
    }

    /** the menus of one plugin, none while it is not loaded */
    public List<MenuFeed> of(String pluginId) {
        return feeds().stream().filter(feed -> feed.pluginId().equals(pluginId)).toList();
    }
}
