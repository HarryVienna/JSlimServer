package net.haraldkreuzer.jslimserver.core.menu;

import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.TestPlugins;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The menus of the plugins: by weight, each of a known plugin, each tag once */
class MenuFeedsTest {

    @TempDir
    Path prefs;

    private Plugins plugins() {
        SettingsStore store = new SettingsStore(prefs,
                Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
        return TestPlugins.of(List.of(plugin("demo"), plugin("other")), List.of(), store);
    }

    private static PluginDescriptor plugin(String id) {
        return new PluginDescriptor(id, "NAME", "DESCRIPTION", "1.0", Optional.empty(), List.of(), true);
    }

    private static MenuFeed feed(String plugin, String tag, MenuFeed.Node node, int weight) {
        return node == MenuFeed.Node.HOME
                ? MenuFeed.home(plugin, tag, "PLUGIN_DEMO", weight, "plugins/Demo/icon.png", context -> null)
                : MenuFeed.playerSetting(plugin, tag, "PLUGIN_DEMO", weight, context -> List.of());
    }

    @Test
    void byWeight_byNode_byPlugin() {
        MenuFeed late = feed("demo", "late", MenuFeed.Node.HOME, 50);
        MenuFeed early = feed("other", "early", MenuFeed.Node.HOME, 10);
        MenuFeed setting = feed("demo", "setting", MenuFeed.Node.PLAYER_SETTINGS, 1);

        MenuFeeds feeds = TestPlugins.menus(plugins(), List.of(late, early, setting));

        assertThat(feeds.all()).containsExactly(setting, early, late);
        assertThat(feeds.in(MenuFeed.Node.HOME)).containsExactly(early, late);
        assertThat(feeds.of("demo")).containsExactly(setting, late);
    }

    @Test
    void aMenuOfAnUnknownPlugin_orATagTwice_isAnError() {
        Plugins plugins = plugins();
        assertThatThrownBy(() -> TestPlugins.menus(plugins, List.of(feed("nobody", "x", MenuFeed.Node.HOME, 1))).all())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TestPlugins.menus(plugins, List.of(feed("demo", "x", MenuFeed.Node.HOME, 1),
                feed("other", "x", MenuFeed.Node.HOME, 2))).all()).isInstanceOf(IllegalStateException.class);
    }

    /** A menu may need the core itself: the menus are read at their first use, not when the core is made */
    @Test
    @SuppressWarnings("unchecked")
    void theMenusAreReadAtTheirFirstUse() {
        ObjectProvider<MenuFeed> beans = mock(ObjectProvider.class);
        when(beans.orderedStream()).thenAnswer(call -> java.util.stream.Stream.of(
                feed("demo", "x", MenuFeed.Node.HOME, 1)));
        MenuFeeds feeds = new MenuFeeds(beans, plugins());
        verifyNoInteractions(beans);

        assertThat(feeds.all()).hasSize(1);
        assertThat(feeds.of("demo")).hasSize(1);
        verify(beans, times(1)).orderedStream();
    }
}
