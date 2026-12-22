package net.haraldkreuzer.jslimserver.core.util;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Replacing a file as a whole: a reader sees the old or the new content, never a half written one. The new content
 * goes to a temporary file of its own next to the file, which is then moved over it.
 * <p>
 * Who writes the same file from several threads still has to serialise the writers (read, change, replace is not
 * atomic); this only makes the single replacement safe.
 */
public final class AtomicFiles {

    /** How often the move is tried while the file is held open (starts fast at 1 ms, backs off to 10 ms) */
    private static final int MOVE_ATTEMPTS = 80;

    private AtomicFiles() {
    }

    /** Writes the content to the file, replacing it in one step; the directory must exist */
    public static void replace(Path file, byte[] content) throws IOException {
        // not Files.createTempFile: that creates the file with rw------- on POSIX, the moved file would keep it; a
        // file created here gets the default permissions like one written directly
        Path temporary = file.resolveSibling(file.getFileName() + "."
                + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong()) + ".tmp");
        try {
            Files.write(temporary, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            for (int attempt = 1; ; attempt++) {
                try {
                    move(temporary, file);
                    return;
                } catch (AccessDeniedException e) {
                    // Windows: a file another process has open (even only to read it, e.g. an indexer or virus
                    // scanner) cannot be replaced; such a reader holds it only for a moment
                    if (attempt == MOVE_ATTEMPTS) throw e;
                    pause(attempt);
                }
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void move(Path temporary, Path file) throws IOException {
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void pause(int attempt) throws InterruptedIOException {
        Duration delay = attempt <= 20 ? Duration.ofMillis(1)
                : attempt <= 40 ? Duration.ofMillis(5)
                : Duration.ofMillis(10);
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while replacing a file");
        }
    }
}
