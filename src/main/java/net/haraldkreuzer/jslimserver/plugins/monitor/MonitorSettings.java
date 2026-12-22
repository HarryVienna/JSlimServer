package net.haraldkreuzer.jslimserver.plugins.monitor;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

/**
 * Global settings for the server monitor plugin, stored in {@code prefs/plugins/monitor.yaml}.
 */
@With
public record MonitorSettings(
        @Label("PLUGIN_MONITOR_SAMPLE_INTERVAL") @Help("PLUGIN_MONITOR_SAMPLE_INTERVAL_DESC") @Min(1) @Max(10)
        int sampleIntervalSeconds,
        @Label("PLUGIN_MONITOR_HISTORY_MINUTES") @Help("PLUGIN_MONITOR_HISTORY_MINUTES_DESC") @Min(5) @Max(240)
        int historyMinutes
) {

    public static final MonitorSettings DEFAULTS = new MonitorSettings(2, 60);

    public static final SettingsArea.Global<MonitorSettings> AREA =
            new SettingsArea.Global<>("plugins/monitor", MonitorSettings.class, DEFAULTS);

    public int maxSamples() {
        return Math.max(10, (historyMinutes * 60) / Math.max(1, sampleIntervalSeconds));
    }
}
