package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages the full lifecycle of one Spotify Connect instance for a single Squeezebox player:
 * PipeWire null-sink ({@link AudioCapture}), {@code soloist} subprocess with crash-restart backoff and 90-day expiry
 * detection, local WebSocket client ({@link SoloistWebSocketClient}) and immutable {@link ConnectTrackState}.
 */
public final class SoloistSession implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(SoloistSession.class);

    /** Exit code returned by Spotify Soloist when its 90-day build lifetime has expired. */
    static final int EXIT_CODE_EXPIRED = 10;
    static final int MAX_CONSECUTIVE_CRASHES = 5;
    /** Volume Soloist reports to Spotify at start, until the player's volume is sent on takeover */
    static final int INITIAL_VOLUME = 100;
    /**
     * Locks the volume of Soloist's PipeWire stream at 100 %: Soloist still reports the volume of the Spotify app
     * ({@code volume_changed}), but no longer attenuates the audio; the player applies it (after its buffer, so at
     * once). The adapter parameter is {@code channelmix.lock-volumes} — the man page's {@code lock-volume} has no
     * effect (measured on the Pi).
     */
    static final String PIPEWIRE_PROPS = "{ channelmix.lock-volumes = true }";
    /**
     * How long after the player sent Soloist a new volume Soloist's reports count as echoes: Soloist confirms each
     * {@code set_volume} late and out of order (through Spotify's servers), so a report of an older value would turn
     * the player back
     */
    static final Duration PLAYER_VOLUME_HOLD = Duration.ofSeconds(2);
    private static final long HEALTHY_UPTIME_MS = 60_000L;
    private static final Duration SETUP_API_KEY_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(2);
    private static final Pattern EXPIRES_PATTERN = Pattern.compile("client expires in (\\d+) days", Pattern.CASE_INSENSITIVE);

    /** Callbacks invoked on state transitions so {@link SoloistManager} can drive {@code PlayerControl}. */
    interface Callbacks {
        void onPlaybackStartedOrResumed(PlayerId playerId, ConnectTrackState state);
        void onPlaybackBuffering(PlayerId playerId);
        void onPlaybackPaused(PlayerId playerId);
        void onTrackChanged(PlayerId playerId, ConnectTrackState state);
        void onDeviceDeactivated(PlayerId playerId);
        /** The volume was changed in the Spotify app (0–100) */
        void onVolumeChanged(PlayerId playerId, int volume);
        /** Shuffle was toggled in the Spotify app */
        default void onShuffleChanged(PlayerId playerId, boolean enabled) { }
        /** Repeat mode was changed in the Spotify app */
        default void onRepeatChanged(PlayerId playerId, SoloistEvent.RepeatMode mode) { }
        /** Soloist acknowledged a WebSocket command (e.g. {@code "play"}) */
        default void onCommandResult(PlayerId playerId, String command, ConnectTrackState state) { }
        /** Soloist reported a command or playback error */
        default void onError(PlayerId playerId, String message) { }
    }

    /** Subprocess launcher hook for deterministic unit tests. */
    @FunctionalInterface
    interface ProcessLauncher {
        Process start(List<String> command, Map<String, String> environment) throws IOException;
    }

    /**
     * Immutable launch configuration compared by value on settings updates ({@code pwRecordBinary} and
     * {@code pactlBinary} are included so changing capture tools also restarts the session cleanly).
     */
    record Config(
            String deviceName,
            String soloistBinary,
            String apiKey,
            Path dataDir,
            Path cacheDir,
            int cacheSizeMb,
            SpotifySettings.AudioFormat audioFormat,
            String pwRecordBinary,
            String pactlBinary) {
    }

    private final PlayerId playerId;
    private final Config config;
    private final AudioCapture audioCapture;
    private final Callbacks callbacks;
    private final ProcessLauncher launcher;
    private final Map<String, String> processEnv;
    private final Clock clock;
    private final Duration initialRestartBackoff;
    private final Duration maxRestartBackoff;

    private final SoloistWebSocketClient wsClient;
    private final AtomicReference<ConnectTrackState> state = new AtomicReference<>(ConnectTrackState.empty());
    private final AtomicReference<Process> activeProcess = new AtomicReference<>();
    private final AtomicReference<Integer> expiresInDays = new AtomicReference<>();
    private final AtomicBoolean expired = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Thread supervisorThread;
    /**
     * Soloist's volume as last known while active — reported by it or sent to it; null: unknown (also after it was
     * deactivated, as reports while inactive may be another device's). A volume that is already Soloist's
     * is neither sent again nor passed on, so echoes (of our own {@code set_volume}, or of a player reporting the
     * volume it was given) end here.
     */
    private final AtomicReference<Integer> soloistVolume = new AtomicReference<>();
    /** Until when the volume the player sent holds ({@link #holdsPlayerVolume()}) */
    private volatile Instant playerVolumeHeldUntil = Instant.MIN;
    private final AtomicReference<Boolean> soloistShuffle = new AtomicReference<>();
    private final AtomicReference<SoloistEvent.RepeatMode> soloistRepeat = new AtomicReference<>();

    public SoloistSession(PlayerId playerId, Config config, AudioCapture audioCapture, Callbacks callbacks) {
        this(playerId, config, audioCapture, callbacks, Subprocesses::start,
                PipeWireAudioCapture.pipeWireEnvironment(), Clock.systemUTC(),
                Duration.ofSeconds(1), Duration.ofSeconds(30), null);
    }

    SoloistSession(PlayerId playerId, Config config, AudioCapture audioCapture, Callbacks callbacks,
                   ProcessLauncher launcher, Map<String, String> processEnv, Clock clock,
                   Duration initialRestartBackoff, Duration maxRestartBackoff, SoloistWebSocketClient customWsClient) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.config = Objects.requireNonNull(config, "config");
        this.audioCapture = Objects.requireNonNull(audioCapture, "audioCapture");
        this.callbacks = Objects.requireNonNull(callbacks, "callbacks");
        this.launcher = Objects.requireNonNull(launcher, "launcher");
        this.processEnv = Map.copyOf(processEnv);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.initialRestartBackoff = initialRestartBackoff;
        this.maxRestartBackoff = maxRestartBackoff;
        this.wsClient = customWsClient != null ? customWsClient : new SoloistWebSocketClient(
                playerId.value(),
                () -> SoloistWebSocketClient.readEndpoint(config.dataDir()),
                this::handleEvent,
                () -> LOGGER.info("{}: connected to Soloist WebSocket ({})", playerId, config.deviceName()),
                this::handleWebSocketDisconnected,
                SoloistWebSocketClient.DEFAULT_CONNECT_TIMEOUT,
                SoloistWebSocketClient.DEFAULT_INITIAL_BACKOFF,
                SoloistWebSocketClient.DEFAULT_MAX_BACKOFF);
    }

    public PlayerId playerId() {
        return playerId;
    }

    public Config config() {
        return config;
    }

    public ConnectTrackState state() {
        return state.get();
    }

    public Optional<Integer> expiresInDays() {
        return Optional.ofNullable(expiresInDays.get());
    }

    public boolean isExpired() {
        return expired.get();
    }

    public boolean isConnected() {
        return wsClient.isConnected();
    }

    /** Starts sink preparation, process supervision and WebSocket connection off the caller's thread. */
    public void start() {
        if (!started.compareAndSet(false, true) || closed.get()) return;
        supervisorThread = Thread.ofVirtual().name("soloist-proc-" + playerId).start(this::superviseLoop);
    }

    public RemoteStream openStream(String url) throws IOException {
        return audioCapture.openPcmStream(url, config.deviceName());
    }

    public Optional<ExternalPlaybackState> externalPlaybackState() {
        return state.get().toExternalPlaybackState(clock.instant());
    }

    public Optional<RemoteMetadata> remoteMetadata() {
        return state.get().toRemoteMetadata();
    }

    public Optional<ProtocolHandler.Bookmark> bookmark() {
        return state.get().toBookmark();
    }

    public boolean play() {
        return wsClient.send(SoloistCommand.play());
    }

    /** Activates this Soloist instance if needed and starts playback of a specific Spotify URI (playlist, album, track). */
    public boolean play(String uri) {
        return wsClient.send(SoloistCommand.play(uri));
    }

    public boolean pause() {
        return wsClient.send(SoloistCommand.pause());
    }

    public boolean skipNext() {
        return wsClient.send(SoloistCommand.skipNext());
    }

    public boolean skipPrev() {
        return wsClient.send(SoloistCommand.skipPrev());
    }

    /** Shows the player's volume (0–100) in the Spotify app; the audio stays at 100 % ({@link #PIPEWIRE_PROPS}) */
    public boolean setVolume(int volume) {
        int clamped = Math.max(0, Math.min(100, volume));
        Integer known = soloistVolume.getAndSet(clamped);
        if (Objects.equals(known, clamped)) return true;
        boolean sent = wsClient.send(SoloistCommand.setVolume(clamped));
        // not sent: Soloist's volume is still the one known before, so the same value is tried again next time
        if (sent) {
            playerVolumeHeldUntil = clock.instant().plus(PLAYER_VOLUME_HOLD);
        } else {
            soloistVolume.compareAndSet(clamped, known);
        }
        return sent;
    }

    /**
     * Whether the player sent Soloist a new volume less than {@link #PLAYER_VOLUME_HOLD} ago: Soloist's volume reports
     * are then echoes, not changes in the Spotify app. Only a volume actually sent starts it; the player taking the
     * app's volume sends nothing, so quick clicks in the app all arrive.
     */
    public boolean holdsPlayerVolume() {
        return clock.instant().isBefore(playerVolumeHeldUntil);
    }

    /** Sends the player's shuffle flag to Soloist unless Soloist already has the same value. */
    public boolean setShuffle(boolean enabled) {
        Boolean known = soloistShuffle.getAndSet(enabled);
        if (Objects.equals(known, enabled)) return true;
        boolean sent = wsClient.send(SoloistCommand.setShuffle(enabled));
        if (!sent) soloistShuffle.compareAndSet(enabled, known);
        return sent;
    }

    /** Sends the player's repeat mode to Soloist unless Soloist already has the same mode. */
    public boolean setRepeat(SoloistEvent.RepeatMode mode) {
        Objects.requireNonNull(mode, "mode");
        SoloistEvent.RepeatMode known = soloistRepeat.getAndSet(mode);
        if (Objects.equals(known, mode)) return true;
        boolean sent = switch (mode) {
            case OFF -> (known != SoloistEvent.RepeatMode.CONTEXT
                    ? wsClient.send(SoloistCommand.setRepeatTrack(false)) : true)
                    && (known != SoloistEvent.RepeatMode.TRACK
                    ? wsClient.send(SoloistCommand.setRepeatContext(false)) : true);
            case CONTEXT -> (known == null || known == SoloistEvent.RepeatMode.TRACK
                    ? wsClient.send(SoloistCommand.setRepeatTrack(false)) : true)
                    && wsClient.send(SoloistCommand.setRepeatContext(true));
            case TRACK -> (known == null || known == SoloistEvent.RepeatMode.CONTEXT
                    ? wsClient.send(SoloistCommand.setRepeatContext(false)) : true)
                    && wsClient.send(SoloistCommand.setRepeatTrack(true));
        };
        if (!sent) soloistRepeat.compareAndSet(mode, known);
        return sent;
    }

    /** Last known shuffle/repeat options reported by Soloist while active, if any. */
    public Optional<SoloistEvent.Options> options() {
        Boolean shuffle = soloistShuffle.get();
        SoloistEvent.RepeatMode repeat = soloistRepeat.get();
        if (shuffle == null || repeat == null) return Optional.empty();
        return Optional.of(new SoloistEvent.Options(shuffle, repeat));
    }

    public boolean seekMs(long positionMs) {
        return wsClient.send(SoloistCommand.seek(positionMs));
    }

    public boolean seekRelativeSeconds(double deltaSeconds) {
        long currentMs = state.get().currentPositionMs(clock.instant());
        long targetMs = Math.max(0L, currentMs + Math.round(deltaSeconds * 1000.0));
        return seekMs(targetMs);
    }

    /** Resets cached state on WebSocket loss (e.g. Soloist crash/restart) so reconnect takeover always fires cleanly. */
    void handleWebSocketDisconnected() {
        LOGGER.debug("{}: disconnected from Soloist WebSocket ({})", playerId, config.deviceName());
        ConnectTrackState prev = state.getAndSet(ConnectTrackState.empty());
        soloistVolume.set(null);
        playerVolumeHeldUntil = Instant.MIN;
        soloistShuffle.set(null);
        soloistRepeat.set(null);
        if (!closed.get() && prev.active()) {
            callbacks.onDeviceDeactivated(playerId);
        }
    }

    /** Package-private hook for unit tests to feed events without needing a live socket. */
    void handleEvent(SoloistEvent event) {
        if (closed.get()) return;
        Instant now = clock.instant();
        ConnectTrackState prev = state.get();
        ConnectTrackState next = prev.apply(event, now);
        state.set(next);

        if (LOGGER.isDebugEnabled() && stateChangedSignificantly(prev, next)) {
            LOGGER.debug("{}: {} -> active={}, status={}, track={}",
                    playerId, event.getClass().getSimpleName(), next.active(), next.status(),
                    next.track() != null ? next.track().title() : "-");
        }

        if (prev.active() && !next.active()) {
            soloistVolume.set(null);
            playerVolumeHeldUntil = Instant.MIN;
            soloistShuffle.set(null);
            soloistRepeat.set(null);
            callbacks.onDeviceDeactivated(playerId);
            return;
        }

        switch (event) {
            case SoloistEvent.PlaybackChanged _ -> dispatchPlaybackTransition(prev, next);
            case SoloistEvent.PlaybackState e -> {
                if (next.active() && e.volume() != null) soloistVolume.set(e.volume());
                if (next.active() && e.options() != null) {
                    soloistShuffle.set(e.options().shuffle());
                    soloistRepeat.set(e.options().repeat());
                }
                dispatchTrackTransition(prev, next);
                dispatchPlaybackTransition(prev, next);
            }
            case SoloistEvent.TrackChanged _ -> dispatchTrackTransition(prev, next);
            case SoloistEvent.VolumeChanged e -> {
                if (next.active() && !Objects.equals(soloistVolume.getAndSet(e.volume()), e.volume())) {
                    callbacks.onVolumeChanged(playerId, e.volume());
                }
            }
            case SoloistEvent.OptionsChanged e -> {
                if (next.active() && e.options() != null) {
                    if (!Objects.equals(soloistShuffle.getAndSet(e.options().shuffle()), e.options().shuffle())) {
                        callbacks.onShuffleChanged(playerId, e.options().shuffle());
                    }
                    if (!Objects.equals(soloistRepeat.getAndSet(e.options().repeat()), e.options().repeat())) {
                        callbacks.onRepeatChanged(playerId, e.options().repeat());
                    }
                }
            }
            case SoloistEvent.CommandResult e -> {
                if (e.command() != null) callbacks.onCommandResult(playerId, e.command(), next);
            }
            case SoloistEvent.Error e -> {
                LOGGER.warn("{}: Soloist error: {}", playerId, e.message());
                callbacks.onError(playerId, e.message());
            }
            case SoloistEvent.AuthState _, SoloistEvent.DeviceChanged _, SoloistEvent.ContextChanged _,
                    SoloistEvent.PositionSync _, SoloistEvent.Ignored _ -> { }
        }
    }

    private void dispatchPlaybackTransition(ConnectTrackState prev, ConnectTrackState next) {
        if (!next.active()) return;
        boolean wasPlaying = prev.active() && prev.status() == SoloistEvent.Status.PLAYING;
        boolean wasBuffering = prev.active() && prev.status() == SoloistEvent.Status.BUFFERING;
        switch (next.status()) {
            case PLAYING -> {
                if (!wasPlaying) callbacks.onPlaybackStartedOrResumed(playerId, next);
            }
            case BUFFERING -> {
                if (wasPlaying) callbacks.onPlaybackBuffering(playerId);
            }
            case PAUSED -> {
                if (wasPlaying || wasBuffering) callbacks.onPlaybackPaused(playerId);
            }
            case STOPPED -> { }
        }
    }

    private void dispatchTrackTransition(ConnectTrackState prev, ConnectTrackState next) {
        if (!next.active() || next.track() == null) return;
        String prevUri = prev.track() != null ? prev.track().uri() : null;
        String nextUri = next.track().uri();
        if (!Objects.equals(prevUri, nextUri)) {
            callbacks.onTrackChanged(playerId, next);
        }
    }

    private static boolean stateChangedSignificantly(ConnectTrackState prev, ConnectTrackState next) {
        String prevUri = prev.track() != null ? prev.track().uri() : null;
        String nextUri = next.track() != null ? next.track().uri() : null;
        return prev.active() != next.active()
                || prev.status() != next.status()
                || !Objects.equals(prevUri, nextUri);
    }

    List<String> buildSoloistCommand() {
        List<String> cmd = new ArrayList<>();
        cmd.add(config.soloistBinary());
        cmd.add("-n");
        cmd.add(config.deviceName());
        cmd.add("-d");
        cmd.add(audioCapture.sinkName());
        cmd.add("-w");
        cmd.add("127.0.0.1:0");
        cmd.add("-D");
        cmd.add(config.dataDir().toString());
        cmd.add("-C");
        cmd.add(config.cacheDir().toString());
        cmd.add("-z");
        cmd.add(String.valueOf(Math.max(100, config.cacheSizeMb())));
        cmd.add("-i");
        cmd.add(String.valueOf(INITIAL_VOLUME));
        return cmd;
    }

    /** The environment of the Soloist process: PipeWire's plus the locked stream volume */
    Map<String, String> soloistEnvironment() {
        Map<String, String> env = new HashMap<>(processEnv);
        env.put("PIPEWIRE_PROPS", PIPEWIRE_PROPS);
        return Map.copyOf(env);
    }

    List<String> buildSetupApiKeyCommand() {
        return List.of(
                config.soloistBinary(),
                "setup-api-key",
                "--data-dir",
                config.dataDir().toString()
        );
    }

    /** Stores the API key via {@code soloist setup-api-key} over stdin so it never appears in process listings. */
    private void installApiKey() throws IOException {
        if (config.apiKey() == null || config.apiKey().isBlank()) return;
        Process proc = launcher.start(buildSetupApiKeyCommand(), processEnv);
        Subprocesses.CommandResult res = Subprocesses.run(
                proc, "soloist-setup-api-key-" + playerId, config.apiKey().trim() + "\n", SETUP_API_KEY_TIMEOUT);
        if (res.exitCode() != 0) {
            throw new IOException("soloist setup-api-key failed (exit " + res.exitCode() + "): " + res.stderr());
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        wsClient.close();
        Thread supervisor = supervisorThread;
        if (supervisor != null) supervisor.interrupt();
        Process proc = activeProcess.getAndSet(null);
        if (proc != null) Subprocesses.terminate(proc, STOP_TIMEOUT);
        audioCapture.close();
    }

    private void superviseLoop() {
        try {
            Files.createDirectories(config.dataDir());
            Files.createDirectories(config.cacheDir());
            installApiKey();
            audioCapture.prepareSink();
        } catch (IOException e) {
            LOGGER.error("{}: failed to prepare Soloist directories, API key or PipeWire sink: {}", playerId, e.getMessage());
            return;
        }

        wsClient.start();

        int consecutiveCrashes = 0;
        long backoffMs = Math.max(10L, initialRestartBackoff.toMillis());
        long maxBackoffMs = Math.max(backoffMs, maxRestartBackoff.toMillis());

        while (!closed.get() && !Thread.currentThread().isInterrupted()) {
            deleteQuietly(config.dataDir().resolve("ws.port"));
            deleteQuietly(config.dataDir().resolve("ws.addr"));

            long launchedAt = clock.millis();
            Process proc;
            try {
                proc = launcher.start(buildSoloistCommand(), soloistEnvironment());
            } catch (IOException e) {
                LOGGER.error("{}: failed to start Soloist ({}): {}", playerId, config.soloistBinary(), e.getMessage());
                consecutiveCrashes++;
                if (consecutiveCrashes >= MAX_CONSECUTIVE_CRASHES || !sleepBackoff(backoffMs)) break;
                backoffMs = Math.min(maxBackoffMs, backoffMs * 2);
                continue;
            }

            activeProcess.set(proc);
            LOGGER.info("{}: started Spotify Soloist as '{}' on sink {}", playerId, config.deviceName(), audioCapture.sinkName());

            Thread outReader = Thread.ofVirtual().name("soloist-out-" + playerId)
                    .start(() -> consumeLogs(proc.getInputStream(), false));
            Thread errReader = Thread.ofVirtual().name("soloist-err-" + playerId)
                    .start(() -> consumeLogs(proc.getErrorStream(), true));

            int exitCode;
            try {
                exitCode = proc.waitFor();
                outReader.join(500);
                errReader.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Subprocesses.terminate(proc, STOP_TIMEOUT);
                break;
            } finally {
                activeProcess.compareAndSet(proc, null);
            }

            if (closed.get()) break;

            if (exitCode == EXIT_CODE_EXPIRED) {
                expired.set(true);
                LOGGER.error("{}: Spotify Soloist binary has expired (exit code {}). Download a fresh binary to resume Spotify Connect.",
                        playerId, exitCode);
                break;
            }

            long uptimeMs = clock.millis() - launchedAt;
            if (uptimeMs >= HEALTHY_UPTIME_MS) {
                consecutiveCrashes = 0;
                backoffMs = Math.max(10L, initialRestartBackoff.toMillis());
            } else {
                consecutiveCrashes++;
            }

            LOGGER.warn("{}: Soloist process exited with code {} after {} ms (attempt {}/{})",
                    playerId, exitCode, uptimeMs, consecutiveCrashes, MAX_CONSECUTIVE_CRASHES);

            if (consecutiveCrashes >= MAX_CONSECUTIVE_CRASHES) {
                LOGGER.error("{}: giving up restarting Soloist after {} consecutive crashes", playerId, consecutiveCrashes);
                break;
            }
            if (!sleepBackoff(backoffMs)) break;
            backoffMs = Math.min(maxBackoffMs, backoffMs * 2);
        }
    }

    private void consumeLogs(InputStream stream, boolean stderr) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                parseExpiryDays(line).ifPresent(days -> {
                    expiresInDays.set(days);
                    if (days <= 14) {
                        LOGGER.warn("{}: Spotify Soloist binary expires in {} days — please update soon", playerId, days);
                    } else {
                        LOGGER.info("{}: Spotify Soloist binary expires in {} days", playerId, days);
                    }
                });
                if (stderr || isDiagnosticWarning(line)) {
                    LOGGER.warn("soloist ({}): {}", playerId, line);
                } else {
                    LOGGER.debug("soloist ({}): {}", playerId, line);
                }
            }
        } catch (IOException ignored) {
            // process closed
        }
    }

    private static boolean isDiagnosticWarning(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        return lower.contains("error") || lower.contains("warn") || lower.contains("failed")
                || lower.contains("panic") || lower.contains("fatal");
    }

    static Optional<Integer> parseExpiryDays(String line) {
        Matcher m = EXPIRES_PATTERN.matcher(line);
        if (!m.find()) return Optional.empty();
        try {
            return Optional.of(Integer.parseInt(m.group(1)));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private boolean sleepBackoff(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // ignored
        }
    }
}
