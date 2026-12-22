package net.haraldkreuzer.jslimserver.plugins.monitor;

import jakarta.annotation.PreDestroy;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSnapshot;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.ProcessInfo;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.StorageSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodically samples server utilization and JSlimServer processes into a fixed-size in-memory ring buffer.
 * Zero database writes and zero work on player mailboxes.
 */
@Component
@ConditionalOnPlugin(value = MonitorPlugin.ID, enabledByDefault = MonitorPlugin.ENABLED_BY_DEFAULT)
public class MetricsCollector {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetricsCollector.class);

    private final SystemProbe probe;
    private final StorageInspector storageInspector;
    private final SettingsStore settingsStore;
    private final Clock clock;

    private final Object bufferLock = new Object();
    private final Deque<MetricsSample> history = new ArrayDeque<>();
    private volatile MetricsSnapshot latest;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("server-monitor").factory());
    private final AtomicBoolean closed = new AtomicBoolean();
    private ScheduledFuture<?> task;

    @Autowired
    public MetricsCollector(@Value("${jslimserver.db-dir}") Path databaseDir, SettingsStore settingsStore) {
        this(LinuxSystemProbe.isLinux() ? new LinuxSystemProbe() : new JvmSystemProbe(),
                new StorageInspector(databaseDir, settingsStore), settingsStore, Clock.systemUTC(), true);
    }

    MetricsCollector(SystemProbe probe, StorageInspector storageInspector, SettingsStore settingsStore,
                     Clock clock, boolean autoSchedule) {
        this.probe = probe;
        this.storageInspector = storageInspector;
        this.settingsStore = settingsStore;
        this.clock = clock;
        collectNow();
        if (autoSchedule) {
            scheduleSampling(settingsStore.get(MonitorSettings.AREA));
        }
    }

    @EventListener
    public void onSettingsChanged(SettingsChanged.Global<MonitorSettings> event) {
        if (closed.get()) return;
        synchronized (bufferLock) {
            trimHistory(event.after().maxSamples());
        }
        scheduleSampling(event.after());
    }

    @PreDestroy
    public void shutdown() {
        if (!closed.compareAndSet(false, true)) return;
        scheduler.shutdownNow();
    }

    /** Takes one immediate measurement and appends it to the ring buffer. */
    void collectNow() {
        try {
            Instant now = clock.instant();
            MonitorSettings settings = settingsStore.get(MonitorSettings.AREA);
            MetricsSample sample = probe.sample(now);
            List<ProcessInfo> processes = probe.inspectProcesses(now);
            StorageSnapshot storage = storageInspector.inspect(now);
            MetricsSnapshot snapshot = new MetricsSnapshot(
                    probe.hostInfo(), sample, processes, storage,
                    settings.sampleIntervalSeconds(), settings.historyMinutes());
            synchronized (bufferLock) {
                history.addLast(sample);
                trimHistory(settings.maxSamples());
                latest = snapshot;
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to sample server metrics: {}", e.getMessage());
        }
    }

    /** Builds the structured query payload for {@code monitor snapshot [history:1]}. */
    public Map<String, Object> queryResult(boolean includeHistory) {
        MetricsSnapshot snapshot;
        List<MetricsSample> samples = List.of();
        synchronized (bufferLock) {
            if (latest == null) collectNow();
            snapshot = latest;
            if (includeHistory) {
                samples = List.copyOf(history);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (snapshot != null) {
            out.put("host", snapshot.host());
            out.put("current", snapshot.current());
            out.put("processes", snapshot.processes());
            out.put("storage", snapshot.storage());
            out.put("sampleIntervalSeconds", snapshot.sampleIntervalSeconds());
            out.put("historyMinutes", snapshot.historyMinutes());
        }
        if (includeHistory) {
            out.put("history", samples);
        }
        return out;
    }

    private synchronized void scheduleSampling(MonitorSettings settings) {
        if (closed.get()) return;
        if (task != null) task.cancel(false);
        long intervalMs = Math.max(1000L, settings.sampleIntervalSeconds() * 1000L);
        task = scheduler.scheduleAtFixedRate(this::collectNow, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    private void trimHistory(int maxSamples) {
        while (history.size() > maxSamples) {
            history.removeFirst();
        }
    }
}
