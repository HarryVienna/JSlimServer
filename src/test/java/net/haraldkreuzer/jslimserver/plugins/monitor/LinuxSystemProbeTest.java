package net.haraldkreuzer.jslimserver.plugins.monitor;

import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.MetricsSample;
import net.haraldkreuzer.jslimserver.plugins.monitor.MetricsModel.ProcessInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Verifies {@link LinuxSystemProbe} /proc and /sys parsers deterministically against realistic Raspberry Pi fixtures.
 */
class LinuxSystemProbeTest {

    @TempDir
    Path tempDir;

    @Test
    void parsesSystemCpuMemoryDiskNetworkTemperatureAndProcessTree() throws Exception {
        Path proc = tempDir.resolve("proc");
        Path sys = tempDir.resolve("sys");
        Files.createDirectories(proc.resolve("net"));
        Files.createDirectories(sys.resolve("class/thermal/thermal_zone0"));

        // Raspberry Pi thermal zone (51.234 C -> 51.2)
        Files.writeString(sys.resolve("class/thermal/thermal_zone0/type"), "cpu-thermal\n");
        Files.writeString(sys.resolve("class/thermal/thermal_zone0/temp"), "51234\n");

        // Tick 1 at t=1000s
        Files.writeString(proc.resolve("stat"),
                "cpu  1000 0 500 8000 500 0 0 0 0 0\ncpu0 250 0 125 2000 125 0 0 0 0 0\n");
        Files.writeString(proc.resolve("loadavg"), "0.42 0.35 0.28 1/240 1234\n");
        Files.writeString(proc.resolve("uptime"), "3600.50 14000.00\n");
        Files.writeString(proc.resolve("meminfo"), """
                MemTotal:        4000000 kB
                MemFree:          500000 kB
                MemAvailable:    3000000 kB
                Buffers:          200000 kB
                """);
        // Whole disk mmcblk0 + partitions (partitions must NOT be double-counted!)
        Files.writeString(proc.resolve("diskstats"), """
                 179       0 mmcblk0 100 0 1000 0 50 0 2000 0 0 0 0
                 179       1 mmcblk0p1 50 0 500 0 25 0 1000 0 0 0 0
                 179       2 mmcblk0p2 50 0 500 0 25 0 1000 0 0 0 0
                """);
        Files.writeString(proc.resolve("net/dev"), """
                Inter-|   Receive                                                |  Transmit
                 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                    lo: 9999999   100    0    0    0     0          0         0  9999999   100    0    0    0     0       0          0
                  eth0: 1000000   500    0    0    0     0          0         0  2000000   600    0    0    0     0       0          0
                """);

        // Processes:
        // 1000 = JSlimServer (UID 995)
        // 1010 = soloist -n Boom (child of 1000, UID 995)
        // 1020 = ffmpeg -c:a flac (child of 1000, UID 995)
        // 1030 = pw-record --target jslim_boom (child of 1000, UID 995)
        //  500 = pipewire (same UID 995, parent 1)
        //  999 = sshd (UID 0, unrelated -> must NOT appear)
        writeProc(proc, 1000, 1, "java", 100, 50, 24, 300000, 995, 250_000, 100_000, 50_000,
                List.of("/usr/bin/java", "-jar", "/opt/jslimserver/jslimserver.jar"));
        writeProc(proc, 1010, 1000, "soloist", 20, 10, 8, 350000, 995, 42_000, 20_000, 4_000,
                List.of("/opt/jslimserver/soloist/soloist", "-n", "Boom", "-d", "jslim_boom"));
        writeProc(proc, 1020, 1000, "ffmpeg", 40, 10, 4, 355000, 995, 18_000, 10_000, 8_000,
                List.of("/usr/bin/ffmpeg", "-c:a", "flac", "-f", "flac", "pipe:1"));
        writeProc(proc, 1030, 1000, "pw-record", 10, 5, 2, 355000, 995, 6_000, 5_000, 1_000,
                List.of("/usr/bin/pw-record", "--target", "jslim_boom", "--raw"));
        writeProc(proc, 500, 1, "pipewire", 15, 5, 3, 10000, 995, 12_000, 2_000, 1_000,
                List.of("/usr/bin/pipewire"));
        writeProc(proc, 999, 1, "sshd", 5, 2, 1, 10000, 0, 5_000, 0, 0,
                List.of("/usr/sbin/sshd"));

        LinuxSystemProbe probe = new LinuxSystemProbe(proc, sys, 1000L, 100L);
        Instant t1 = Instant.ofEpochSecond(1000);
        MetricsSample first = probe.sample(t1);
        probe.inspectProcesses(t1);

        assertThat(first.cpu().temperatureCelsius()).isEqualTo(51.2);
        assertThat(first.cpu().load1()).isEqualTo(0.42);
        // System RAM = (4_000_000 - 3_000_000) * 1024 = 1_024_000_000 bytes
        assertThat(first.memory().systemUsedBytes()).isEqualTo(1_000_000L * 1024L);
        assertThat(first.memory().systemTotalBytes()).isEqualTo(4_000_000L * 1024L);

        // Tick 2 at t=1002s (2 seconds later):
        // CPU delta: active +300 (user+200, sys+100), idle +600, iowait +100 -> total +1000 -> 30.0% sys, 10.0% iowait
        Files.writeString(proc.resolve("stat"),
                "cpu  1200 0 600 8600 600 0 0 0 0 0\n");
        // Disk delta: +200 sectors read (+102400 B / 2s = 51200 B/s), +400 sectors written (+204800 B / 2s = 102400 B/s)
        Files.writeString(proc.resolve("diskstats"), """
                 179       0 mmcblk0 120 0 1200 0 70 0 2400 0 0 0 0
                 179       1 mmcblk0p1 60 0 600 0 35 0 1200 0 0 0 0
                """);
        // Net delta: eth0 rx +40000 B / 2s = 20000 B/s, tx +200000 B / 2s = 100000 B/s (lo ignored)
        Files.writeString(proc.resolve("net/dev"), """
                Inter-|   Receive |  Transmit
                 face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
                    lo: 19999999 200 0 0 0 0 0 0 19999999 200 0 0 0 0 0 0
                  eth0:  1040000 550 0 0 0 0 0 0  2200000 700 0 0 0 0 0 0
                """);
        // Process deltas over 2s (totalSysTicks delta = 1000):
        // java: +50 ticks -> 5.0%, io read +20000 B/2s = 10000 B/s, write +10000 B/2s = 5000 B/s
        writeProc(proc, 1000, 1, "java", 130, 70, 24, 300000, 995, 250_000, 120_000, 60_000,
                List.of("/usr/bin/java", "-jar", "/opt/jslimserver/jslimserver.jar"));
        // ffmpeg: +120 ticks -> 12.0%
        writeProc(proc, 1020, 1000, "ffmpeg", 140, 30, 4, 355000, 995, 18_000, 110_000, 98_000,
                List.of("/usr/bin/ffmpeg", "-c:a", "flac", "-f", "flac", "pipe:1"));

        Instant t2 = Instant.ofEpochSecond(1002);
        MetricsSample second = probe.sample(t2);
        List<ProcessInfo> processes = probe.inspectProcesses(t2);

        assertThat(second.cpu().systemPercent()).isCloseTo(30.0, within(0.1));
        assertThat(second.cpu().iowaitPercent()).isCloseTo(10.0, within(0.1));
        assertThat(second.io().diskReadBps()).isEqualTo(51_200L);
        assertThat(second.io().diskWriteBps()).isEqualTo(102_400L);
        assertThat(second.io().netRxBps()).isEqualTo(20_000L);
        assertThat(second.io().netTxBps()).isEqualTo(100_000L);
        assertThat(second.io().processReadBps()).isEqualTo(10_000L);
        assertThat(second.io().processWriteBps()).isEqualTo(5_000L);

        // Process tree: JSlimServer + ffmpeg + pw-record + soloist + same-UID pipewire (NO sshd PID 999!)
        assertThat(processes).extracting(ProcessInfo::pid).containsExactly(1000L, 1020L, 1030L, 1010L, 500L);
        ProcessInfo server = processes.getFirst();
        assertThat(server.role()).isEqualTo("server");
        assertThat(server.name()).isEqualTo("JSlimServer");
        assertThat(server.cpuPercent()).isCloseTo(5.0, within(0.1));
        assertThat(server.memoryBytes()).isEqualTo(250_000L * 1024L);
        assertThat(server.ioReadBps()).isEqualTo(10_000L);

        ProcessInfo ffmpeg = processes.get(1);
        assertThat(ffmpeg.role()).isEqualTo("transcode");
        assertThat(ffmpeg.detail()).isEqualTo("FLAC");
        assertThat(ffmpeg.cpuPercent()).isCloseTo(12.0, within(0.1));

        ProcessInfo soloist = processes.get(3);
        assertThat(soloist.role()).isEqualTo("spotify");
        assertThat(soloist.detail()).isEqualTo("Boom");

        ProcessInfo pipewire = processes.get(4);
        assertThat(pipewire.role()).isEqualTo("audio");
        assertThat(pipewire.name()).isEqualTo("pipewire");
    }

