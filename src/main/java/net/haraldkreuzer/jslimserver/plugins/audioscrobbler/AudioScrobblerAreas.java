package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the per-player AudioScrobbler settings area so {@code PlayerSettingsService} opens it at the player's HELO.
 */
@ConditionalOnPlugin(value = AudioScrobblerPlugin.ID,
        enabledByDefault = AudioScrobblerPlugin.ENABLED_BY_DEFAULT)
@Configuration
public class AudioScrobblerAreas {

    @Bean
    public SettingsArea.PerPlayer<PlayerScrobblerSettings> playerScrobblerSettingsArea() {
        return PlayerScrobblerSettings.AREA;
    }
}