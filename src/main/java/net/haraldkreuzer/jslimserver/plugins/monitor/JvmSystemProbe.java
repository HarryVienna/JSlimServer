package net.haraldkreuzer.jslimserver.plugins.monitor;

import com.sun.management.OperatingSystemMXBean;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.CpuSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.HostInfo;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.IoSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MemorySample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.ProcessInfo;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Portable JDK MXBean + {@link ProcessHandle} probe used on Windows/macOS and as the JVM-level building block for
 * {@link LinuxSystemProbe}.
 */
class JvmSystemProbe implements SystemProbe {

    private record CpuMark(long cpuNanos, long wallNanos) {
    }

    private final OperatingSystemMXBean osBean;
    private final MemoryMXBean memoryBean;
    private final ThreadMXBean threadBean;
    private final List<GarbageCollectorMXBean> gcBeans;
    private final RuntimeMXBean runtimeBean;
    private final String hostname;
    private final int cpuCores;
    private final Map<Long, CpuMark> previousProcessCpu = new HashMap<>();

    JvmSystemProbe() {
        this.osBean = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        this.memoryBean = ManagementFactory.getMemoryMXBean();
        this.threadBean = ManagementFactory.getThreadMXBean();
        this.gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
        this.runtimeBean = ManagementFactory.getRuntimeMXBean();
        this.hostname = resolveHostname();
        this.cpuCores = Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    @Override
    public HostInfo hostInfo() {
        return buildHostInfo(false);
    }

    protected HostInfo buildHostInfo(boolean linuxMetrics) {
        return new HostInfo(
                hostname,
                System.getProperty("os.name", "Unknown"),
                System.getProperty("os.arch", "Unknown"),
                cpuCores,
                System.getProperty("java.version", ""),
                runtimeBean.getUptime() / 1000L,
                linuxMetrics);
    }

    @Override
    public MetricsSample sample(Instant now) {
        double sysCpu = validLoad(osBean.getCpuLoad()) * 100.0;
        double procCpu = validLoad(osBean.getProcessCpuLoad()) * 100.0;
        double load1 = Math.max(0.0, osBean.getSystemLoadAverage());
        CpuSample cpu = new CpuSample(round1(sysCpu), round1(procCpu), 0.0,
                round2(load1), 0.0, 0.0, null);

        long totalMem = Math.max(0L, osBean.getTotalMemorySize());
        long freeMem = Math.max(0L, osBean.getFreeMemorySize());
        long usedMem = Math.max(0L, totalMem - freeMem);
        MemorySample memory = buildMemorySample(usedMem, totalMem);

        IoSample io = new IoSample(0L, 0L, 0L, 0L, 0L, 0L);
        return new MetricsSample(now.toEpochMilli(), cpu, memory, io);
    }

    @Override
    public List<ProcessInfo> inspectProcesses(Instant now) {
        ProcessHandle self = ProcessHandle.current();
        long selfPid = self.pid();
        long wallNanos = System.nanoTime();
        List<ProcessHandle> handles = new ArrayList<>();
        handles.add(self);
        self.descendants().forEach(handles::add);

        Set<Long> seenPids = new HashSet<>();
        List<ProcessInfo> out = new ArrayList<>(handles.size());
        for (ProcessHandle handle : handles) {
            if (!handle.isAlive()) continue;
            long pid = handle.pid();
            seenPids.add(pid);
            ProcessHandle.Info info = handle.info();
            String command = info.command().orElse("");
            List<String> args = info.arguments().map(List::of).orElseGet(List::of);
            ProcessClassifier.Classification cls = ProcessClassifier.classify(pid, selfPid, command, args);

            long parentPid = handle.parent().map(ProcessHandle::pid).orElse(0L);
            double cpuPct = pid == selfPid
                    ? round1(validLoad(osBean.getProcessCpuLoad()) * 100.0)
                    : computeProcessHandleCpu(pid, info.totalCpuDuration().orElse(Duration.ZERO), wallNanos);
            long memBytes = pid == selfPid ? jvmResidentApproxBytes() : 0L;
            int threads = pid == selfPid ? threadBean.getThreadCount() : 0;
            long uptimeSec = info.startInstant()
                    .map(start -> Math.max(0L, Duration.between(start, now).getSeconds()))
                    .orElse(0L);

            out.add(new ProcessInfo(pid, parentPid, cls.role(), cls.name(), cls.detail(),
                    cpuPct, memBytes, 0L, 0L, threads, uptimeSec));
        }
        previousProcessCpu.keySet().retainAll(seenPids);
        out.sort(processOrder(selfPid));
        return out;
    }

    protected MemorySample buildMemorySample(long systemUsedBytes, long systemTotalBytes) {
        MemoryUsage heap = memoryBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
        long gcCount = 0L;
        long gcTimeMs = 0L;
        for (GarbageCollectorMXBean gc : gcBeans) {
            long c = gc.getCollectionCount();
            long t = gc.getCollectionTime();
            if (c > 0) gcCount += c;
            if (t > 0) gcTimeMs += t;
        }
        return new MemorySample(
                Math.max(0L, systemUsedBytes),
                Math.max(0L, systemTotalBytes),
                Math.max(0L, heap.getUsed()),
                Math.max(0L, heap.getCommitted()),
                Math.max(0L, heap.getMax()),
                Math.max(0L, nonHeap.getUsed()),
                threadBean.getThreadCount(),
                gcCount,
                gcTimeMs);
    }

    protected double jvmProcessCpuPercent() {
        return round1(validLoad(osBean.getProcessCpuLoad()) * 100.0);
    }

    protected long jvmResidentApproxBytes() {
        MemoryUsage heap = memoryBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
        return Math.max(0L, heap.getCommitted()) + Math.max(0L, nonHeap.getUsed());
    }

    protected int cpuCores() {
        return cpuCores;
    }

    protected int jvmThreadCount() {
        return threadBean.getThreadCount();
    }

    private double computeProcessHandleCpu(long pid, Duration totalCpu, long wallNanos) {
        long cpuNanos = Math.max(0L, totalCpu.toNanos());
        CpuMark prev = previousProcessCpu.put(pid, new CpuMark(cpuNanos, wallNanos));
        if (prev == null || wallNanos <= prev.wallNanos()) return 0.0;
        long deltaCpu = cpuNanos - prev.cpuNanos();
        long deltaWall = wallNanos - prev.wallNanos();
        if (deltaCpu <= 0L || deltaWall <= 0L) return 0.0;
        return round1(clampPercent((deltaCpu * 100.0) / (deltaWall * (double) cpuCores)));
    }

    static Comparator<ProcessInfo> processOrder(long selfPid) {
        return Comparator
                .<ProcessInfo, Integer>comparing(p -> p.pid() == selfPid ? 0 : rolePriority(p.role()))
                .thenComparing(Comparator.comparingDouble(ProcessInfo::cpuPercent).reversed())
                .thenComparingLong(ProcessInfo::pid);
    }

    private static int rolePriority(String role) {
        return switch (role) {
            case "server" -> 0;
            case "transcode" -> 1;
            case "capture" -> 2;
            case "spotify" -> 3;
            case "audio" -> 4;
            default -> 5;
        };
    }

    static double validLoad(double value) {
        return Double.isNaN(value) || value < 0.0 ? 0.0 : Math.min(1.0, value);
    }

    static double clampPercent(double value) {
        if (Double.isNaN(value) || value < 0.0) return 0.0;
        return Math.min(100.0, value);
    }

    static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static String resolveHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            return "localhost";
        }
    }
}
