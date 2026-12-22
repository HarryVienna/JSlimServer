package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Zero-C PipeWire audio capture for Linux: creates a per-player PipeWire null-sink via {@code pactl load-module},
 * streams its monitor as raw PCM via {@code pw-record --target <sink> -P stream.capture.sink=true --raw ... -},
 * and cleanly unloads the module on {@link #close()} (with a JVM shutdown-hook safety net).
 */
public final class PipeWireAudioCapture implements AudioCapture {

    private static final Logger LOGGER = LoggerFactory.getLogger(PipeWireAudioCapture.class);
    private static final Duration PACTL_LOAD_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration PACTL_SHORT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration CAPTURE_STOP_TIMEOUT = Duration.ofSeconds(1);

    /** Package-private process launcher hook for deterministic platform-independent unit tests. */
    @FunctionalInterface
    interface ProcessStarter {
        Process start(List<String> command, Map<String, String> environment) throws IOException;
    }

    private final String sinkName;
    private final String pactlBinary;
    private final String pwRecordBinary;
    private final SpotifySettings.AudioFormat audioFormat;
    private final Map<String, String> extraEnv;
    private final ProcessStarter starter;

    private final Object sinkLock = new Object();
    private volatile Integer moduleId;
    private final AtomicReference<Process> activeCapture = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Thread shutdownHook;

    public PipeWireAudioCapture(PlayerId playerId, SpotifySettings settings) {
        this(sinkNameFor(playerId), settings.pactlBinary(), settings.pwRecordBinary(), settings.audioFormat(),
                pipeWireEnvironment(), Subprocesses::start);
    }

    PipeWireAudioCapture(String sinkName, String pactlBinary, String pwRecordBinary,
                         SpotifySettings.AudioFormat audioFormat, Map<String, String> extraEnv,
                         ProcessStarter starter) {
        this.sinkName = sinkName;
        this.pactlBinary = pactlBinary;
        this.pwRecordBinary = pwRecordBinary;
        this.audioFormat = audioFormat;
        this.extraEnv = Map.copyOf(extraEnv);
        this.starter = starter;
    }

    /** True when running on Linux where PipeWire / {@code pactl} / {@code pw-record} are available. */
    public static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    }

    /** Sanitizes a player MAC/ID into a safe PipeWire node name (e.g. {@code jslim_000420123456}). */
    public static String sinkNameFor(PlayerId playerId) {
        String sanitized = playerId.value().replaceAll("[^a-zA-Z0-9]", "");
        return "jslim_" + (sanitized.isEmpty() ? "player" : sanitized.toLowerCase(Locale.ROOT));
    }

    /**
     * Resolves {@code XDG_RUNTIME_DIR} for PipeWire subprocesses: uses the existing environment variable if set,
     * otherwise falls back to {@code /run/user/<uid>} on Linux when {@code pipewire-0} exists there.
     */
    public static Map<String, String> pipeWireEnvironment() {
        String existing = System.getenv("XDG_RUNTIME_DIR");
        if (existing != null && !existing.isBlank()) {
            return Map.of("XDG_RUNTIME_DIR", existing);
        }
        return detectLinuxRuntimeDir()
                .map(dir -> Map.of("XDG_RUNTIME_DIR", dir.toString()))
                .orElseGet(Map::of);
    }

    static Optional<Path> detectLinuxRuntimeDir() {
        if (!isLinux()) return Optional.empty();
        Path status = Path.of("/proc/self/status");
        if (!Files.isReadable(status)) return Optional.empty();
        try {
            for (String line : Files.readAllLines(status, StandardCharsets.UTF_8)) {
                if (line.startsWith("Uid:")) {
                    String[] parts = line.substring(4).trim().split("\\s+");
                    if (parts.length > 0 && !parts[0].isBlank()) {
                        Path candidate = Path.of("/run/user", parts[0]);
                        if (Files.exists(candidate.resolve("pipewire-0"))) {
                            return Optional.of(candidate);
                        }
                    }
                    break;
                }
            }
        } catch (IOException ignored) {
            // fall through
        }
        return Optional.empty();
    }

    @Override
    public String sinkName() {
        return sinkName;
    }

    @Override
    public void prepareSink() throws IOException {
        if (closed.get()) throw new IOException("AudioCapture is already closed for " + sinkName);
        synchronized (sinkLock) {
            if (moduleId != null) return;
            unloadStaleSinks();
            Subprocesses.CommandResult res = runPactl(
                    List.of("load-module", "module-null-sink", "sink_name=" + sinkName, "media.class=Audio/Sink"),
                    PACTL_LOAD_TIMEOUT);
            if (!res.stderr().isEmpty()) {
                LOGGER.debug("pactl load-module stderr ({}): {}", sinkName, res.stderr());
            }
            if (res.exitCode() != 0) {
                throw new IOException("pactl load-module failed (exit " + res.exitCode() + ") for " + sinkName + ": " + res.stderr());
            }
            int parsedId = parseModuleId(res.stdout());
            moduleId = parsedId;
            registerShutdownHook();
            LOGGER.info("Created PipeWire null-sink {} (module {})", sinkName, parsedId);
        }
    }

    @Override
    public RemoteStream openPcmStream(String url, String deviceName) throws IOException {
        if (closed.get()) throw new IOException("AudioCapture is closed for " + sinkName);
        prepareSink();
        stopActiveCapture();

        Process proc = starter.start(buildPwRecordCommand(), extraEnv);
        activeCapture.set(proc);
        if (closed.get()) {
            activeCapture.compareAndSet(proc, null);
            Subprocesses.terminate(proc, CAPTURE_STOP_TIMEOUT);
            throw new IOException("AudioCapture closed while opening stream for " + sinkName);
        }

        Thread.ofVirtual().name("pw-record-err-" + sinkName).start(() -> logStderr(proc.getErrorStream()));

        InputStream wrapped = new CaptureInputStream(proc);
        return new RemoteStream(url, audioFormat.contentType(), audioFormat.bitrateKbps(), deviceName, wrapped);
    }

    List<String> buildPwRecordCommand() {
        return List.of(
                pwRecordBinary,
                "--target", sinkName,
                "-P", "stream.capture.sink=true",
                "--raw",
                "--format", audioFormat.pwFormat(),
                "--rate", String.valueOf(audioFormat.sampleRate()),
                "--channels", String.valueOf(audioFormat.channels()),
                "-"
        );
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        stopActiveCapture();
        unloadSink();
        unregisterShutdownHook();
    }

    private void stopActiveCapture() {
        Process prev = activeCapture.getAndSet(null);
        if (prev != null) {
            Subprocesses.terminate(prev, CAPTURE_STOP_TIMEOUT);
        }
    }

    private void unloadStaleSinks() {
        try {
            Subprocesses.CommandResult res = runPactl(List.of("list", "short", "modules"), PACTL_SHORT_TIMEOUT);
            if (res.exitCode() != 0) return;
            for (int staleId : findStaleSinkModuleIds(res.stdout(), sinkName)) {
                LOGGER.info("Removing stale PipeWire null-sink {} (module {})", sinkName, staleId);
                unloadModuleById(staleId);
            }
        } catch (IOException e) {
            LOGGER.debug("Could not inspect existing PipeWire modules for {}: {}", sinkName, e.getMessage());
        }
    }

    static List<Integer> findStaleSinkModuleIds(String modulesOutput, String sinkName) {
        List<Integer> ids = new ArrayList<>();
        if (modulesOutput == null || modulesOutput.isBlank()) return ids;
        String needle = "sink_name=" + sinkName;
        for (String line : modulesOutput.lines().toList()) {
            String[] cols = line.trim().split("\\s+");
            if (cols.length < 3 || !"module-null-sink".equals(cols[1])) continue;
            for (int i = 2; i < cols.length; i++) {
                if (needle.equals(cols[i])) {
                    try {
                        ids.add(Integer.parseInt(cols[0]));
                    } catch (NumberFormatException ignored) {
                        // skip non-numeric
                    }
                    break;
                }
            }
        }
        return ids;
    }

    private void unloadSink() {
        Integer id;
        synchronized (sinkLock) {
            id = moduleId;
            moduleId = null;
        }
        if (id == null) return;
        unloadModuleById(id);
        LOGGER.info("Unloaded PipeWire null-sink {} (module {})", sinkName, id);
    }

    private void unloadModuleById(int id) {
        try {
            runPactl(List.of("unload-module", String.valueOf(id)), PACTL_SHORT_TIMEOUT);
        } catch (IOException e) {
            LOGGER.debug("Failed to unload PipeWire module {} ({}): {}", id, sinkName, e.getMessage());
        }
    }

    /** Runs a short-lived {@code pactl} command, capturing stdout and stderr concurrently with a hard timeout. */
    private Subprocesses.CommandResult runPactl(List<String> args, Duration timeout) throws IOException {
        List<String> cmd = new ArrayList<>(args.size() + 1);
        cmd.add(pactlBinary);
        cmd.addAll(args);
        // Keep stderr separate: pactl may warn about a missing PulseAudio cookie while succeeding on stdout.
        Process proc = starter.start(cmd, extraEnv);
        return Subprocesses.run(proc, "pactl-" + args.getFirst() + "-" + sinkName, null, timeout);
    }

    private void registerShutdownHook() {
        Thread hook = new Thread(() -> {
            stopActiveCapture();
            unloadSink();
        }, "pw-cleanup-" + sinkName);
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            shutdownHook = hook;
        } catch (IllegalStateException ignored) {
            // JVM is already shutting down
        }
    }

    private void unregisterShutdownHook() {
        Thread hook = shutdownHook;
        shutdownHook = null;
        if (hook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // JVM is shutting down
            }
        }
    }

    static int parseModuleId(String stdout) throws IOException {
        if (stdout != null) {
            for (String line : stdout.lines().toList()) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && trimmed.chars().allMatch(Character::isDigit)) {
                    try {
                        return Integer.parseInt(trimmed);
                    } catch (NumberFormatException ignored) {
                        // continue
                    }
                }
            }
        }
        throw new IOException("Unexpected pactl load-module output: '" + stdout + "'");
    }

    private void logStderr(InputStream err) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(err, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    LOGGER.debug("pw-record ({}): {}", sinkName, line);
                }
            }
        } catch (IOException ignored) {
            // process closed
        }
    }

    /** Closes the {@code pw-record} subprocess as soon as JSlimServer closes the remote audio stream. */
    private final class CaptureInputStream extends FilterInputStream {

        private final Process process;
        private final AtomicBoolean streamClosed = new AtomicBoolean();

        CaptureInputStream(Process process) {
            super(process.getInputStream());
            this.process = process;
        }

        @Override
        public void close() throws IOException {
            if (!streamClosed.compareAndSet(false, true)) return;
            activeCapture.compareAndSet(process, null);
            try {
                // Terminate pw-record first so any blocked read() on its stdout unblocks before super.close().
                Subprocesses.terminate(process, CAPTURE_STOP_TIMEOUT);
            } finally {
                super.close();
            }
        }
    }
}
