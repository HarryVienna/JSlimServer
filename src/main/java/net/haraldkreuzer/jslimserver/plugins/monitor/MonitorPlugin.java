package net.haraldkreuzer.jslimserver.plugins.monitor;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.PluginQuery;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Optional;

/**
 * Server utilization &amp; process monitor plugin ({@code plugins.monitor}, enabled by default).
 * Exposes live CPU, memory, I/O, storage and JSlimServer process tree metrics via {@link PluginQuery}.
 */
@Configuration
public class MonitorPlugin {

    public static final String ID = "monitor";
    public static final boolean ENABLED_BY_DEFAULT = true;
    public static final String VERSION = "1.0";

    @Bean
    public PluginDescriptor monitorDescriptor() {
        return new PluginDescriptor(
                ID,
                "PLUGIN_MONITOR_MODULE_NAME",
                "PLUGIN_MONITOR_DESC",
                VERSION,
                Optional.empty(),
                List.of(MonitorSettings.AREA),
                ENABLED_BY_DEFAULT);
    }

    @Bean
    @ConditionalOnPlugin(value = ID, enabledByDefault = ENABLED_BY_DEFAULT)
    public PluginQuery monitorSnapshotQuery(MetricsCollector collector) {
        return new PluginQuery(
                ID,
                "snapshot",
                true,
                params -> collector.queryResult("1".equals(params.get("history"))));
    }
}
