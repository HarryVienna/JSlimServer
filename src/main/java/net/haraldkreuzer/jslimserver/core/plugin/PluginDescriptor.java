package net.haraldkreuzer.jslimserver.core.plugin;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.util.List;
import java.util.Optional;

/**
 * What a plugin tells the server about itself (Perl: install.xml and Slim::Plugin::Base). A plugin declares it as a
 * bean that is always there, also when the plugin is off. Its actions and menus are beans of their own
 * ({@link PluginAction}, {@link MenuFeed}).
 *
 * @param id               the plugin's id, lowercase letters and digits: the name of its settings ({@code
 *                         plugins/<id>}), its commands and its entry in {@code plugins.enabled/disabled}
 * @param nameToken        its name as a string token (Perl: install.xml name)
 * @param descriptionToken what it does as a string token (Perl: install.xml description)
 * @param version          its own version, shown in the system information (Perl: install.xml version)
 * @param icon            the path of its icon below the web root, empty: none
 * @param settings         its settings areas, server-wide and per player
 * @param enabledByDefault on until the user switches it off (Perl: install.xml defaultState) — the same value as
 *                         {@link ConditionalOnPlugin#enabledByDefault()} on its beans, from one constant of the plugin
 */
public record PluginDescriptor(String id, String nameToken, String descriptionToken, String version,
                               Optional<String> icon, List<SettingsArea<?>> settings, boolean enabledByDefault) {

    public PluginDescriptor {
        if (id == null || !id.matches("[a-z0-9]+")) throw new IllegalArgumentException("not a plugin id: " + id);
        if (version == null || version.isBlank()) throw new IllegalArgumentException("plugin " + id + " without a version");
        settings = List.copyOf(settings);
        for (SettingsArea<?> area : settings) {
            if (!area.id().equals("plugins/" + id))
                throw new IllegalArgumentException("the settings of plugin " + id + " are plugins/" + id + ", not "
                        + area.id());
        }
    }
}
