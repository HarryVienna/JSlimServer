package net.haraldkreuzer.jslimserver.plugins.monitor;

import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.CpuSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.HostInfo;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.IoSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MemorySample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.ProcessInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Linux {@code /proc} and {@code /sys} system probe: zero subprocesses, sub-millisecond reads, exact Linux RAM
 * ({@code MemTotal - MemAvailable}), CPU/iowait deltas, whole-disk I/O, network throughput, Raspberry Pi CPU
 * temperature, and per-PID CPU/RSS/I/O for JSlimServer, its children and same-UID PipeWire daemons.
 */
final class LinuxSystemProbe extends JvmSystemProbe {

    private static final long SECTOR_BYTES = 512L;
    private static final Set<String> COMPANION_DAEMONS = Set.of("pipewire", "pipewire-pulse", "wireplumber");
    private static final Pattern WHOLE_DISK = Pattern.compile("^(sd[a-z]+|vd[a-z]+|hd[a-z]+|nvme\\d+n\\d+|mmcblk\\d+)$");
    private static final Pattern NUMERIC_PID = Pattern.compile("^\\d+$");

    record CpuTicks(long active, long iowait, long total) {
    }

    record BytePair(long readBytes, long writeBytes, long wallNanos) {
    }

    record ProcCpuMark(long procTicks, long systemTotalTicks) {
    }

    record ProcStat(long pid, long parentPid, String comm, long cpuTicks, int threads, long startTimeTicks) {
    }

    private final Path procRoot;
    private final Path sysRoot;
    private final long selfPid;
    private final long clockTicksPerSecond;

    private CpuTicks prevSystemCpu;
    private BytePair prevDiskIo;
    private BytePair prevNetIo;
    private BytePair prevSelfIo;
    private final Map<Long, ProcCpuMark> prevProcCpu = new HashMap<>();
    private final Map<Long, BytePair> prevProcIo = new HashMap<>();
    private volatile long lastSystemTotalTicks;

    LinuxSystemProbe() {
        this(Path.of("/proc"), Path.of("/sys"), ProcessHandle.current().pid(), 100L);
    }

    LinuxSystemProbe(Path procRoot, Path sysRoot, long selfPid, long clockTicksPerSecond) {
        this.procRoot = procRoot;
        this.sysRoot = sysRoot;
        this.selfPid = selfPid;
        this.clockTicksPerSecond = Math.max(1L, clockTicksPerSecond);
    }

