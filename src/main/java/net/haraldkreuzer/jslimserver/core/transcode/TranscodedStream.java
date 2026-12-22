package net.haraldkreuzer.jslimserver.core.transcode;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/** A running conversion: the converted audio on stdout of ffmpeg; closing ends the process and its input. */
public final class TranscodedStream implements Closeable {

    private final Process process;
    private final Closeable input;
    private final AtomicBoolean closed = new AtomicBoolean();

    TranscodedStream(Process process, Closeable input) {
        this.process = process;
        this.input = input;
    }

    /** The converted audio */
    public InputStream audio() {
        return process.getInputStream();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        // Kill ffmpeg via its OS handle (SIGKILL) without touching ProcessImpl's synchronized pipe streams:
        // when a player is unplugged mid-stream, ffmpeg blocks in write(1) on a full stdout pipe and ignores SIGTERM,
        // while Ffmpeg.feed holds BufferedOutputStream's monitor blocked on a full stdin pipe. Calling Process.destroy()
        // synchronously from a PlayerMailbox would deadlock in stdin.close() until the kernel TCP timeout (~15 min).
        boolean handleKilled = killHandle(process);
        if (!handleKilled) {
            process.destroyForcibly();
        }
        Thread.ofVirtual().name("ffmpeg-close").start(() -> {
            if (handleKilled) {
                process.destroyForcibly();
            }
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // the input ends with the process
                }
            }
        });
    }

    private static boolean killHandle(Process process) {
        try {
            process.toHandle().destroyForcibly();
            return true;
        } catch (UnsupportedOperationException ignored) {
            return false;
        }
    }
}
