package net.haraldkreuzer.jslimserver.control.settings;

import java.util.Map;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The server settings under their LMS names ({@link ServerPrefTable}), for {@code pref}, {@code serverstatus … prefs:}
 * and the pushes. Two LMS prefs are configuration of the server, not settings, and can only be read: {@code httpport}
 * ({@link ServerHost#httpPort()}) and {@code cachedir} ({@code jslimserver.db-dir}).
 * The three lists {@code ignoreInAudioScan}, {@code ignoreInVideoScan}, {@code ignoreInImageScan} have no setting
 * behind them (only music, no folder options per media type): they are empty, and setting them
 * changes nothing.
 */
@Component
public class ServerPrefs {

    private static final Logger log = LoggerFactory.getLogger(ServerPrefs.class);

    private final SettingsStore settings;
    private final ServerHost serverHost;
    private final Path databaseDir;

    public ServerPrefs(SettingsStore settings, ServerHost serverHost,
                       @Value("${jslimserver.db-dir}") Path databaseDir) {
        this.settings = settings;
        this.serverHost = serverHost;
        this.databaseDir = databaseDir;
    }

    /** The value in the LMS form; empty for a name the server does not know (Perl: a pref without value). */
    public Optional<Object> read(String name) {
        return switch (name) {
            case "httpport" -> Optional.of(String.valueOf(serverHost.httpPort()));
            case "cachedir" -> Optional.of(databaseDir.toAbsolutePath().normalize().toString());
            // no folder is skipped: each music folder is scanned for music
            case "ignoreInAudioScan", "ignoreInVideoScan", "ignoreInImageScan" -> Optional.of(List.of());
            default -> ServerPrefTable.named(name).map(this::value);
        };
    }

    /**
     * Sets the pref from its LMS form. Nothing happens for a name the server does not know (there are only declared
     * settings), for configuration, or for a value the setting does not accept (Perl: the validator refuses it, the
     * command ends silently).
     */
    public void write(String name, Object value) {
        Optional<LmsPref<?>> pref = ServerPrefTable.named(name);
        if (pref.isEmpty()) {
            log.debug("pref {}: not a setting of the server, not stored", name);
            return;
        }
        Map<String, SettingsValues.Problem> refused = set(pref.get(), value);
        if (!refused.isEmpty()) log.info("pref {}: {} not accepted {}", name, value, refused);
    }

    /** The LMS names whose value differs between the old and the new settings of the change. */
    public Set<String> changed(SettingsChanged.Global<?> change) {
        return changedNames(change);
    }

    // =================================================================================================================

    private <T extends Record> Object value(LmsPref<T> pref) {
        return pref.read().apply(settings.get(global(pref)));
    }

    /** the problems of the value; none if it is set */
    private <T extends Record> Map<String, SettingsValues.Problem> set(LmsPref<T> pref, Object value) {
        return settings.tryUpdate(global(pref),
                s -> SettingsValues.converted(pref.name(), value, () -> pref.write().apply(s, value))).errors();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> Set<String> changedNames(SettingsChanged.Global<T> change) {
        return ServerPrefTable.ALL.stream()
                .filter(pref -> pref.area().equals(change.area()))
                .map(pref -> (LmsPref<T>) pref)
                .filter(pref -> !Objects.equals(pref.read().apply(change.before()), pref.read().apply(change.after())))
                .map(LmsPref::name)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static <T extends Record> SettingsArea.Global<T> global(LmsPref<T> pref) {
        if (pref.area() instanceof SettingsArea.Global<T> global) return global;
        throw new IllegalStateException(pref.name() + " is not a server pref");
    }
}
