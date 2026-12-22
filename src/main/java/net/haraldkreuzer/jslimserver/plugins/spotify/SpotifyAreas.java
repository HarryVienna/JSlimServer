package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the per-player Spotify Connect settings area when the plugin is active.
 */
@ConditionalOnPlugin(value = SpotifyPlugin.ID, enabledByDefault = SpotifyPlugin.ENABLED_BY_DEFAULT)
@Configuration
public class SpotifyAreas {

    @Bean
    public SettingsArea.PerPlayer<PlayerSpotifySettings> playerSpotifySettingsArea() {
        return PlayerSpotifySettings.AREA;
    }
}
