package net.haraldkreuzer.jslimserver.plugins.monitor;

import java.util.List;

/**
 * Immutable data model for live server utilization metrics and JSlimServer process snapshots.
 */
public final class MetricsModel {

    private MetricsModel() {
    }

    public record HostInfo(
            String hostname,
            String osName,
            String osArch,
            int cpuCores,
            String javaVersion,
            long uptimeSeconds,
            boolean linuxMetrics) {
    }

    public record CpuSample(
            double systemPercent,
            double processPercent,
            double iowaitPercent,
            double load1,
            double load5,
            double load15,
            Double temperatureCelsius) {
    }

    public record MemorySample(
            long systemUsedBytes,
            long systemTotalBytes,
            long heapUsedBytes,
            long heapCommittedBytes,
            long heapMaxBytes,
            long nonHeapUsedBytes,
            int threadCount,
            long gcCount,
            long gcTimeMs) {
    }

    public record IoSample(
            long diskReadBps,
            long diskWriteBps,
            long netRxBps,
            long netTxBps,
            long processReadBps,
            long processWriteBps) {
    }

    public record MetricsSample(
            long timestampMs,
            CpuSample cpu,
            MemorySample memory,
            IoSample io) {
    }

    public record StorageMount(
            String label,
            String path,
            long freeBytes,
            long totalBytes) {
    }

    public record StorageSnapshot(
            long databaseBytes,
            List<StorageMount> mounts) {
        public StorageSnapshot {
            mounts = List.copyOf(mounts);
        }
    }

    public record ProcessInfo(
            long pid,
            long parentPid,
            String role,
            String name,
            String detail,
            double cpuPercent,
            long memoryBytes,
            long ioReadBps,
            long ioWriteBps,
            int threads,
            long uptimeSeconds) {
    }

    public record MetricsSnapshot(
            HostInfo host,
            MetricsSample current,
            List<ProcessInfo> processes,
            StorageSnapshot storage,
            int sampleIntervalSeconds,
            int historyMinutes) {
        public MetricsSnapshot {
            processes = List.copyOf(processes);
        }
    }
}