    static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")
                && Files.isDirectory(Path.of("/proc"));
    }

    @Override
    public HostInfo hostInfo() {
        return buildHostInfo(true);
    }

    @Override
    public MetricsSample sample(Instant now) {
        long wallNanos = now.toEpochMilli() * 1_000_000L;

        double sysCpuPct = 0.0;
        double iowaitPct = 0.0;
        CpuTicks ticks = readSystemCpuTicks();
        if (ticks != null) {
            lastSystemTotalTicks = ticks.total();
            if (prevSystemCpu != null) {
                long deltaTotal = ticks.total() - prevSystemCpu.total();
                if (deltaTotal > 0L) {
                    sysCpuPct = clampPercent((ticks.active() - prevSystemCpu.active()) * 100.0 / deltaTotal);
                    iowaitPct = clampPercent((ticks.iowait() - prevSystemCpu.iowait()) * 100.0 / deltaTotal);
                }
            }
            prevSystemCpu = ticks;
        }

        double[] load = readLoadAvg();
        Double tempC = readCpuTemperatureCelsius();
        CpuSample cpu = new CpuSample(
                round1(sysCpuPct),
                jvmProcessCpuPercent(),
                round1(iowaitPct),
                round2(load[0]),
                round2(load[1]),
                round2(load[2]),
                tempC);

        long[] mem = readMemInfoBytes();
        MemorySample memory = buildMemorySample(mem[0], mem[1]);

        long[] diskDelta = deltaRate(readDiskBytes(), prevDiskIo, wallNanos, pair -> prevDiskIo = pair);
        long[] netDelta = deltaRate(readNetBytes(), prevNetIo, wallNanos, pair -> prevNetIo = pair);
        long[] selfIoDelta = deltaRate(readProcIoBytes(selfPid), prevSelfIo, wallNanos, pair -> prevSelfIo = pair);
        IoSample io = new IoSample(diskDelta[0], diskDelta[1], netDelta[0], netDelta[1], selfIoDelta[0], selfIoDelta[1]);

        return new MetricsSample(now.toEpochMilli(), cpu, memory, io);
    }

    @Override
    public List<ProcessInfo> inspectProcesses(Instant now) {
        long wallNanos = now.toEpochMilli() * 1_000_000L;
        long totalSysTicks = lastSystemTotalTicks;
        if (totalSysTicks <= 0L) {
            CpuTicks ticks = readSystemCpuTicks();
            if (ticks != null) {
                totalSysTicks = ticks.total();
                lastSystemTotalTicks = totalSysTicks;
            }
        }
        double systemUptimeSec = readSystemUptimeSeconds();
        Set<Long> targetPids = collectTargetPids();

        List<ProcessInfo> list = new ArrayList<>(targetPids.size());
        Set<Long> alivePids = new HashSet<>();
        for (long pid : targetPids) {
            Optional<ProcStat> statOpt = readProcStat(pid);
            if (statOpt.isEmpty()) continue;
            ProcStat stat = statOpt.get();
            alivePids.add(pid);

            List<String> cmdline = readProcCmdline(pid);
            String executable = !cmdline.isEmpty() ? cmdline.getFirst() : stat.comm();
            List<String> args = cmdline.size() > 1 ? cmdline.subList(1, cmdline.size()) : List.of();
            ProcessClassifier.Classification cls = ProcessClassifier.classify(pid, selfPid, executable, args);

            double cpuPct = computeProcCpuPercent(pid, stat.cpuTicks(), totalSysTicks);
            long rssBytes = readProcRssBytes(pid);
            long[] ioRate = computeProcIoRate(pid, wallNanos);
            long uptimeSec = systemUptimeSec > 0.0
                    ? Math.max(0L, Math.round(systemUptimeSec - (stat.startTimeTicks() / (double) clockTicksPerSecond)))
                    : 0L;

            list.add(new ProcessInfo(
                    pid,
                    stat.parentPid(),
                    cls.role(),
                    cls.name(),
                    cls.detail(),
                    round1(cpuPct),
                    rssBytes,
                    ioRate[0],
                    ioRate[1],
                    stat.threads(),
                    uptimeSec));
        }
        prevProcCpu.keySet().retainAll(alivePids);
        prevProcIo.keySet().retainAll(alivePids);
        list.sort(processOrder(selfPid));
        return list;
    }

    /**
     * Collects JSlimServer's own PID, all live descendants (from {@code /proc/<pid>/stat} PPID tree so unit tests with
     * mock {@code /proc} trees work identically to live Linux), plus same-UID PipeWire companion daemons.
     */
    Set<Long> collectTargetPids() {
        Map<Long, List<Long>> childrenByParent = new HashMap<>();
        Map<Long, String> commByPid = new HashMap<>();
        long selfUid = readProcUid(selfPid);

        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(procRoot)) {
            for (Path entry : dirs) {
                String name = entry.getFileName().toString();
                if (!NUMERIC_PID.matcher(name).matches()) continue;
                long pid = Long.parseLong(name);
                Optional<ProcStat> stat = readProcStat(pid);
                if (stat.isEmpty()) continue;
                childrenByParent.computeIfAbsent(stat.get().parentPid(), k -> new ArrayList<>()).add(pid);
                commByPid.put(pid, stat.get().comm());
            }
        } catch (IOException ignored) {
            // fallback to self only
        }

        Set<Long> result = new LinkedHashSet<>();
        result.add(selfPid);
        List<Long> queue = new ArrayList<>();
        queue.add(selfPid);
        for (int i = 0; i < queue.size(); i++) {
            long current = queue.get(i);
            for (long child : childrenByParent.getOrDefault(current, List.of())) {
                if (result.add(child)) queue.add(child);
            }
        }

        if (selfUid >= 0L) {
            for (Map.Entry<Long, String> entry : commByPid.entrySet()) {
                if (COMPANION_DAEMONS.contains(entry.getValue()) && readProcUid(entry.getKey()) == selfUid) {
                    result.add(entry.getKey());
                }
            }
        }
        return result;
    }

    private double computeProcCpuPercent(long pid, long procTicks, long totalSysTicks) {
        ProcCpuMark prev = prevProcCpu.put(pid, new ProcCpuMark(procTicks, totalSysTicks));
        if (prev == null || totalSysTicks <= prev.systemTotalTicks()) return 0.0;
        long deltaProc = procTicks - prev.procTicks();
        long deltaSys = totalSysTicks - prev.systemTotalTicks();
        if (deltaProc <= 0L || deltaSys <= 0L) return 0.0;
        return clampPercent((deltaProc * 100.0) / deltaSys);
    }

    private long[] computeProcIoRate(long pid, long wallNanos) {
        long[] current = readProcIoBytes(pid);
        if (current == null) return new long[]{0L, 0L};
        BytePair prev = prevProcIo.put(pid, new BytePair(current[0], current[1], wallNanos));
        return rateFrom(current, prev, wallNanos);
    }

    private static long[] deltaRate(long[] current, BytePair prev, long wallNanos,
                                    java.util.function.Consumer<BytePair> store) {
        if (current == null) return new long[]{0L, 0L};
        store.accept(new BytePair(current[0], current[1], wallNanos));
        return rateFrom(current, prev, wallNanos);
    }

    private static long[] rateFrom(long[] current, BytePair prev, long wallNanos) {
        if (prev == null || wallNanos <= prev.wallNanos()) return new long[]{0L, 0L};
        double seconds = (wallNanos - prev.wallNanos()) / 1_000_000_000.0;
        if (seconds <= 0.0) return new long[]{0L, 0L};
        long readBps = Math.max(0L, Math.round((current[0] - prev.readBytes()) / seconds));
        long writeBps = Math.max(0L, Math.round((current[1] - prev.writeBytes()) / seconds));
        return new long[]{readBps, writeBps};
    }

    // =================================================================================================================
    // /proc & /sys parsers
    // =================================================================================================================

    CpuTicks readSystemCpuTicks() {
        String content = readText(procRoot.resolve("stat"));
        if (content == null) return null;
        for (String line : content.lines().toList()) {
            if (!line.startsWith("cpu ")) continue;
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 5) return null;
            long user = parseLong(parts, 1);
            long nice = parseLong(parts, 2);
            long system = parseLong(parts, 3);
            long idle = parseLong(parts, 4);
            long iowait = parseLong(parts, 5);
            long irq = parseLong(parts, 6);
            long softirq = parseLong(parts, 7);
            long steal = parseLong(parts, 8);
            long active = user + nice + system + irq + softirq + steal;
            long total = active + idle + iowait;
            return new CpuTicks(active, iowait, total);
        }
        return null;
    }

    double[] readLoadAvg() {
        String content = readText(procRoot.resolve("loadavg"));
        if (content == null) return new double[]{0.0, 0.0, 0.0};
        String[] parts = content.trim().split("\\s+");
        if (parts.length < 3) return new double[]{0.0, 0.0, 0.0};
        return new double[]{parseDouble(parts[0]), parseDouble(parts[1]), parseDouble(parts[2])};
    }

    long[] readMemInfoBytes() {
        String content = readText(procRoot.resolve("meminfo"));
        if (content == null) return new long[]{0L, 0L};
        long totalKb = 0L;
        long availableKb = -1L;
        long freeKb = 0L;
        for (String line : content.lines().toList()) {
            if (line.startsWith("MemTotal:")) totalKb = parseLeadingKb(line);
            else if (line.startsWith("MemAvailable:")) availableKb = parseLeadingKb(line);
            else if (line.startsWith("MemFree:")) freeKb = parseLeadingKb(line);
        }
        long avail = availableKb >= 0L ? availableKb : freeKb;
        long usedBytes = Math.max(0L, totalKb - avail) * 1024L;
        long totalBytes = Math.max(0L, totalKb) * 1024L;
        return new long[]{usedBytes, totalBytes};
    }

    long[] readDiskBytes() {
        String content = readText(procRoot.resolve("diskstats"));
        if (content == null) return null;
        long sectorsRead = 0L;
        long sectorsWritten = 0L;
        for (String line : content.lines().toList()) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 10) continue;
            if (!WHOLE_DISK.matcher(parts[2]).matches()) continue;
            sectorsRead += parseLong(parts, 5);
            sectorsWritten += parseLong(parts, 9);
        }
        return new long[]{sectorsRead * SECTOR_BYTES, sectorsWritten * SECTOR_BYTES};
    }

    long[] readNetBytes() {
        String content = readText(procRoot.resolve("net").resolve("dev"));
        if (content == null) return null;
        long rx = 0L;
        long tx = 0L;
        for (String line : content.lines().toList()) {
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String iface = line.substring(0, colon).trim();
            if (iface.equals("lo") || iface.isEmpty()) continue;
            String[] parts = line.substring(colon + 1).trim().split("\\s+");
            if (parts.length < 9) continue;
            rx += parseLong(parts, 0);
            tx += parseLong(parts, 8);
        }
        return new long[]{rx, tx};
    }

    Double readCpuTemperatureCelsius() {
        Path thermalDir = sysRoot.resolve("class").resolve("thermal");
        if (!Files.isDirectory(thermalDir)) return null;
        Double fallback = null;
        try (DirectoryStream<Path> zones = Files.newDirectoryStream(thermalDir, "thermal_zone*")) {
            for (Path zone : zones) {
                String rawTemp = readText(zone.resolve("temp"));
                if (rawTemp == null) continue;
                long milliC = parseLongString(rawTemp.trim());
                if (milliC <= 0L) continue;
                double celsius = round1(milliC / 1000.0);
                String type = Optional.ofNullable(readText(zone.resolve("type"))).orElse("").trim().toLowerCase(Locale.ROOT);
                if (type.contains("cpu") || type.contains("x86_pkg") || type.contains("soc")) {
                    return celsius;
                }
                if (fallback == null) fallback = celsius;
            }
        } catch (IOException ignored) {
            // thermal zones unavailable
        }
        return fallback;
    }

    double readSystemUptimeSeconds() {
        String content = readText(procRoot.resolve("uptime"));
        if (content == null) return 0.0;
        String[] parts = content.trim().split("\\s+");
        return parts.length > 0 ? parseDouble(parts[0]) : 0.0;
    }

    Optional<ProcStat> readProcStat(long pid) {
        String content = readText(procRoot.resolve(String.valueOf(pid)).resolve("stat"));
        if (content == null) return Optional.empty();
        int open = content.indexOf('(');
        int close = content.lastIndexOf(')');
        if (open < 0 || close <= open || close + 2 >= content.length()) return Optional.empty();
        String comm = content.substring(open + 1, close);
        // After ") ", field index 0 is state (field 3 in proc(5)); ppid=1 (4), utime=11 (14), stime=12 (15), num_threads=17 (20), starttime=19 (22)
        String[] fields = content.substring(close + 2).trim().split("\\s+");
        if (fields.length < 20) return Optional.empty();
        long ppid = parseLong(fields, 1);
        long utime = parseLong(fields, 11);
        long stime = parseLong(fields, 12);
        int threads = (int) parseLong(fields, 17);
        long startTime = parseLong(fields, 19);
        return Optional.of(new ProcStat(pid, ppid, comm, utime + stime, threads, startTime));
    }

    long readProcRssBytes(long pid) {
        String content = readText(procRoot.resolve(String.valueOf(pid)).resolve("status"));
        if (content == null) return 0L;
        for (String line : content.lines().toList()) {
            if (line.startsWith("VmRSS:")) {
                return parseLeadingKb(line) * 1024L;
            }
        }
        return 0L;
    }

    long readProcUid(long pid) {
        String content = readText(procRoot.resolve(String.valueOf(pid)).resolve("status"));
        if (content == null) return -1L;
        for (String line : content.lines().toList()) {
            if (line.startsWith("Uid:")) {
                String[] parts = line.substring(4).trim().split("\\s+");
                return parts.length > 0 ? parseLongString(parts[0]) : -1L;
            }
        }
        return -1L;
    }

    long[] readProcIoBytes(long pid) {
        String content = readText(procRoot.resolve(String.valueOf(pid)).resolve("io"));
        if (content == null) return null;
        long read = 0L;
        long write = 0L;
        for (String line : content.lines().toList()) {
            if (line.startsWith("read_bytes:")) read = parseLongString(line.substring(11).trim());
            else if (line.startsWith("write_bytes:")) write = parseLongString(line.substring(12).trim());
        }
        return new long[]{read, write};
    }

    List<String> readProcCmdline(long pid) {
        Path file = procRoot.resolve(String.valueOf(pid)).resolve("cmdline");
        try {
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length == 0) return List.of();
            String raw = new String(bytes, StandardCharsets.UTF_8);
            return Arrays.stream(raw.split("\0")).filter(s -> !s.isEmpty()).toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    private static String readText(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return null;
        }
    }

    private static long parseLeadingKb(String line) {
        int colon = line.indexOf(':');
        if (colon < 0) return 0L;
        String[] parts = line.substring(colon + 1).trim().split("\\s+");
        return parts.length > 0 ? parseLongString(parts[0]) : 0L;
    }

    private static long parseLong(String[] parts, int index) {
        return index < parts.length ? parseLongString(parts[index]) : 0L;
    }

    private static long parseLongString(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static double parseDouble(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException ignored) {
            return 0.0;
        }
    }
}
