package net.haraldkreuzer.jslimserver.plugins.monitor;

import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.HostInfo;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.ProcessInfo;

import java.time.Instant;
import java.util.List;

/**
 * Platform-specific sampling strategy for server utilization and JSlimServer processes.
 */
interface SystemProbe {

    HostInfo hostInfo();

    MetricsSample sample(Instant now);

    List<ProcessInfo> inspectProcesses(Instant now);
}
