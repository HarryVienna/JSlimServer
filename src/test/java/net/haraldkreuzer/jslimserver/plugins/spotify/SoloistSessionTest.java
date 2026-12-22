package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tests {@link SoloistSession} CLI assembly, expiry detection and event transition dispatching. */
class SoloistSessionTest {

    private static final PlayerId PLAYER = PlayerId.of("00:04:20:aa:bb:cc");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(1_797_286_020_000L), ZoneOffset.UTC);

    @Test
    void buildsSoloistCommandWithAudioDeviceAndCacheLimits(@TempDir Path dir) {
        AudioCapture capture = mock(AudioCapture.class);
        when(capture.sinkName()).thenReturn("jslim_000420aabbcc");

        SoloistSession.Config cfg = new SoloistSession.Config(
                "Wohnzimmer", "/usr/local/bin/soloist", "secret-key",
                dir.resolve("data"), dir.resolve("cache"), 256,
                SpotifySettings.AudioFormat.S24_44100, "pw-record", "pactl");

        try (SoloistSession session = new SoloistSession(
                PLAYER, cfg, capture, mock(SoloistSession.Callbacks.class),
                (cmd, env) -> { throw new AssertionError("not started"); }, Map.of(), FIXED_CLOCK,
                Duration.ofMillis(10), Duration.ofMillis(50), mock(SoloistWebSocketClient.class))) {

            List<String> cmd = session.buildSoloistCommand();
            assertThat(cmd).containsSubsequence("-n", "Wohnzimmer", "-d", "jslim_000420aabbcc", "-w", "127.0.0.1:0");
            assertThat(cmd).containsSubsequence("-z", "256", "-i", "100");
            // API key must never appear on the command line (ps/pgrep) — written via setup-api-key stdin instead
            assertThat(cmd).doesNotContain("-k", "--api-key", "secret-key", "--pipewire-device");
            // Soloist's PipeWire stream stays at 100 %: the volume is applied by the player
            assertThat(session.soloistEnvironment())
                    .containsEntry("PIPEWIRE_PROPS", "{ channelmix.lock-volumes = true }");
            assertThat(session.buildSetupApiKeyCommand())
                    .containsExactly("/usr/local/bin/soloist", "setup-api-key", "--data-dir", dir.resolve("data").toString());
        }
    }

    @Test
    void parsesExpiryDaysAndStopsRestartingOnExitCode10(@TempDir Path dir) throws Exception {
        AudioCapture capture = mock(AudioCapture.class);
        when(capture.sinkName()).thenReturn("jslim_test");
        AtomicInteger launches = new AtomicInteger();
        CountDownLatch exited = new CountDownLatch(1);

        SoloistSession.Config cfg = new SoloistSession.Config(
                "Test", "soloist", "key", dir.resolve("data"), dir.resolve("cache"),
                100, SpotifySettings.AudioFormat.S16_44100, "pw-record", "pactl");

        ByteArrayOutputStream setupKeyStdin = new ByteArrayOutputStream();
        SoloistSession.ProcessLauncher launcher = (cmd, env) -> {
            if (cmd.contains("setup-api-key")) {
                return new Process() {
                    @Override public OutputStream getOutputStream() { return setupKeyStdin; }
                    @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
                    @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
                    @Override public int waitFor() { return 0; }
                    @Override public boolean waitFor(long timeout, TimeUnit unit) { return true; }
                    @Override public int exitValue() { return 0; }
                    @Override public void destroy() { }
                };
            }
            launches.incrementAndGet();
            return new Process() {
                private final InputStream out = new ByteArrayInputStream(
                        "2026-12-14 23:05:52.187: client expires in 89 days\n".getBytes(StandardCharsets.UTF_8));
                @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
                @Override public InputStream getInputStream() { return out; }
                @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
                @Override public int waitFor() { exited.countDown(); return SoloistSession.EXIT_CODE_EXPIRED; }
                @Override public int exitValue() { return SoloistSession.EXIT_CODE_EXPIRED; }
                @Override public void destroy() { }
            };
        };

        try (SoloistSession session = new SoloistSession(
                PLAYER, cfg, capture, mock(SoloistSession.Callbacks.class),
                launcher, Map.of(), FIXED_CLOCK, Duration.ofMillis(10), Duration.ofMillis(20),
                mock(SoloistWebSocketClient.class))) {

            session.start();
            assertThat(exited.await(5, TimeUnit.SECONDS)).isTrue();
            // Give supervisor loop a moment to process exit code 10 and finish
            long deadline = System.currentTimeMillis() + 2000;
            while (!session.isExpired() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertThat(setupKeyStdin.toString(StandardCharsets.UTF_8)).isEqualTo("key\n");
            assertThat(session.isExpired()).isTrue();
            assertThat(session.expiresInDays()).contains(89);
            assertThat(launches.get()).isEqualTo(1);
        }
    }

    @Test
    void dispatchesPlaybackTrackVolumeAndDeactivationCallbacks(@TempDir Path dir) {
        AudioCapture capture = mock(AudioCapture.class);
        when(capture.sinkName()).thenReturn("jslim_test");
        SoloistSession.Callbacks callbacks = mock(SoloistSession.Callbacks.class);
        SoloistWebSocketClient ws = mock(SoloistWebSocketClient.class);
        when(ws.send(any())).thenReturn(true);

        SoloistSession.Config cfg = new SoloistSession.Config(
                "Test", "soloist", "key", dir.resolve("data"), dir.resolve("cache"),
                100, SpotifySettings.AudioFormat.S16_44100, "pw-record", "pactl");

        SoloistEvent.TrackInfo trackA = new SoloistEvent.TrackInfo(
                "spotify:track:aaa", "Track A", "Artist A", "Album A", "https://cover/a", 200_000L);
        SoloistEvent.TrackInfo trackB = new SoloistEvent.TrackInfo(
                "spotify:track:bbb", "Track B", "Artist B", "Album B", "https://cover/b", 210_000L);

        try (SoloistSession session = new SoloistSession(
                PLAYER, cfg, capture, callbacks, (cmd, env) -> { throw new AssertionError(); },
                Map.of(), FIXED_CLOCK, Duration.ofMillis(10), Duration.ofMillis(50), ws)) {

            // Initial paused connect should NOT trigger pause callback (was STOPPED, not PLAYING)
            session.handleEvent(new SoloistEvent.DeviceChanged(true, "Test"));
            session.handleEvent(new SoloistEvent.TrackChanged(trackA));
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
            verify(callbacks, never()).onPlaybackPaused(PLAYER);
            verify(callbacks).onTrackChanged(eq(PLAYER), any());

            // Starting playback triggers takeover
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
            verify(callbacks).onPlaybackStartedOrResumed(eq(PLAYER), any());

            // A volume change in the Spotify app is passed on; the echo of our own set_volume is not
            session.handleEvent(new SoloistEvent.VolumeChanged(72));
            verify(callbacks).onVolumeChanged(PLAYER, 72);
            session.setVolume(40);
            verify(ws).send(SoloistCommand.setVolume(40));
            session.handleEvent(new SoloistEvent.VolumeChanged(40));
            verify(callbacks, never()).onVolumeChanged(PLAYER, 40);
            // Soloist's volume already is 40: not sent again
            session.setVolume(40);
            verify(ws, org.mockito.Mockito.times(1)).send(SoloistCommand.setVolume(40));
            // Quick clicks in the app all arrive, however fast
            session.handleEvent(new SoloistEvent.VolumeChanged(46));
            session.handleEvent(new SoloistEvent.VolumeChanged(52));
            verify(callbacks).onVolumeChanged(PLAYER, 46);
            verify(callbacks).onVolumeChanged(PLAYER, 52);

            // A set_volume that could not be sent is tried again with the same value
            when(ws.send(SoloistCommand.setVolume(33))).thenReturn(false, true);
            session.setVolume(33);
            session.setVolume(33);
            verify(ws, org.mockito.Mockito.times(2)).send(SoloistCommand.setVolume(33));
            verify(callbacks, never()).onVolumeChanged(PLAYER, 33);
            verify(callbacks, never()).onPlaybackPaused(PLAYER);

            // Manual skip/seek enters buffering from playing, then resumes on playing
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.BUFFERING));
            verify(callbacks).onPlaybackBuffering(PLAYER);
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
            verify(callbacks, org.mockito.Mockito.times(2)).onPlaybackStartedOrResumed(eq(PLAYER), any());

            // Pause from playing triggers pause callback
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
            verify(callbacks).onPlaybackPaused(PLAYER);

            // Track switch while active triggers onTrackChanged again
            session.handleEvent(new SoloistEvent.TrackChanged(trackB));
            assertThat(session.state().track()).isEqualTo(trackB);

            // Device deactivation notifies manager
            session.handleEvent(new SoloistEvent.DeviceChanged(false, "Test"));
            verify(callbacks).onDeviceDeactivated(PLAYER);

            // While inactive, volumes reported are not Soloist's own: neither passed on nor remembered, and the
            // known 33 is gone, so 33 is sent again after reactivation
            session.handleEvent(new SoloistEvent.VolumeChanged(70));
            verify(callbacks, never()).onVolumeChanged(PLAYER, 70);
            session.handleEvent(new SoloistEvent.DeviceChanged(true, "Test"));
            session.setVolume(33);
            verify(ws, org.mockito.Mockito.times(3)).send(SoloistCommand.setVolume(33));

            // WebSocket disconnect resets cached state and notifies manager so reconnect takeover always works
            session.handleEvent(new SoloistEvent.DeviceChanged(true, "Test"));
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
            session.handleWebSocketDisconnected();
            assertThat(session.state().active()).isFalse();
            assertThat(session.state().status()).isEqualTo(SoloistEvent.Status.STOPPED);
            verify(callbacks, org.mockito.Mockito.times(2)).onDeviceDeactivated(PLAYER);
        }
    }

    @Test
    void ignoresForeignEventsWhileInactiveAndResumesTakeoverWhenSwitchedBack(@TempDir Path dir) {
        AudioCapture capture = mock(AudioCapture.class);
        when(capture.sinkName()).thenReturn("jslim_test");
        SoloistSession.Callbacks callbacks = mock(SoloistSession.Callbacks.class);
        SoloistWebSocketClient ws = mock(SoloistWebSocketClient.class);

        SoloistSession.Config cfg = new SoloistSession.Config(
                "Test", "soloist", "key", dir.resolve("data"), dir.resolve("cache"),
                100, SpotifySettings.AudioFormat.S16_44100, "pw-record", "pactl");

        SoloistEvent.TrackInfo trackA = new SoloistEvent.TrackInfo(
                "spotify:track:aaa", "Track A", "Artist A", "Album A", "https://cover/a", 200_000L);
        SoloistEvent.TrackInfo trackB = new SoloistEvent.TrackInfo(
                "spotify:track:bbb", "Track B", "Artist B", "Album B", "https://cover/b", 210_000L);

        try (SoloistSession session = new SoloistSession(
                PLAYER, cfg, capture, callbacks, (cmd, env) -> { throw new AssertionError(); },
                Map.of(), FIXED_CLOCK, Duration.ofMillis(10), Duration.ofMillis(50), ws)) {

            // 1. Active playback of Track A
            session.handleEvent(new SoloistEvent.PlaybackState(
                    SoloistEvent.Status.PLAYING, trackA,
                    new SoloistEvent.Position(5_000L, FIXED_CLOCK.millis(), 1.0), 100, true, true));
            verify(callbacks, org.mockito.Mockito.times(1)).onPlaybackStartedOrResumed(eq(PLAYER), any());

            // 2. Switched to another player on the same account -> inactive + foreign broadcasts for Track B
            session.handleEvent(new SoloistEvent.DeviceChanged(false, "Test"));
            session.handleEvent(new SoloistEvent.TrackChanged(trackB));
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
            session.handleEvent(new SoloistEvent.PlaybackState(
                    SoloistEvent.Status.PLAYING, trackB,
                    new SoloistEvent.Position(1_000L, FIXED_CLOCK.millis(), 1.0), 100, false, true));

            verify(callbacks, org.mockito.Mockito.times(1)).onDeviceDeactivated(PLAYER);
            verify(callbacks, org.mockito.Mockito.times(1)).onPlaybackStartedOrResumed(eq(PLAYER), any());
            assertThat(session.state().track()).isEqualTo(trackA);
            assertThat(session.state().status()).isEqualTo(SoloistEvent.Status.STOPPED);

            // 3. Switched back to this player while Track B is playing -> must trigger takeover again
            session.handleEvent(new SoloistEvent.DeviceChanged(true, "Test"));
            session.handleEvent(new SoloistEvent.TrackChanged(trackB));
            session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
            session.handleEvent(new SoloistEvent.PlaybackState(
                    SoloistEvent.Status.PLAYING, trackB,
                    new SoloistEvent.Position(4_000L, FIXED_CLOCK.millis(), 1.0), 100, true, true));

            verify(callbacks, org.mockito.Mockito.times(2)).onPlaybackStartedOrResumed(eq(PLAYER), any());
            assertThat(session.state().track()).isEqualTo(trackB);

            // 4. Deactivation delivered directly via PlaybackState(is_active=false) also fires onDeviceDeactivated
            session.handleEvent(new SoloistEvent.PlaybackState(
                    SoloistEvent.Status.PLAYING, trackA,
                    new SoloistEvent.Position(9_000L, FIXED_CLOCK.millis(), 1.0), 100, false, true));
            verify(callbacks, org.mockito.Mockito.times(2)).onDeviceDeactivated(PLAYER);
            assertThat(session.state().track()).isEqualTo(trackB);
        }
    }
}
