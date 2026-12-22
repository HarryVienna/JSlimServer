package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The alarm's area of settings per player, opened at the player's HELO (core.player PlayerSettingsService). */
@Configuration
public class AlarmAreas {

    @Bean
    public SettingsArea.PerPlayer<AlarmSettings> alarmSettingsArea() {
        return AlarmSettings.AREA;
    }
}
