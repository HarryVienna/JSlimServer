package net.haraldkreuzer.jslimserver.plugins.spotify;

import jakarta.annotation.PreDestroy;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Coordinates one {@link SoloistSession} per enabled, connected Squeezebox player and bridges Soloist events
 * into JSlimServer via {@link PlayerControl} (using {@link PlayerCommand.Source#PLUGIN} for loop prevention).
 * <p>
 * All blocking subprocess/PipeWire operations run off the players' mailboxes on virtual threads.
 */
@Component
@ConditionalOnPlugin(value = SpotifyPlugin.ID, enabledByDefault = SpotifyPlugin.ENABLED_BY_DEFAULT)
public class SoloistManager implements SoloistSession.Callbacks {

    private static final Logger LOGGER = LoggerFactory.getLogger(SoloistManager.class);
    /** Grace period after a disconnect before stopping Soloist so brief Wi-Fi drops keep the device in Spotify. */
    static final Duration DEFAULT_DISCONNECT_GRACE = Duration.ofSeconds(60);
    /** Companion update script expected next to the configured {@code soloist} binary. */
    static final String UPDATE_SCRIPT_NAME = "update-soloist.sh";
    /** Automatic renewal runs once any binary has at most this many days left (or has already expired). */
    static final int AUTO_UPDATE_THRESHOLD_DAYS = 14;
    static final Duration AUTO_UPDATE_INITIAL_DELAY = Duration.ofMinutes(5);
    static final Duration AUTO_UPDATE_CHECK_INTERVAL = Duration.ofHours(6);
    static final Duration AUTO_UPDATE_RETRY_COOLDOWN = Duration.ofHours(12);
    static final Duration UPDATE_SCRIPT_TIMEOUT = Duration.ofSeconds(120);
    /** Maximum wait for Soloist to confirm a {@link #playUri} request before discarding its pending fade-in. */
    static final Duration PENDING_PLAY_TTL = Duration.ofSeconds(15);
    /** Short window after aborting a pending play so an already-in-flight PLAYING event does not hijack the player. */
    static final Duration CANCELLED_PLAY_TTL = Duration.ofSeconds(3);

    /**
     * Per-player state of an in-flight {@link #playUri} request — read and written exclusively on that player's
     * mailbox thread ({@link PlayerMailboxes#of}).
     */
    private record PendingPlay(Double fadeIn, boolean cancelled, Instant expiresAt) {
        static PendingPlay waiting(Double fadeIn, Instant expiresAt) {
            return new PendingPlay(fadeIn, false, expiresAt);
        }

        static PendingPlay cancelled(Instant expiresAt) {
            return new PendingPlay(null, true, expiresAt);
        }

        boolean isExpired(Instant now) {
            return now.isAfter(expiresAt);
        }
    }

    @FunctionalInterface
    interface SessionFactory {
        SoloistSession create(PlayerId playerId, SoloistSession.Config config, SpotifySettings settings,
                              SoloistSession.Callbacks callbacks);
    }

    /** Hook for running the companion {@code update-soloist.sh} script (overridden in unit tests). */
    @FunctionalInterface
    interface ScriptRunner {
        Subprocesses.CommandResult run(Path script, Path targetDir, Duration timeout) throws IOException;
    }

    private final Players players;
    private final PlayerQueries queries;
    private final PlayerControl control;
    private final PlayerMailboxes mailboxes;
    private final PlayerSettingsService playerSettings;
    private final SettingsStore settingsStore;
    private final Translations translations;
    private final boolean supportedOs;
    private final Duration disconnectGrace;
    private final SessionFactory sessionFactory;
    private final ScriptRunner scriptRunner;
    private final Clock clock;
    private final Duration autoUpdateRetryCooldown;

    private final ConcurrentHashMap<PlayerId, SoloistSession> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<PlayerId, ScheduledFuture<?>> pendingDisconnects = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<PlayerId, PendingPlay> pendingPlays = new ConcurrentHashMap<>();
    /** The check after {@link SoloistSession#PLAYER_VOLUME_HOLD} that Soloist is at the player's volume */
    private final ConcurrentHashMap<PlayerId, ScheduledFuture<?>> volumeChecks = new ConcurrentHashMap<>();
    private final Object reconcileLock = new Object();
    private final ExecutorService lifecycleExecutor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("spotify-lifecycle-", 0).factory());
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("spotify-sched-", 0).factory());
    private final AtomicBoolean warnedUnsupportedOs = new AtomicBoolean();
    private final AtomicBoolean warnedMissingApiKey = new AtomicBoolean();
    private final AtomicBoolean warnedMissingUpdateScript = new AtomicBoolean();
    private final AtomicBoolean shuttingDown = new AtomicBoolean();
    private final AtomicReference<Instant> lastAutoUpdateAttempt = new AtomicReference<>();

    @Autowired
    public SoloistManager(Players players, PlayerQueries queries, PlayerControl control, PlayerMailboxes mailboxes,
                          PlayerSettingsService playerSettings, SettingsStore settingsStore,
                          Translations translations) {
        this(players, queries, control, mailboxes, playerSettings, settingsStore, translations,
                PipeWireAudioCapture.isLinux(), DEFAULT_DISCONNECT_GRACE,
                (id, config, settings, callbacks) -> new SoloistSession(
                        id, config, new PipeWireAudioCapture(id, settings), callbacks),
                SoloistManager::runUpdateScript,
                Clock.systemUTC(),
                AUTO_UPDATE_CHECK_INTERVAL,
                AUTO_UPDATE_RETRY_COOLDOWN);
    }

    SoloistManager(Players players, PlayerQueries queries, PlayerControl control, PlayerMailboxes mailboxes,
                   PlayerSettingsService playerSettings, SettingsStore settingsStore, Translations translations,
                   boolean supportedOs, Duration disconnectGrace, SessionFactory sessionFactory) {
        this(players, queries, control, mailboxes, playerSettings, settingsStore, translations, supportedOs,
                disconnectGrace, sessionFactory, SoloistManager::runUpdateScript, Clock.systemUTC(),
                Duration.ZERO, AUTO_UPDATE_RETRY_COOLDOWN);
    }

    SoloistManager(Players players, PlayerQueries queries, PlayerControl control, PlayerMailboxes mailboxes,
                   PlayerSettingsService playerSettings, SettingsStore settingsStore, Translations translations,
                   boolean supportedOs, Duration disconnectGrace, SessionFactory sessionFactory,
                   ScriptRunner scriptRunner, Clock clock,
                   Duration autoUpdateCheckInterval, Duration autoUpdateRetryCooldown) {
        this.players = players;
        this.queries = queries;
        this.control = control;
        this.mailboxes = mailboxes;
        this.playerSettings = playerSettings;
        this.settingsStore = settingsStore;
        this.translations = Objects.requireNonNull(translations, "translations");
        this.supportedOs = supportedOs;
        this.disconnectGrace = disconnectGrace;
        this.sessionFactory = sessionFactory;
        this.scriptRunner = scriptRunner;
        this.clock = clock;
        this.autoUpdateRetryCooldown = autoUpdateRetryCooldown;
        if (!supportedOs) {
            LOGGER.info("Spotify Connect plugin is passive on '{}' (PipeWire capture requires Linux)",
                    System.getProperty("os.name"));
            warnedUnsupportedOs.set(true);
        } else if (autoUpdateCheckInterval != null && !autoUpdateCheckInterval.isZero()
                && !autoUpdateCheckInterval.isNegative()) {
            long intervalMs = autoUpdateCheckInterval.toMillis();
            long initialDelayMs = Math.min(AUTO_UPDATE_INITIAL_DELAY.toMillis(), intervalMs);
            scheduler.scheduleWithFixedDelay(this::safeAutoUpdateCheck, initialDelayMs, intervalMs, TimeUnit.MILLISECONDS);
        }
    }

    public Optional<SoloistSession> session(PlayerId playerId) {
        return Optional.ofNullable(sessions.get(playerId));
    }

    /** Restarts all active sessions and reconciles all connected players. */
    public void restartAll() {
        if (shuttingDown.get()) return;
        lifecycleExecutor.execute(() -> {
            synchronized (reconcileLock) {
                closeAllSessions();
                reconcileConnectedPlayers();
            }
        });
    }

    /** Runs the companion {@code update-soloist.sh} script off the caller's thread and restarts all sessions. */
    public CompletableFuture<ActionResult> updateSoloistAsync() {
        CompletableFuture<ActionResult> future = new CompletableFuture<>();
        Thread.ofVirtual().name("spotify-update").start(() -> {
            try {
                future.complete(updateSoloist());
            } catch (RuntimeException e) {
                LOGGER.error("Unexpected error while updating Spotify Soloist", e);
                future.complete(new ActionResult.Failed("PLUGIN_SPOTIFY_UPDATE_FAILED",
                        List.of(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()), Map.of()));
            }
        });
        return future;
    }

    /**
     * Stops all active Soloist sessions, executes {@code update-soloist.sh} located beside the configured
     * {@code soloist} binary, and restarts all connected players afterwards (even if the script fails).
     */
    ActionResult updateSoloist() {
        if (!supportedOs) {
            return new ActionResult.Done("PLUGIN_SPOTIFY_STATUS_PASSIVE");
        }
        if (shuttingDown.get()) {
            return new ActionResult.Failed("PLUGIN_SPOTIFY_UPDATE_FAILED", List.of("Server is shutting down"), Map.of());
        }
        SpotifySettings global = settingsStore.get(SpotifySettings.AREA);
        Optional<Path> scriptOpt = resolveUpdateScript(global.soloistBinary());
        if (scriptOpt.isEmpty() || !Files.isRegularFile(scriptOpt.get())) {
            String expected = scriptOpt.map(Path::toString).orElse(UPDATE_SCRIPT_NAME);
            return new ActionResult.Failed("PLUGIN_SPOTIFY_UPDATE_NO_SCRIPT", List.of(expected), Map.of());
        }
        Path script = scriptOpt.get();
        if (!isScriptExecutable(script)) {
            return new ActionResult.Failed("PLUGIN_SPOTIFY_UPDATE_NOT_EXECUTABLE", List.of(script.toString()), Map.of());
        }

        synchronized (reconcileLock) {
            closeAllSessions();
            try {
                LOGGER.info("Updating Spotify Soloist via {}", script);
                Subprocesses.CommandResult res = scriptRunner.run(script, script.getParent(), UPDATE_SCRIPT_TIMEOUT);
                if (res.exitCode() != 0) {
                    String detail = !res.stderr().isBlank() ? res.stderr() : "exit code " + res.exitCode();
                    LOGGER.warn("Spotify Soloist update script failed (exit {}): {}", res.exitCode(), detail);
                    return new ActionResult.Failed("PLUGIN_SPOTIFY_UPDATE_FAILED", List.of(detail), Map.of());
                }
                warnedMissingUpdateScript.set(false);
                String version = lastNonBlankLine(res.stdout());
                LOGGER.info("Spotify Soloist update succeeded: {}", version.isEmpty() ? "(no output)" : version);
                return version.isEmpty()
                        ? new ActionResult.Done("PLUGIN_SPOTIFY_UPDATE_OK_PLAIN")
                        : new ActionResult.Done("PLUGIN_SPOTIFY_UPDATE_OK", List.of(version));
            } catch (IOException e) {
                LOGGER.warn("Spotify Soloist update failed: {}", e.getMessage());
                return new ActionResult.Failed("PLUGIN_SPOTIFY_UPDATE_FAILED", List.of(e.getMessage()), Map.of());
            } finally {
                if (!shuttingDown.get()) {
                    reconcileConnectedPlayers();
                }
            }
        }
    }

    /**
     * Checks whether any running Soloist binary is expired or within {@link #AUTO_UPDATE_THRESHOLD_DAYS} days of
     * expiry, and runs {@link #updateSoloist()} once no player is actively streaming Spotify.
     */
    void maybeAutoUpdate() {
        if (!supportedOs || shuttingDown.get() || sessions.isEmpty()) return;

        boolean anyExpired = sessions.values().stream().anyMatch(SoloistSession::isExpired);
        Optional<Integer> minExpiry = sessions.values().stream()
                .map(SoloistSession::expiresInDays)
                .flatMap(Optional::stream)
                .min(Integer::compareTo);
        boolean expiringSoon = minExpiry.map(days -> days <= AUTO_UPDATE_THRESHOLD_DAYS).orElse(false);
        if (!anyExpired && !expiringSoon) return;

        Instant now = clock.instant();
        Instant lastAttempt = lastAutoUpdateAttempt.get();
        if (lastAttempt != null && now.isBefore(lastAttempt.plus(autoUpdateRetryCooldown))) return;

        Optional<Path> scriptOpt = resolveUpdateScript(settingsStore.get(SpotifySettings.AREA).soloistBinary());
        if (scriptOpt.isEmpty() || !Files.isRegularFile(scriptOpt.get()) || !isScriptExecutable(scriptOpt.get())) {
            if (warnedMissingUpdateScript.compareAndSet(false, true)) {
                LOGGER.warn("Spotify Soloist binary needs renewal (expired={}, minDays={}), but no executable {} was found beside the binary",
                        anyExpired, minExpiry.map(Object::toString).orElse("?"), UPDATE_SCRIPT_NAME);
            }
            return;
        }

        if (!anyExpired && isAnySessionStreaming()) {
            LOGGER.debug("Deferring automatic Spotify Soloist renewal while playback is active");
            return;
        }

        lastAutoUpdateAttempt.set(now);
        LOGGER.info("Starting automatic Spotify Soloist renewal (expired={}, minDays={})",
                anyExpired, minExpiry.map(Object::toString).orElse("?"));
        updateSoloist();
    }

    private void safeAutoUpdateCheck() {
        try {
            maybeAutoUpdate();
        } catch (RuntimeException e) {
            LOGGER.warn("Automatic Spotify Soloist update check failed", e);
        }
    }

    private boolean isAnySessionStreaming() {
        return sessions.values().stream().anyMatch(session -> {
            ConnectTrackState st = session.state();
            return st.active() && (st.status() == SoloistEvent.Status.PLAYING
                    || st.status() == SoloistEvent.Status.BUFFERING);
        });
    }

    private void reconcileConnectedPlayers() {
        for (Player player : players.all()) {
            if (player.connected()) reconcilePlayer(player.id());
        }
    }

    static Optional<Path> resolveUpdateScript(String soloistBinary) {
        if (soloistBinary == null || soloistBinary.isBlank()) return Optional.empty();
        Path parent = Path.of(soloistBinary.trim()).getParent();
        if (parent == null) return Optional.empty();
        return Optional.of(parent.resolve(UPDATE_SCRIPT_NAME));
    }

    private static boolean isScriptExecutable(Path script) {
        return !PipeWireAudioCapture.isLinux() || Files.isExecutable(script);
    }

    private static Subprocesses.CommandResult runUpdateScript(Path script, Path targetDir, Duration timeout)
            throws IOException {
        Process proc = Subprocesses.start(List.of(script.toString(), targetDir.toString()), Map.of());
        return Subprocesses.run(proc, "soloist-update", null, timeout);
    }

    private static String lastNonBlankLine(String text) {
        if (text == null || text.isBlank()) return "";
        String last = "";
        for (String line : text.lines().toList()) {
            if (!line.isBlank()) last = line.trim();
        }
        return last;
    }

    /** Localized status result for the server-wide status plugin action. */
    public ActionResult statusResult() {
        if (!supportedOs) {
            return new ActionResult.Done("PLUGIN_SPOTIFY_STATUS_PASSIVE");
        }
        SpotifySettings global = settingsStore.get(SpotifySettings.AREA);
        if (!global.hasApiKey()) {
            return new ActionResult.Failed("PLUGIN_SPOTIFY_STATUS_NO_API_KEY");
        }
        int total = sessions.size();
        long connected = sessions.values().stream().filter(SoloistSession::isConnected).count();
        long expired = sessions.values().stream().filter(SoloistSession::isExpired).count();
        if (expired > 0) {
            return new ActionResult.Failed("PLUGIN_SPOTIFY_STATUS_EXPIRED", List.of(expired), java.util.Map.of());
        }
        Optional<Integer> minExpiry = sessions.values().stream()
                .map(SoloistSession::expiresInDays)
                .flatMap(Optional::stream)
                .min(Integer::compareTo);
        if (minExpiry.isPresent()) {
            return new ActionResult.Done("PLUGIN_SPOTIFY_STATUS_OK_EXPIRY", List.of(connected, total, minExpiry.get()));
        }
        return new ActionResult.Done("PLUGIN_SPOTIFY_STATUS_OK", List.of(connected, total));
    }

    // =================================================================================================================
    // Lifecycle & Settings Events
    // =================================================================================================================

    @EventListener
    public void onConnected(PlayerEvent.Connected event) {
        cancelPendingDisconnect(event.playerId());
        scheduleReconcile(event.playerId());
    }

    @EventListener
    public void onReconnected(PlayerEvent.Reconnected event) {
        cancelPendingDisconnect(event.playerId());
        scheduleReconcile(event.playerId());
    }

    @EventListener
    public void onDisconnected(PlayerEvent.Disconnected event) {
        scheduleGraceStop(event.playerId());
    }

    @EventListener
    public void onForgotten(PlayerEvent.Forgotten event) {
        cancelPendingDisconnect(event.playerId());
        scheduleStop(event.playerId());
    }

    @EventListener
    public void onGlobalSettingsChanged(SettingsChanged.Global<SpotifySettings> event) {
        if (shuttingDown.get()) return;
        warnedMissingApiKey.set(false);
        warnedMissingUpdateScript.set(false);
        lastAutoUpdateAttempt.set(null);
        lifecycleExecutor.execute(() -> {
            synchronized (reconcileLock) {
                Set<PlayerId> known = new LinkedHashSet<>(sessions.keySet());
                for (Player player : players.all()) {
                    if (player.connected()) known.add(player.id());
                }
                for (PlayerId id : known) {
                    reconcilePlayer(id);
                }
            }
        });
    }

    @EventListener
    public void onPlayerSpotifySettingsChanged(SettingsChanged.PerPlayer<PlayerSpotifySettings> event) {
        scheduleReconcile(event.playerId());
    }

    @EventListener
    public void onPlayerSettingsChanged(SettingsChanged.PerPlayer<PlayerSettings> event) {
        if (!Objects.equals(event.before().name(), event.after().name())) {
            scheduleReconcile(event.playerId());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (!shuttingDown.compareAndSet(false, true)) return;
        scheduler.shutdownNow();
        pendingDisconnects.clear();
        lifecycleExecutor.shutdownNow();
        synchronized (reconcileLock) {
            closeAllSessions();
        }
        pendingPlays.clear();
        volumeChecks.values().forEach(check -> check.cancel(false));
        volumeChecks.clear();
    }

    private void scheduleGraceStop(PlayerId playerId) {
        if (shuttingDown.get() || !sessions.containsKey(playerId)) return;
        cancelPendingDisconnect(playerId);
        long delayMs = Math.max(0L, disconnectGrace.toMillis());
        if (delayMs == 0L) {
            scheduleStop(playerId);
            return;
        }
        ScheduledFuture<?> future = scheduler.schedule(() -> {
            pendingDisconnects.remove(playerId);
            if (shuttingDown.get()) return;
            lifecycleExecutor.execute(() -> {
                synchronized (reconcileLock) {
                    boolean connected = players.of(playerId).map(Player::connected).orElse(false);
                    if (!connected) stopPlayer(playerId);
                }
            });
        }, delayMs, TimeUnit.MILLISECONDS);
        pendingDisconnects.put(playerId, future);
    }

    private void cancelPendingDisconnect(PlayerId playerId) {
        ScheduledFuture<?> existing = pendingDisconnects.remove(playerId);
        if (existing != null) existing.cancel(false);
    }

    private void scheduleReconcile(PlayerId playerId) {
        if (shuttingDown.get()) return;
        lifecycleExecutor.execute(() -> {
            synchronized (reconcileLock) {
                try {
                    reconcilePlayer(playerId);
                } catch (RuntimeException e) {
                    LOGGER.error("{}: failed to reconcile Spotify Connect session", playerId, e);
                }
            }
        });
    }

    private void scheduleStop(PlayerId playerId) {
        if (shuttingDown.get()) return;
        lifecycleExecutor.execute(() -> {
            synchronized (reconcileLock) {
                try {
                    stopPlayer(playerId);
                } catch (RuntimeException e) {
                    LOGGER.error("{}: failed to stop Spotify Connect session", playerId, e);
                }
            }
        });
    }

    /** Synchronous package-private reconcile for deterministic unit testing. */
    void reconcilePlayer(PlayerId playerId) {
        if (shuttingDown.get()) return;
        if (!supportedOs) {
            if (warnedUnsupportedOs.compareAndSet(false, true)) {
                LOGGER.info("Spotify Connect plugin is passive on '{}'", System.getProperty("os.name"));
            }
            return;
        }

        Optional<Player> maybePlayer = players.of(playerId);
        if (maybePlayer.isEmpty() || !maybePlayer.get().connected()) {
            stopPlayer(playerId);
            return;
        }

        SpotifySettings global = settingsStore.get(SpotifySettings.AREA);
        if (!global.hasApiKey()) {
            if (warnedMissingApiKey.compareAndSet(false, true)) {
                LOGGER.info("Spotify Connect API key is not configured — sessions will start once an API key is saved");
            }
            stopPlayer(playerId);
            return;
        }

        // PlayerEvent.Connected fires right before PlayerConnections calls playerSettings.open(id);
        // open(id) is idempotent and runs in the player's mailbox, guaranteeing all per-player areas are loaded.
        playerSettings.open(playerId);
        PlayerSpotifySettings perPlayer = playerSettings.get(PlayerSpotifySettings.AREA, playerId);
        if (!perPlayer.enabled()) {
            stopPlayer(playerId);
            return;
        }

        SoloistSession.Config desired = buildConfig(playerId, global, perPlayer);
        SoloistSession existing = sessions.get(playerId);
        if (existing != null && existing.config().equals(desired) && !existing.isExpired()) {
            return;
        }

        stopPlayer(playerId);
        SoloistSession created = sessionFactory.create(playerId, desired, global, this);
        sessions.put(playerId, created);
        created.start();
    }

    void stopPlayer(PlayerId playerId) {
        SoloistSession removed = sessions.remove(playerId);
        ScheduledFuture<?> volumeCheck = volumeChecks.remove(playerId);
        if (volumeCheck != null) volumeCheck.cancel(false);
        if (removed != null) {
            removed.close();
            if (!shuttingDown.get()) {
                mailboxes.of(playerId).post(() -> pendingPlays.remove(playerId));
            }
            LOGGER.info("{}: stopped Spotify Connect session", playerId);
        }
    }

    private void closeAllSessions() {
        List<PlayerId> ids = new ArrayList<>(sessions.keySet());
        for (PlayerId id : ids) {
            stopPlayer(id);
        }
    }

    private SoloistSession.Config buildConfig(PlayerId playerId, SpotifySettings global,
                                              PlayerSpotifySettings perPlayer) {
        PlayerSettings base = playerSettings.get(PlayerSettings.AREA, playerId);
        String deviceName = perPlayer.deviceNameOverride()
                .filter(name -> !name.isBlank())
                .orElseGet(() -> base.name() != null && !base.name().isBlank() ? base.name() : playerId.value());

        Path baseDir = global.dataDir()
                .filter(path -> !path.isBlank())
                .map(Path::of)
                .orElseGet(() -> settingsStore.directory().resolve("plugins").resolve("spotify"));
        String sanitized = playerId.value().replaceAll("[^a-zA-Z0-9]", "_");
        Path playerDir = baseDir.resolve(sanitized);

        return new SoloistSession.Config(
                deviceName,
                global.soloistBinary(),
                global.apiKey(),
                playerDir.resolve("data"),
                playerDir.resolve("cache"),
                global.cacheSizeMb(),
                global.audioFormat(),
                global.pwRecordBinary(),
                global.pactlBinary()
        );
    }

    /**
     * Starts a player-independent Spotify URI (favorite, preset or alarm sound, e.g. {@code spotify:playlist:...}) on
     * {@code playerId}. Called on the player's mailbox thread from {@code overridePlayback}; does not load
     * {@code spotifyconnect://<playerId>} immediately, waiting for Soloist to report {@code PLAYING} (or acknowledge
     * {@code play} while already playing) so there is no leading silence and failed URIs never leave a silent stream
     * running.
     */
    public void playUri(PlayerId playerId, String uri, Double fadeIn) {
        SoloistSession session = sessions.get(playerId);
        if (session == null) {
            LOGGER.warn("{}: cannot play {} — Spotify Connect is not enabled for this player", playerId, uri);
            showErrorInMailbox(playerId, "PLUGIN_SPOTIFY_ERROR_NOT_ENABLED");
            return;
        }
        if (!session.state().loggedIn()) {
            LOGGER.warn("{}: cannot play {} — Spotify Soloist is not logged in for this player", playerId, uri);
            showErrorInMailbox(playerId, "PLUGIN_SPOTIFY_ERROR_NOT_LOGGED_IN");
            return;
        }
        PendingPlay pending = PendingPlay.waiting(fadeIn, clock.instant().plus(PENDING_PLAY_TTL));
        pendingPlays.put(playerId, pending);
        // If Soloist is already active on this player, apply the player's/alarm's shuffle & repeat before starting
        // so even the very first track respects shuffle.
        if (session.state().active()) {
            showPlayerOptions(playerId);
        }
        if (!session.play(uri)) {
            pendingPlays.remove(playerId, pending);
            LOGGER.warn("{}: failed to send play command for {} to Soloist", playerId, uri);
            showErrorInMailbox(playerId, "PLUGIN_SPOTIFY_ERROR_PLAY_FAILED");
            return;
        }
        LOGGER.info("{}: requested Spotify URI {} (waiting for Soloist playback)", playerId, uri);
    }

    /**
     * Cancels an unfulfilled {@link #playUri} request on the player's mailbox thread (e.g. when the user switches to
     * radio, stops, pauses or powers off before Soloist has reported {@code PLAYING}). Marks it cancelled for a brief
     * window so an already-in-flight {@code PLAYING} event cannot take over the player.
     *
     * @return {@code true} if a live (non-expired, waiting) pending play was cancelled
     */
    boolean cancelPendingPlay(PlayerId playerId) {
        Instant now = clock.instant();
        PendingPlay pending = pendingPlays.get(playerId);
        if (pending == null || pending.isExpired(now)) {
            pendingPlays.remove(playerId);
            return false;
        }
        if (pending.cancelled()) return false;
        pendingPlays.put(playerId, PendingPlay.cancelled(now.plus(CANCELLED_PLAY_TTL)));
        return true;
    }

    private PendingPlay takeActivePendingPlay(PlayerId playerId) {
        PendingPlay pending = pendingPlays.remove(playerId);
        return pending != null && !pending.isExpired(clock.instant()) ? pending : null;
    }

    private void showErrorInMailbox(PlayerId playerId, String messageToken) {
        players.of(playerId).ifPresent(player ->
                Display.showBriefly(player, DisplayParts.of(
                        translations.text(player.profile(), "PLUGIN_SPOTIFY_MODULE_NAME"),
                        translations.text(player.profile(), messageToken)), 0));
    }

    // =================================================================================================================
    // SoloistSession.Callbacks -> JSlimServer PlayerControl
    // =================================================================================================================

    @Override
    public void onPlaybackStartedOrResumed(PlayerId playerId, ConnectTrackState state) {
        mailboxes.of(playerId).post(() -> {
            PendingPlay pending = takeActivePendingPlay(playerId);
            if (pending != null && pending.cancelled()) {
                // Late PLAYING from an already-aborted playUri: do not hijack the player; pause Soloist now that it is active
                session(playerId).ifPresent(SoloistSession::pause);
                return;
            }
            startOrResumePlayerInMailbox(playerId, state, pending != null ? pending.fadeIn() : null, pending != null);
        });
    }

    @Override
    public void onCommandResult(PlayerId playerId, String command, ConnectTrackState state) {
        // Switching Playlist A -> Playlist B (or re-pressing the active preset) while Soloist is already PLAYING may
        // not pass through BUFFERING, so dispatchPlaybackTransition would not fire onPlaybackStartedOrResumed again.
        if (!"play".equals(command) || !state.active() || state.status() != SoloistEvent.Status.PLAYING) return;
        mailboxes.of(playerId).post(() -> {
            PendingPlay pending = takeActivePendingPlay(playerId);
            if (pending == null) return;
            if (pending.cancelled()) {
                session(playerId).ifPresent(SoloistSession::pause);
                return;
            }
            startOrResumePlayerInMailbox(playerId, state, pending.fadeIn(), true);
        });
    }

    @Override
    public void onError(PlayerId playerId, String message) {
        mailboxes.of(playerId).post(() -> {
            PendingPlay pending = takeActivePendingPlay(playerId);
            if (pending != null && !pending.cancelled()) {
                showErrorInMailbox(playerId, "PLUGIN_SPOTIFY_ERROR_PLAY_FAILED");
            }
        });
    }

    private void startOrResumePlayerInMailbox(PlayerId playerId, ConnectTrackState state, Double fadeIn,
                                              boolean applyPlayerOptions) {
        String url = SpotifyProtocol.url(playerId);
        Optional<PlayerStatus> spotify = spotifyStatus(playerId, url);
        if (spotify.isPresent()) {
            PlayerStatus status = spotify.get();
            // also when the player already plays (Play on the player): its volume may have changed meanwhile
            showPlayerVolume(playerId);
            if (applyPlayerOptions) showPlayerOptions(playerId);
            switch (status.mode()) {
                case PLAY -> { return; }
                // Player was smoothly paused on buffering (skip/seek): restart stream cleanly to flush old buffer
                case PAUSE -> executePlugin(playerId, new PlayerCommand.Jump(status.currentIndex(), false, false));
                case STOP -> executePlugin(playerId, new PlayerCommand.Play());
            }
            notifyTitle(playerId, url, state);
            return;
        }

        SoloistEvent.TrackInfo track = state.track();
        String title = track != null && track.title() != null ? track.title() : "Spotify Connect";
        String cover = track != null ? track.coverUrl() : null;
        double duration = track != null ? track.durationSeconds() : 0.0;
        RemoteEntry entry = new RemoteEntry(url, title, cover, duration);

        LOGGER.info("{}: Spotify Connect takeover -> loading {}", playerId, url);
        executePlugin(playerId, new PlayerCommand.Load(
                List.of(entry), 0, null, false, PlayerCommand.Origin.ITEM, fadeIn));
        showPlayerVolume(playerId);
        if (applyPlayerOptions) {
            // Triggered from JSlimServer (favorite, preset, alarm): the player's/alarm's shuffle & repeat win
            showPlayerOptions(playerId);
        } else {
            // Triggered from the Spotify app: reflect Spotify's shuffle & repeat in the player UI
            session(playerId).flatMap(SoloistSession::options)
                    .ifPresent(options -> applySpotifyOptionsInMailbox(playerId, options));
        }
    }

    @Override
    public void onPlaybackBuffering(PlayerId playerId) {
        mailboxes.of(playerId).post(() -> spotifyStatus(playerId, SpotifyProtocol.url(playerId))
                .filter(status -> status.mode() == PlayerStatus.Mode.PLAY)
                // Pause smoothly on manual skip/seek so the player fades out cleanly without crackling or stuttering
                // on the tail of the previous track; onPlaybackStartedOrResumed then restarts the stream fresh.
                .ifPresent(status -> executePlugin(playerId, new PlayerCommand.Pause(true))));
    }

    @Override
    public void onPlaybackPaused(PlayerId playerId) {
        mailboxes.of(playerId).post(() -> {
            PendingPlay pending = pendingPlays.get(playerId);
            if (pending != null && pending.cancelled()) pendingPlays.remove(playerId);
            spotifyStatus(playerId, SpotifyProtocol.url(playerId))
                    .filter(status -> !playbackStopped(playerId))
                    // Stop the live capture stream instead of leaving pw-record pumping silence into a paused player buffer
                    .ifPresent(status -> executePlugin(playerId, new PlayerCommand.Stop()));
        });
    }

    @Override
    public void onTrackChanged(PlayerId playerId, ConnectTrackState state) {
        mailboxes.of(playerId).post(() -> {
            String url = SpotifyProtocol.url(playerId);
            if (spotifyStatus(playerId, url).isEmpty()) return;
            String title = state.track() != null && state.track().title() != null ? state.track().title() : "Spotify Connect";
            control.notifyStreamTitle(playerId, url, title);
        });
    }

    @Override
    public void onDeviceDeactivated(PlayerId playerId) {
        mailboxes.of(playerId).post(() -> spotifyStatus(playerId, SpotifyProtocol.url(playerId))
                .filter(status -> !playbackStopped(playerId))
                .ifPresent(status -> executePlugin(playerId, new PlayerCommand.Stop())));
    }

    /**
     * The Spotify app changed the volume: the player applies it (Soloist's own stream stays at 100 %,
     * {@link SoloistSession#PIPEWIRE_PROPS}), only while the player is on Spotify
     */
    @Override
    public void onVolumeChanged(PlayerId playerId, int volume) {
        mailboxes.of(playerId).post(() -> {
            if (spotifyStatus(playerId, SpotifyProtocol.url(playerId)).isEmpty()) return;
            // checked here, not when it arrived: a report already on its way when the player sent its volume (the
            // app's old volume at a start from the server) is processed after it
            if (session(playerId).filter(SoloistSession::holdsPlayerVolume).isPresent()) {
                LOGGER.debug("{}: Spotify volume {} ignored, the player's holds", playerId, volume);
                return;
            }
            // the stored volume: a muted player (negative) is unmuted by a change in the app, as by any volume change
            if (playerSettings.get(PlayerSettings.AREA, playerId).audio().volume() == volume) return;
            executePlugin(playerId, new PlayerCommand.SetVolume(volume, false));
        });
    }

    @Override
    public void onShuffleChanged(PlayerId playerId, boolean enabled) {
        mailboxes.of(playerId).post(() -> {
            if (spotifyStatus(playerId, SpotifyProtocol.url(playerId)).isEmpty()) return;
            applySpotifyShuffleInMailbox(playerId, enabled);
        });
    }

    @Override
    public void onRepeatChanged(PlayerId playerId, SoloistEvent.RepeatMode mode) {
        mailboxes.of(playerId).post(() -> {
            if (spotifyStatus(playerId, SpotifyProtocol.url(playerId)).isEmpty()) return;
            applySpotifyRepeatInMailbox(playerId, mode);
        });
    }

    /**
     * The app shows the player's volume: when Spotify starts (again) on the player — the player's wins, so a high
     * volume left in the app from before never gets loud here — and when the player's volume changes (knob, alarm,
     * WebUI). Once the hold is over, Soloist is checked to be at the player's volume.
     */
    void showPlayerVolume(PlayerId playerId) {
        session(playerId).ifPresent(session -> {
            session.setVolume(playerVolume(playerId));
            if (session.holdsPlayerVolume()) checkVolumeAfterHold(playerId);
        });
    }

    /**
     * A report of an older volume that came late kept Soloist (and the app) there: it gets the player's once more.
     * One check per player, a newer one replaces it — turning the knob makes one, not twenty.
     */
    private void checkVolumeAfterHold(PlayerId playerId) {
        ScheduledFuture<?> check = mailboxes.of(playerId).schedule(() -> {
            volumeChecks.remove(playerId);
            // the player went on to something else meanwhile (a radio station), its volume is not Spotify's
            if (spotifyStatus(playerId, SpotifyProtocol.url(playerId)).isEmpty()) return;
            session(playerId).filter(session -> session.state().active())
                    .ifPresent(session -> session.setVolume(playerVolume(playerId)));
        }, SoloistSession.PLAYER_VOLUME_HOLD);
        ScheduledFuture<?> replaced = volumeChecks.put(playerId, check);
        if (replaced != null) replaced.cancel(false);
    }

    /** Pushes the player's current shuffle and repeat settings to Soloist (used when JSlimServer initiates playback). */
    private void showPlayerOptions(PlayerId playerId) {
        PlayerSettings.Playback pb = playerSettings.get(PlayerSettings.AREA, playerId).playback();
        session(playerId).ifPresent(session -> {
            session.setShuffle(pb.shuffle() != PlayerSettings.Shuffle.OFF);
            session.setRepeat(toSoloistRepeat(pb.repeat()));
        });
    }

    private void applySpotifyOptionsInMailbox(PlayerId playerId, SoloistEvent.Options options) {
        applySpotifyShuffleInMailbox(playerId, options.shuffle());
        applySpotifyRepeatInMailbox(playerId, options.repeat());
    }

    private void applySpotifyShuffleInMailbox(PlayerId playerId, boolean enabled) {
        PlayerSettings.Shuffle current = playerSettings.get(PlayerSettings.AREA, playerId).playback().shuffle();
        if (enabled && current == PlayerSettings.Shuffle.OFF) {
            executePlugin(playerId, new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.TRACKS.ordinal()));
        } else if (!enabled && current != PlayerSettings.Shuffle.OFF) {
            executePlugin(playerId, new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.OFF.ordinal()));
        }
    }

    private void applySpotifyRepeatInMailbox(PlayerId playerId, SoloistEvent.RepeatMode mode) {
        PlayerSettings.Repeat target = fromSoloistRepeat(mode);
        if (playerSettings.get(PlayerSettings.AREA, playerId).playback().repeat() != target) {
            executePlugin(playerId, new PlayerCommand.SetRepeat(target.ordinal()));
        }
    }

    static SoloistEvent.RepeatMode toSoloistRepeat(PlayerSettings.Repeat repeat) {
        return switch (repeat) {
            case OFF -> SoloistEvent.RepeatMode.OFF;
            case SONG -> SoloistEvent.RepeatMode.TRACK;
            case PLAYLIST -> SoloistEvent.RepeatMode.CONTEXT;
        };
    }

    static PlayerSettings.Repeat fromSoloistRepeat(SoloistEvent.RepeatMode mode) {
        return switch (mode) {
            case OFF -> PlayerSettings.Repeat.OFF;
            case TRACK -> PlayerSettings.Repeat.SONG;
            case CONTEXT -> PlayerSettings.Repeat.PLAYLIST;
        };
    }

    /** The player's volume 0–100 (also while muted, where it is stored negative) */
    private int playerVolume(PlayerId playerId) {
        return Math.abs(playerSettings.get(PlayerSettings.AREA, playerId).audio().volume());
    }

    private void executePlugin(PlayerId playerId, PlayerCommand command) {
        control.execute(playerId, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN, command));
    }

    private void notifyTitle(PlayerId playerId, String url, ConnectTrackState state) {
        if (state.track() != null && state.track().title() != null) {
            control.notifyStreamTitle(playerId, url, state.track().title());
        }
    }

    /**
     * The playback itself, not the status for the clients: that reports STOP for a player that is off, although
     * power off with "pause" only pauses the playback and keeps ffmpeg and pw-record open
     */
    private boolean playbackStopped(PlayerId playerId) {
        return players.of(playerId).flatMap(Player::playback).map(Playback::isStopped).orElse(true);
    }

    private Optional<PlayerStatus> spotifyStatus(PlayerId playerId, String expectedUrl) {
        PlayerStatus status = queries.status(playerId);
        if (status == null || status.playlistTracks() <= 0) return Optional.empty();
        boolean onSpotify = queries.queued(playerId, status.currentIndex())
                .map(QueueItem::url)
                .map(expectedUrl::equals)
                .orElse(false);
        return onSpotify ? Optional.of(status) : Optional.empty();
    }
}
