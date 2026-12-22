package net.haraldkreuzer.jslimserver;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Where the server keeps its files — never in the working directory, so it does not matter where it is started.
 * Like the LMS ({@code --prefsdir}, {@code --cachedir}, {@code --logdir}) there is one data directory with three
 * parts, each of which can be moved on its own:
 * <ul>
 *   <li>{@code prefs} — the settings (core.settings: {@code server.yaml}, {@code players/}, …);</li>
 *   <li>{@code db} — the H2 database: the library, and what no scan could tell again (when a track was added);</li>
 *   <li>{@code logs}.</li>
 * </ul>
 * Properties {@code jslimserver.data-dir}, {@code .prefs-dir}, {@code .db-dir}, {@code .log-dir}
 * (application.yml derives the three parts from the data directory; the H2 url and the log file use them too).
 * The music folders are not here: they are the absolute paths of the {@code mediadirs} pref.
 */
@ConfigurationProperties("jslimserver")
public record DataDirectories(Path dataDir, Path prefsDir, Path dbDir, Path logDir) {

    /** Windows {@code %ProgramData%\JSlimServer} (next to the LMS's {@code Squeezebox}), else {@code /var/lib/jslimserver}. */
    public static Path osDefault() {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            String programData = System.getenv("ProgramData");
            return Path.of(programData != null ? programData : "C:\\ProgramData", "JSlimServer");
        }
        return Path.of("/var/lib/jslimserver");
    }
}
