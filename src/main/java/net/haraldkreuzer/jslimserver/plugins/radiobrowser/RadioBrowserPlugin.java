package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Optional;

/**
 * The radio directory Radio Browser (https://www.radio-browser.info) as a plugin: its menu in the node of the radios, its settings, the protocol radiobrowser://.
 * The descriptor is always loaded; the working beans only while the plugin is on.
 */
@Configuration
public class RadioBrowserPlugin {

    public static final String ID = "radiobrowser";
    public static final boolean ENABLED_BY_DEFAULT = true;

    /** its own version (no LMS plugin; shown in the system information) */
    public static final String VERSION = "1.0";

    @Bean
    public PluginDescriptor radioBrowserDescriptor() {
        return new PluginDescriptor(ID, "PLUGIN_RADIOBROWSER_MODULE_NAME", "PLUGIN_RADIOBROWSER_DESC", VERSION,
                Optional.empty(), List.of(RadioBrowserSettings.AREA), ENABLED_BY_DEFAULT);
    }

    /** its menu: "Radio" on the home menu, where the LMS has its radio (weight 20, after My Music 11) */
    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public MenuFeed radioBrowserMenuFeed(RadioBrowserMenu menu) {
        return MenuFeed.home(ID, "radiobrowser", "PLUGIN_RADIOBROWSER_MENU", 20,
                "plugins/RadioBrowser/html/images/radio.png", menu::menu);
    }
}
