package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Platform-independent unit tests for {@link PipeWireAudioCapture}. */
class PipeWireAudioCaptureTest {

    @Test
    void sanitizesPlayerIdIntoSafePipeWireSinkName() {
        assertThat(PipeWireAudioCapture.sinkNameFor(PlayerId.of("00:04:20:AA:bb:12")))
                .isEqualTo("jslim_000420aabb12");
    }

    @Test
    void createsNullSinkIgnoringCookieStderrStreamsRawPcmAndCleansUp() throws Exception {
        List<List<String>> commands = new ArrayList<>();
        FakeProcess pwRecordProc = new FakeProcess(new byte[]{1, 2, 3, 4}, new byte[0], 0, true);

        PipeWireAudioCapture.ProcessStarter starter = (cmd, env) -> {
            commands.add(cmd);
            if (cmd.getFirst().equals("pactl") && cmd.contains("list")) {
                return new FakeProcess(
                        "536870900\tmodule-null-sink\tsink_name=jslim_test media.class=Audio/Sink\n".getBytes(StandardCharsets.UTF_8),
                        new byte[0], 0, false);
            }
            if (cmd.getFirst().equals("pactl") && cmd.contains("load-module")) {
                return new FakeProcess(
                        "536870916\n".getBytes(StandardCharsets.UTF_8),
                        "Failed to load cookie file from cookie: No such file or directory\n".getBytes(StandardCharsets.UTF_8),
                        0, false);
            }
            if (cmd.getFirst().equals("pactl") && cmd.contains("unload-module")) {
                return new FakeProcess(new byte[0], new byte[0], 0, false);
            }
            if (cmd.getFirst().equals("pw-record")) {
                return pwRecordProc;
            }
            throw new AssertionError("Unexpected command: " + cmd);
        };

        try (PipeWireAudioCapture capture = new PipeWireAudioCapture(
                "jslim_test", "pactl", "pw-record", SpotifySettings.AudioFormat.S24_44100,
                Map.of("XDG_RUNTIME_DIR", "/run/user/995"), starter)) {

            capture.prepareSink();
            capture.prepareSink(); // idempotent

            try (RemoteStream stream = capture.openPcmStream("spotifyconnect://p1", "Wohnzimmer")) {
                assertThat(stream.format()).isEqualTo("s24le");
                assertThat(stream.inputSampleRate()).isEqualTo(44_100);
                assertThat(stream.inputChannels()).isEqualTo(2);
                assertThat(stream.audio().readNBytes(4)).containsExactly(1, 2, 3, 4);
                assertThat(pwRecordProc.destroyed.get()).isFalse();
            }
            assertThat(pwRecordProc.destroyed.get()).isTrue();
        }

        assertThat(commands).hasSize(5);
        assertThat(commands.get(0)).containsExactly("pactl", "list", "short", "modules");
        assertThat(commands.get(1)).containsExactly("pactl", "unload-module", "536870900");
        assertThat(commands.get(2)).containsExactly(
                "pactl", "load-module", "module-null-sink",
                "sink_name=jslim_test", "media.class=Audio/Sink");
        assertThat(commands.get(3)).containsExactly(
                "pw-record", "--target", "jslim_test", "-P", "stream.capture.sink=true",
                "--raw", "--format", "s24", "--rate", "44100", "--channels", "2", "-");
        assertThat(commands.get(4)).containsExactly("pactl", "unload-module", "536870916");
    }

    @Test
    void subprocessRunTimesOutAndKillsChildEvenWhenStdoutBlocks() {
        CountDownLatch killed = new CountDownLatch(1);
        Process hanging = new Process() {
            private final InputStream blockingOut = new InputStream() {
                @Override
                public int read() throws IOException {
                    try {
                        killed.await();
                        return -1;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted", e);
                    }
                }
            };

            @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
            @Override public InputStream getInputStream() { return blockingOut; }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() throws InterruptedException { killed.await(); return 137; }
            @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
                return killed.await(timeout, unit);
            }
            @Override public int exitValue() { return 137; }
            @Override public void destroy() { killed.countDown(); }
            @Override public Process destroyForcibly() { killed.countDown(); return this; }
        };

        assertThatThrownBy(() -> Subprocesses.run(hanging, "hanging-test", "payload\n", Duration.ofMillis(80)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("timed out");
        assertThat(killed.getCount()).isZero();
    }

    /** Minimal in-memory fake {@link Process} for testing subprocess command wiring without spawning OS processes. */
    private static final class FakeProcess extends Process {
        private final InputStream stdout;
        private final InputStream stderr;
        private final int exitCode;
        private final AtomicBoolean alive;
        final AtomicBoolean destroyed = new AtomicBoolean();

        FakeProcess(byte[] out, byte[] err, int exitCode, boolean stayAliveUntilDestroyed) {
            this.stdout = new ByteArrayInputStream(out);
            this.stderr = new ByteArrayInputStream(err);
            this.exitCode = exitCode;
            this.alive = new AtomicBoolean(stayAliveUntilDestroyed);
        }

        @Override
        public OutputStream getOutputStream() {
            return new ByteArrayOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return stdout;
        }

        @Override
        public InputStream getErrorStream() {
            return stderr;
        }

        @Override
        public int waitFor() {
            alive.set(false);
            return exitCode;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) {
            alive.set(false);
            return true;
        }

        @Override
        public int exitValue() {
            return exitCode;
        }

        @Override
        public void destroy() {
            destroyed.set(true);
            alive.set(false);
        }

        @Override
        public Process destroyForcibly() {
            destroy();
            return this;
        }

        @Override
        public boolean isAlive() {
            return alive.get();
        }
    }
}
