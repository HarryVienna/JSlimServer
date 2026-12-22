package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies manual and automatic Spotify Soloist updates via the companion {@code update-soloist.sh} script:
 * session stop/restart lifecycle, failure recovery, idle-deferral and retry cooldown.
 */
class SoloistUpdateTest {

    private static final PlayerId PLAYER_ID = PlayerId.of("00:04:20:12:34:56");

    @TempDir
    Path tempDir;

    private final Players players = mock(Players.class);
    private final PlayerQueries queries = mock(PlayerQueries.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    private final PlayerSettingsService playerSettingsService = mock(PlayerSettingsService.class);
    private final SettingsStore settingsStore = mock(SettingsStore.class);
    private final Player player = mock(Player.class);

    private Path soloistDir;
    private Path soloistBinary;
    private Path updateScript;
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.ofEpochSecond(1_800_000_000L));
    private final Clock mutableClock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };

    private final AtomicInteger scriptCalls = new AtomicInteger();
    private final AtomicReference<Subprocesses.CommandResult> nextScriptResult = new AtomicReference<>(
            new Subprocesses.CommandResult(0, "soloist 2.0.0.29 build 1799000000\n", ""));
    private final AtomicBoolean sessionsStoppedDuringScript = new AtomicBoolean();
    private final AtomicReference<String> nextLogLine = new AtomicReference<>("client expires in 89 days\n");
    private final AtomicReference<Integer> nextExitCode = new AtomicReference<>(null);

    private SoloistManager manager;

    @BeforeEach
    void setUp() throws Exception {
        soloistDir = tempDir.resolve("soloist");
        Files.createDirectories(soloistDir);
        soloistBinary = soloistDir.resolve("soloist");
        Files.writeString(soloistBinary, "binary");
        updateScript = soloistDir.resolve(SoloistManager.UPDATE_SCRIPT_NAME);
        Files.writeString(updateScript, "#!/usr/bin/env bash\necho ok\n");
        updateScript.toFile().setExecutable(true);

        when(player.id()).thenReturn(PLAYER_ID);
        when(player.connected()).thenReturn(true);
        when(players.of(PLAYER_ID)).thenReturn(Optional.of(player));
        when(players.all()).thenReturn(List.of(player));

        when(mailboxes.of(PLAYER_ID)).thenReturn(mailbox);
        doAnswer(inv -> {
            inv.<Runnable>getArgument(0).run();
            return null;
        }).when(mailbox).post(any());

        when(settingsStore.directory()).thenReturn(tempDir.resolve("prefs"));
        when(settingsStore.get(SpotifySettings.AREA))
                .thenReturn(SpotifySettings.DEFAULTS
                        .withApiKey("test-api-key")
                        .withSoloistBinary(soloistBinary.toString()));
        when(playerSettingsService.get(PlayerSettings.AREA, PLAYER_ID))
                .thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT).withName("Wohnzimmer"));
        when(playerSettingsService.get(PlayerSpotifySettings.AREA, PLAYER_ID))
                .thenReturn(PlayerSpotifySettings.DEFAULTS);

        SoloistManager.SessionFactory factory = (id, config, settings, callbacks) -> {
            AudioCapture capture = mock(AudioCapture.class);
            when(capture.sinkName()).thenReturn("jslim_test");
            SoloistWebSocketClient ws = mock(SoloistWebSocketClient.class);
            return new SoloistSession(id, config, capture, callbacks,
                    (cmd, env) -> cmd.contains("setup-api-key")
                            ? immediateProcess(0, "")
                            : simulatedSoloistProcess(nextLogLine.get(), nextExitCode.get()),
                    Map.of(), mutableClock, Duration.ofMillis(10), Duration.ofMillis(20), ws);
        };

        SoloistManager.ScriptRunner runner = (script, targetDir, timeout) -> {
            assertThat(script).isEqualTo(updateScript);
            assertThat(targetDir).isEqualTo(soloistDir);
            sessionsStoppedDuringScript.set(manager.session(PLAYER_ID).isEmpty());
            scriptCalls.incrementAndGet();
            return nextScriptResult.get();
        };

        manager = new SoloistManager(players, queries, control, mailboxes, playerSettingsService, settingsStore,
                TestTexts.TRANSLATIONS, true, Duration.ofMillis(60), factory, runner, mutableClock,
                Duration.ZERO, Duration.ofHours(12));
    }

    @Test
    void manualUpdateStopsSessionsRunsScriptAndRestartsSessions() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession before = manager.session(PLAYER_ID).orElseThrow();

        ActionResult result = manager.updateSoloist();

        assertThat(result).isEqualTo(new ActionResult.Done(
                "PLUGIN_SPOTIFY_UPDATE_OK", List.of("soloist 2.0.0.29 build 1799000000")));
        assertThat(scriptCalls.get()).isEqualTo(1);
        assertThat(sessionsStoppedDuringScript.get()).isTrue();
        SoloistSession after = manager.session(PLAYER_ID).orElseThrow();
        assertThat(after).isNotSameAs(before);
        manager.shutdown();
    }

    @Test
    void failedUpdateStillRestartsSessionsAndReportsError() {
        manager.reconcilePlayer(PLAYER_ID);
        nextScriptResult.set(new Subprocesses.CommandResult(22, "", "curl: (22) 503 Service Unavailable"));

        ActionResult result = manager.updateSoloist();

        assertThat(result).isInstanceOf(ActionResult.Failed.class);
        ActionResult.Failed failed = (ActionResult.Failed) result;
        assertThat(failed.messageToken()).isEqualTo("PLUGIN_SPOTIFY_UPDATE_FAILED");
        assertThat(failed.args()).containsExactly("curl: (22) 503 Service Unavailable");
        assertThat(manager.session(PLAYER_ID)).isPresent();
        manager.shutdown();
    }

    @Test
    void missingUpdateScriptFailsWithoutStoppingRunningSessions() throws Exception {
        Files.delete(updateScript);
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession running = manager.session(PLAYER_ID).orElseThrow();

        ActionResult result = manager.updateSoloist();

        assertThat(result).isInstanceOf(ActionResult.Failed.class);
        assertThat(((ActionResult.Failed) result).messageToken()).isEqualTo("PLUGIN_SPOTIFY_UPDATE_NO_SCRIPT");
        assertThat(scriptCalls.get()).isZero();
        assertThat(manager.session(PLAYER_ID)).containsSame(running);
        manager.shutdown();
    }

    @Test
    void autoUpdateSkipsHealthyDefersWhilePlayingRunsWhenIdleAndRespectsCooldown() throws Exception {
        // 1. Healthy (89 days left) -> no update
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession healthy = manager.session(PLAYER_ID).orElseThrow();
        awaitUntil(() -> healthy.expiresInDays().isPresent());
        manager.maybeAutoUpdate();
        assertThat(scriptCalls.get()).isZero();

        // 2. Expiring soon (10 days left) but actively PLAYING -> deferred
        nextLogLine.set("client expires in 10 days\n");
        manager.stopPlayer(PLAYER_ID);
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession expiring = manager.session(PLAYER_ID).orElseThrow();
        awaitUntil(() -> expiring.expiresInDays().equals(Optional.of(10)));

        SoloistEvent.TrackInfo track = new SoloistEvent.TrackInfo(
                "spotify:track:1", "Song", "Artist", "Album", "https://cover/1", 200_000L);
        expiring.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, track,
                new SoloistEvent.Position(1_000L, mutableClock.millis(), 1.0), 100, true, true));

        manager.maybeAutoUpdate();
        assertThat(scriptCalls.get()).isZero();

        // 3. Player pauses (idle) -> auto-update triggers immediately
        expiring.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
        nextLogLine.set("client expires in 10 days\n");
        manager.maybeAutoUpdate();
        assertThat(scriptCalls.get()).isEqualTo(1);

        // 4. Within 12h cooldown -> does NOT run again immediately
        SoloistSession renewed = manager.session(PLAYER_ID).orElseThrow();
        awaitUntil(() -> renewed.expiresInDays().equals(Optional.of(10)));
        now.set(now.get().plus(Duration.ofHours(2)));
        manager.maybeAutoUpdate();
        assertThat(scriptCalls.get()).isEqualTo(1);

        // 5. After cooldown passes -> eligible again
        now.set(now.get().plus(Duration.ofHours(11)));
        manager.maybeAutoUpdate();
        assertThat(scriptCalls.get()).isEqualTo(2);

        manager.shutdown();
    }

    @Test
    void autoUpdateRunsImmediatelyWhenBinaryAlreadyExpired() throws Exception {
        nextLogLine.set("client expires in 0 days\n");
        nextExitCode.set(SoloistSession.EXIT_CODE_EXPIRED);

        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession expiredSession = manager.session(PLAYER_ID).orElseThrow();
        awaitUntil(expiredSession::isExpired);

        nextLogLine.set("client expires in 90 days\n");
        nextExitCode.set(null);
        manager.maybeAutoUpdate();

        assertThat(scriptCalls.get()).isEqualTo(1);
        SoloistSession fresh = manager.session(PLAYER_ID).orElseThrow();
        assertThat(fresh).isNotSameAs(expiredSession);
        awaitUntil(() -> fresh.expiresInDays().equals(Optional.of(90)));
        manager.shutdown();
    }

    private static void awaitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private static Process immediateProcess(int exitCode, String stdout) {
        return new Process() {
            private final InputStream in = new ByteArrayInputStream(stdout.getBytes(StandardCharsets.UTF_8));
            @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
            @Override public InputStream getInputStream() { return in; }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() { return exitCode; }
            @Override public boolean waitFor(long timeout, TimeUnit unit) { return true; }
            @Override public int exitValue() { return exitCode; }
            @Override public void destroy() { }
        };
    }

    private static Process simulatedSoloistProcess(String stdout, Integer immediateExitCode) {
        if (immediateExitCode != null) {
            return immediateProcess(immediateExitCode, stdout);
        }
        return new Process() {
            private final InputStream in = new ByteArrayInputStream(stdout.getBytes(StandardCharsets.UTF_8));
            private volatile boolean alive = true;
            @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
            @Override public InputStream getInputStream() { return in; }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() throws InterruptedException {
                synchronized (this) {
                    while (alive) wait();
                }
                return 0;
            }
            @Override public int exitValue() { return 0; }
            @Override public boolean isAlive() { return alive; }
            @Override public void destroy() {
                synchronized (this) {
                    alive = false;
                    notifyAll();
                }
            }
        };
    }
}
