package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The core's areas of settings per player — {@link PlayerSettingsService} opens each at the player's HELO, with the
 * alarm's (core.alarm AlarmAreas).
 */
@Configuration
public class PlayerAreas {

    @Bean
    public SettingsArea.PerPlayer<PlayerSettings> playerSettingsArea() {
        return PlayerSettings.AREA;
    }
}
