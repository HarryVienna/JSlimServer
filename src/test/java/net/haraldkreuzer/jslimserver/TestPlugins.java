package net.haraldkreuzer.jslimserver;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.plugin.PluginAction;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.PluginQuery;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The plugins of a test: these descriptors, actions, queries and menus as the beans of the server */
public final class TestPlugins {

    private TestPlugins() {
    }

    public static Plugins of(List<PluginDescriptor> descriptors, List<PluginAction<?>> actions,
                             SettingsStore settings) {
        return of(descriptors, actions, List.of(), settings);
    }

    public static Plugins of(List<PluginDescriptor> descriptors, List<PluginAction<?>> actions,
                             List<PluginQuery> queries, SettingsStore settings) {
        return new Plugins(beans(descriptors), beans(actions), beans(queries), settings);
    }

    /** the menus of the plugins of a test */
    public static MenuFeeds menus(Plugins plugins, List<MenuFeed> feeds) {
        return new MenuFeeds(beans(feeds), plugins);
    }

    /** The beans of a type as Spring gives them, in this order */
    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> beans(List<T> beans) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(call -> beans.stream());
        return provider;
    }
}
