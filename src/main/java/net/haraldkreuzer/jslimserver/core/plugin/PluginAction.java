package net.haraldkreuzer.jslimserver.core.plugin;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/**
 * Something a user (a form of a client) or a client (a command) does with a plugin, e.g. add an account: a command
 * {@code <plugin> <name> key:value …} (Perl: addDispatch in a plugin). A bean of the
 * working part of a plugin, so it exists only while the plugin is on.
 * <p>
 * The actions are beans of their own, not part of the {@link PluginDescriptor}: the descriptor exists also when the
 * plugin is off, the code an action runs only when it is on.
 *
 * @param pluginId   the plugin it belongs to
 * @param name       its name, the second word of the command
 * @param titleToken its title as a string token
 * @param params     its parameters as a record, with the types and annotations of settings ({@code @Secret} for a
 *                   password)
 * @param scope      PLAYER: it needs a player and runs in its mailbox
 * @param run        what it does — asynchronous, an action may talk to a service on the network
 * @param positional parameters that may also come as words after the name, in this order (Perl: the _params of
 *                   addDispatch, e.g. {@code audioscrobbler loveTrack <url>})
 */
public record PluginAction<P extends Record>(String pluginId, String name, String titleToken, Class<P> params,
                                             Scope scope,
                                             BiFunction<Optional<PlayerId>, P, CompletableFuture<ActionResult>> run,
                                             List<String> positional) {

    public enum Scope { SERVER, PLAYER }

    public PluginAction {
        if (!name.matches("[a-z][A-Za-z0-9]*")) throw new IllegalArgumentException("not an action name: " + name);
        SettingsSchema schema = SettingsSchema.of(params);     // the types of settings, checked now
        positional = List.copyOf(positional);
        for (String key : positional) {
            if (schema.field(key).isEmpty())
                throw new IllegalArgumentException("action " + name + ": " + key + " is not a parameter");
        }
    }

    public PluginAction(String pluginId, String name, String titleToken, Class<P> params, Scope scope,
                        BiFunction<Optional<PlayerId>, P, CompletableFuture<ActionResult>> run) {
        this(pluginId, name, titleToken, params, scope, run, List.of());
    }

    /** Runs it with checked parameters */
    public CompletableFuture<ActionResult> run(Optional<PlayerId> player, Record parameters) {
        return run.apply(player, params.cast(parameters));
    }
}
