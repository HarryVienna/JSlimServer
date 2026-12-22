package net.haraldkreuzer.jslimserver.plugins.monitor;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Classifies JSlimServer's main JVM process, child subprocesses (ffmpeg, soloist, pw-record, update scripts) and
 * companion PipeWire daemons into human-readable roles and concise details for the WebUI process table.
 */
final class ProcessClassifier {

    record Classification(String role, String name, String detail) {
    }

    private ProcessClassifier() {
    }

    static Classification classify(long pid, long selfPid, String executable, List<String> args) {
        if (pid == selfPid) {
            return new Classification("server", "JSlimServer", "Java " + Runtime.version().feature());
        }
        String base = baseName(executable).toLowerCase(Locale.ROOT);
        List<String> safeArgs = args != null ? args : List.of();

        if (base.equals("soloist") || base.equals("soloist.exe")) {
            if (safeArgs.stream().anyMatch(a -> a.contains("crashpad-handler"))) {
                return new Classification("spotify", "soloist (crashpad)", "Crash-Handler");
            }
            String device = argValue(safeArgs, "-n", "--device-name");
            return new Classification("spotify", "soloist", device != null ? device : "Spotify Connect");
        }
        if (base.equals("ffmpeg") || base.equals("ffmpeg.exe")) {
            String format = argValue(safeArgs, "-f", null);
            String codec = argValue(safeArgs, "-c:a", null);
            String detail = codec != null ? codec.toUpperCase(Locale.ROOT)
                    : (format != null ? format.toUpperCase(Locale.ROOT) : "Transcoding");
            return new Classification("transcode", "ffmpeg", detail);
        }
        if (base.equals("pw-record")) {
            String target = argValue(safeArgs, "--target", null);
            return new Classification("capture", "pw-record", target != null ? target : "PipeWire Capture");
        }
        if (base.equals("pipewire") || base.equals("pipewire-pulse") || base.equals("wireplumber")) {
            return new Classification("audio", base, "PipeWire");
        }
        if (base.contains("update-soloist") || safeArgs.stream().anyMatch(a -> a.contains("update-soloist"))) {
            return new Classification("spotify", "update-soloist.sh", "Updater");
        }
        if (base.equals("pactl")) {
            return new Classification("audio", "pactl", "PipeWire Control");
        }
        return new Classification("other", base.isEmpty() ? "process" : base, "");
    }

    static String baseName(String executable) {
        if (executable == null || executable.isBlank()) return "";
        try {
            Path fileName = Path.of(executable).getFileName();
            return fileName != null ? fileName.toString() : executable;
        } catch (RuntimeException ignored) {
            int slash = Math.max(executable.lastIndexOf('/'), executable.lastIndexOf('\\'));
            return slash >= 0 ? executable.substring(slash + 1) : executable;
        }
    }

    private static String argValue(List<String> args, String shortFlag, String longFlag) {
        for (int i = 0; i < args.size() - 1; i++) {
            String token = args.get(i);
            if (token.equals(shortFlag) || (longFlag != null && token.equals(longFlag))) {
                return args.get(i + 1);
            }
        }
        return null;
    }
}
