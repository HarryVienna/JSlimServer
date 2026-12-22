package net.haraldkreuzer.jslimserver.core.transcode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The ffmpeg program, which does every conversion. Found in this order: the property {@code jslimserver.ffmpeg-path}, the folder
 * {@code bin/<OS>_<arch>/} of the project or installation (bin/README.md), the PATH.
 */
@Component
public class Ffmpeg {

    private static final Logger LOGGER = LoggerFactory.getLogger(Ffmpeg.class);

    private final String executable;
    private Boolean available;

    public Ffmpeg(@Value("${jslimserver.ffmpeg-path:}") String configuredPath) {
        this.executable = locate(configuredPath);
        LOGGER.info("ffmpeg: {}", executable);
    }

    /** The program to run */
    public String executable() {
        return executable;
    }

    /** Can ffmpeg be started (checked once with -version) */
    public synchronized boolean isAvailable() {
        if (available == null) {
            try {
                Process p = new ProcessBuilder(executable, "-hide_banner", "-version").redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                available = p.waitFor() == 0;
            } catch (IOException e) {
                available = false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                available = false;
            }
            if (!available) LOGGER.warn("ffmpeg is not available ({}) — no conversions", executable);
        }
        return available;
    }

    /**
     * Starts a conversion. With an input stream (the audio on stdin) a virtual thread feeds it to ffmpeg; the error
     * output of ffmpeg goes to the log.
     */
    public TranscodedStream start(List<String> arguments, InputStream stdin) throws IOException {
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.addAll(arguments);
        LOGGER.info("Starting {}", String.join(" ", command));

        ProcessBuilder builder = new ProcessBuilder(command);
        if (stdin == null) builder.redirectInput(ProcessBuilder.Redirect.from(nullFile()));
        Process process = builder.start();

        Thread.ofVirtual().name("ffmpeg-stderr").start(() -> logErrors(process));
        if (stdin != null) {
            Thread.ofVirtual().name("ffmpeg-stdin").start(() -> feed(stdin, process));
        }
        return new TranscodedStream(process, stdin);
    }

    private static void feed(InputStream stdin, Process process) {
        try (OutputStream out = process.getOutputStream()) {
            stdin.transferTo(out);
        } catch (IOException e) {
            // the player or the server stopped the stream: ffmpeg or its input is closed
            LOGGER.debug("ffmpeg input ended: {}", e.getMessage());
        }
    }

    private static void logErrors(Process process) {
        try (BufferedReader err = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = err.readLine()) != null) LOGGER.warn("ffmpeg: {}", line);
        } catch (IOException ignored) {
            // the process has ended
        }
    }

    private static File nullFile() {
        return new File(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "NUL" : "/dev/null");
    }

    static String locate(String configuredPath) {
        if (configuredPath != null && !configuredPath.isBlank()) return configuredPath;

        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        boolean windows = os.contains("win");
        String program = windows ? "ffmpeg.exe" : "ffmpeg";
        String platform = (windows ? "Windows" : os.contains("mac") ? "macOS" : "Linux") + "_"
                + (arch.contains("aarch64") || arch.contains("arm64") ? (os.contains("mac") ? "arm64" : "aarch64") : "x86_64");

        // the project (started in the root or in server/) or an installation with bin/ next to it
        Path cwd = Path.of(System.getProperty("user.dir"));
        for (Path base : List.of(cwd, cwd.resolve(".."), cwd.resolve("../.."))) {
            Path candidate = base.resolve("bin").resolve(platform).resolve(program).normalize();
            if (Files.isExecutable(candidate)) return candidate.toString();
        }
        return program;   // from the PATH
    }
}