    private static void writeProc(Path procRoot, long pid, long ppid, String comm, long utime, long stime,
                                  int threads, long startTicks, long uid, long rssKb, long readBytes, long writeBytes,
                                  List<String> cmdline) throws Exception {
        Path dir = procRoot.resolve(String.valueOf(pid));
        Files.createDirectories(dir);
        // proc(5) stat: pid (comm) state ppid pgrp session tty tpgid flags minflt cminflt majflt cmajflt utime stime cutime cstime priority nice num_threads itrealvalue starttime
        String stat = "%d (%s) S %d 1 1 0 0 0 0 0 0 0 %d %d 0 0 20 0 %d 0 %d 0 0\n"
                .formatted(pid, comm, ppid, utime, stime, threads, startTicks);
        Files.writeString(dir.resolve("stat"), stat);
        Files.writeString(dir.resolve("status"),
                "Name:\t" + comm + "\nUid:\t" + uid + "\t" + uid + "\t" + uid + "\t" + uid + "\nVmRSS:\t" + rssKb + " kB\n");
        Files.writeString(dir.resolve("io"),
                "read_bytes: " + readBytes + "\nwrite_bytes: " + writeBytes + "\n");
        byte[] cmdBytes = (String.join("\0", cmdline) + "\0").getBytes(StandardCharsets.UTF_8);
        Files.write(dir.resolve("cmdline"), cmdBytes);
    }
}
