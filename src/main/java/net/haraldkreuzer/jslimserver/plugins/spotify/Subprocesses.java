package net.haraldkreuzer.jslimserver.plugins.spotify;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Shared subprocess helpers for the Spotify Connect plugin ({@code soloist}, {@code pactl}, {@code pw-record}).
 */
final class Subprocesses {

    record CommandResult(int exitCode, String stdout, String stderr) {
    }

    private Subprocesses() {
    }

    static Process start(List<String> command, Map<String, String> extraEnv) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (!extraEnv.isEmpty()) {
            pb.environment().putAll(extraEnv);
        }
        return pb.start();
    }

    /**
     * Runs a short-lived process to completion with a hard timeout, optionally writing UTF-8 stdin and draining
     * stdout/stderr concurrently on virtual threads so a hanging child can never stall the timeout.
     */
    static CommandResult run(Process proc, String label, String stdinUtf8, Duration timeout) throws IOException {
        if (stdinUtf8 != null) {
            try (OutputStream stdin = proc.getOutputStream()) {
                stdin.write(stdinUtf8.getBytes(StandardCharsets.UTF_8));
                stdin.flush();
            }
        }
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();
        Thread outReader = Thread.ofVirtual().name(label + "-out").start(() -> readAll(proc.getInputStream(), stdout));
        Thread errReader = Thread.ofVirtual().name(label + "-err").start(() -> readAll(proc.getErrorStream(), stderr));
        try {
            if (!proc.waitFor(Math.max(1L, timeout.toMillis()), TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                outReader.join(200);
                errReader.join(200);
                throw new IOException(label + " timed out after " + timeout.toMillis() + " ms");
            }
            outReader.join(500);
            errReader.join(500);
            return new CommandResult(proc.exitValue(), stdout.toString().trim(), stderr.toString().trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
            throw new IOException("Interrupted while running " + label, e);
        }
    }

    static void terminate(Process process, Duration gracefulTimeout) {
        if (process == null || !process.isAlive()) return;
        long waitMs = Math.max(100L, gracefulTimeout.toMillis());
        // Signal via ProcessHandle first so JDK's Process.destroy() cannot block in synchronized pipe close()
        // while another thread is still reading/writing the child's stdout/stdin.
        if (signalHandle(process, false)) {
            try {
                if (!process.waitFor(waitMs, TimeUnit.MILLISECONDS)) {
                    signalHandle(process, true);
                    process.waitFor(waitMs, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                signalHandle(process, true);
            }
            process.destroyForcibly();
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(waitMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                process.waitFor(waitMs, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static boolean signalHandle(Process process, boolean forcibly) {
        try {
            ProcessHandle handle = process.toHandle();
            if (forcibly) {
                handle.destroyForcibly();
            } else {
                handle.destroy();
            }
            return true;
        } catch (UnsupportedOperationException ignored) {
            return false;
        }
    }

    private static void readAll(InputStream in, StringBuilder target) {
        try {
            target.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // stream closed on process exit/termination
        }
    }
}
