package net.haraldkreuzer.jslimserver.core.plugin;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Read-only structured query exposed by a loaded plugin as {@code <plugin> <name> [key:value ...]}.
 * <p>
 * Optionally {@code subscribable}: clients may subscribe over Cometd with {@code subscribe:<seconds>} to receive
 * periodic live pushes without coupling {@code control} to any concrete plugin.
 *
 * @param pluginId     the owning plugin id
 * @param name         second verb of the command (camelCase, must not collide with any action of the same plugin)
 * @param subscribable whether clients may subscribe periodically via Cometd {@code subscribe:<seconds>}
 * @param query        synchronous query function receiving tagged string parameters and returning top-level result entries
 */
public record PluginQuery(
        String pluginId,
        String name,
        boolean subscribable,
        Function<Map<String, String>, Map<String, Object>> query) {

    public PluginQuery {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(query, "query");
        if (!name.matches("[a-z][A-Za-z0-9]*")) {
            throw new IllegalArgumentException("not a query name: " + name);
        }
    }
}
