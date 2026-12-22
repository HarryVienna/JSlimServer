package net.haraldkreuzer.jslimserver.plugins.monitor;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.PluginQuery;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.CpuSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.HostInfo;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.IoSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MemorySample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.ProcessInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link MetricsCollector} ring-buffer retention, {@link StorageInspector} database accounting,
 * {@link ProcessClassifier} labels and {@link MonitorPlugin} descriptor/query wiring.
 */
class MetricsCollectorTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @TempDir
    Path tempDir;

    @Test
    @SuppressWarnings("unchecked")
    void ringBufferTrimsToConfiguredCapacityAndQueryControlsHistoryPayload() throws Exception {
        Path prefs = tempDir.resolve("prefs");
        Path database = tempDir.resolve("db");
        Files.createDirectories(database);
        Files.write(database.resolve("jslimserver.mv.db"), new byte[4096]);
        Files.write(database.resolve("jslimserver.trace.db"), new byte[1024]);

        SettingsStore store = new SettingsStore(prefs, VALIDATOR, event -> { });
        // 5 minutes at 10s interval = 30 samples max
        store.update(MonitorSettings.AREA, s -> s.withSampleIntervalSeconds(10).withHistoryMinutes(5));

        AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.ofEpochSecond(1_700_000_000L));
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return clockRef.get(); }
        };

        AtomicLong counter = new AtomicLong();
        SystemProbe probe = new SystemProbe() {
            @Override public HostInfo hostInfo() {
                return new HostInfo("pi5", "Linux", "aarch64", 4, "25", 120L, true);
            }
            @Override public MetricsSample sample(Instant now) {
                long n = counter.incrementAndGet();
                return new MetricsSample(now.toEpochMilli(),
                        new CpuSample(n, 2.0, 0.5, 0.2, 0.1, 0.1, 48.5),
                        new MemorySample(1_000_000_000L, 4_000_000_000L, 128_000_000L, 256_000_000L, 512_000_000L, 32_000_000L, 20, 3, 15),
                        new IoSample(1000, 2000, 3000, 4000, 500, 250));
            }
            @Override public List<ProcessInfo> inspectProcesses(Instant now) {
                return List.of(new ProcessInfo(100, 1, "server", "JSlimServer", "Java 25", 2.0, 200_000_000L, 500, 250, 20, 120));
            }
        };

        MetricsCollector collector = new MetricsCollector(probe, new StorageInspector(database, store), store, clock, false);
        for (int i = 0; i < 40; i++) {
            clockRef.set(clockRef.get().plusSeconds(10));
            collector.collectNow();
        }

        // Without history: compact live payload
        Map<String, Object> live = collector.queryResult(false);
        assertThat(live).containsKeys("host", "current", "processes", "storage", "sampleIntervalSeconds", "historyMinutes");
        assertThat(live).doesNotContainKey("history");
        MetricsModel.StorageSnapshot storage = (MetricsModel.StorageSnapshot) live.get("storage");
        assertThat(storage.databaseBytes()).isEqualTo(5120L);

        // With history: bounded to maxSamples() = 30, newest sample last
        Map<String, Object> withHistory = collector.queryResult(true);
        List<MetricsSample> samples = (List<MetricsSample>) withHistory.get("history");
        assertThat(samples).hasSize(30);
        assertThat(samples.getLast().cpu().systemPercent()).isEqualTo(41.0);

        // MonitorPlugin wiring
        MonitorPlugin plugin = new MonitorPlugin();
        PluginDescriptor desc = plugin.monitorDescriptor();
        assertThat(desc.id()).isEqualTo("monitor");
        assertThat(desc.enabledByDefault()).isTrue();
        PluginQuery query = plugin.monitorSnapshotQuery(collector);
        assertThat(query.subscribable()).isTrue();
        assertThat(query.query().apply(Map.of("history", "1"))).containsKey("history");

        collector.shutdown();
    }

    @Test
    void processClassifierIdentifiesAllJSlimServerProcessRoles() {
        assertThat(ProcessClassifier.classify(42, 42, "/usr/bin/java", List.of()).role()).isEqualTo("server");
        assertThat(ProcessClassifier.classify(43, 42, "/opt/jslimserver/soloist/soloist",
                List.of("-n", "Wohnzimmer", "-d", "jslim_1")).detail()).isEqualTo("Wohnzimmer");
        assertThat(ProcessClassifier.classify(44, 42, "/opt/jslimserver/soloist/soloist",
                List.of("--type=crashpad-handler")).name()).isEqualTo("soloist (crashpad)");
        assertThat(ProcessClassifier.classify(45, 42, "/usr/bin/ffmpeg",
                List.of("-c:a", "flac", "-f", "flac", "pipe:1")).detail()).isEqualTo("FLAC");
        assertThat(ProcessClassifier.classify(46, 42, "/usr/bin/pw-record",
                List.of("--target", "jslim_abc")).detail()).isEqualTo("jslim_abc");
        assertThat(ProcessClassifier.classify(47, 42, "/usr/bin/wireplumber", List.of()).role()).isEqualTo("audio");
    }
}
