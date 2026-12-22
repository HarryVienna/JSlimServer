package net.haraldkreuzer.jslimserver.core.plugin;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * The plugins of the server (Perl: Slim::Utils::PluginManager): their descriptors, which are on in the settings and
 * which were loaded at the start, and the actions and queries of the loaded ones. A plugin switched on or off takes
 * effect at the next start, so the two can differ until then.
 */
@Component
public class Plugins {

    private final List<PluginDescriptor> all;
    private final List<PluginAction<?>> actions;
    private final List<PluginQuery> queries;
    private final SettingsStore settings;
    /** the plugins loaded at the start: on in the settings the conditions read (ConditionalOnPlugin) */
    private final Set<String> active;

    public Plugins(ObjectProvider<PluginDescriptor> descriptorBeans, ObjectProvider<PluginAction<?>> actionBeans,
                   ObjectProvider<PluginQuery> queryBeans, SettingsStore settings) {
        List<PluginDescriptor> descriptors = descriptorBeans.orderedStream().toList();
        List<PluginAction<?>> actions = actionBeans.orderedStream().toList();
        List<PluginQuery> queries = queryBeans.orderedStream().toList();
        Set<String> ids = new HashSet<>();
        for (PluginDescriptor descriptor : descriptors) {
            if (!ids.add(descriptor.id())) throw new IllegalStateException("two plugins with the id " + descriptor.id());
        }
        Set<String> commandNames = new HashSet<>();
        for (PluginAction<?> action : actions) {
            if (!ids.contains(action.pluginId()))
                throw new IllegalStateException("action " + action.name() + " of an unknown plugin " + action.pluginId());
            if (!commandNames.add(action.pluginId() + " " + action.name()))
                throw new IllegalStateException("two actions " + action.pluginId() + " " + action.name());
        }
        for (PluginQuery query : queries) {
            if (!ids.contains(query.pluginId()))
                throw new IllegalStateException("query " + query.name() + " of an unknown plugin " + query.pluginId());
            if (!commandNames.add(query.pluginId() + " " + query.name()))
                throw new IllegalStateException("duplicate command " + query.pluginId() + " " + query.name());
        }
        this.all = descriptors.stream().sorted(Comparator.comparing(PluginDescriptor::id)).toList();
        this.actions = List.copyOf(actions);
        this.queries = List.copyOf(queries);
        this.settings = settings;
        ServerSettings.Plugins atStart = settings.get(ServerSettings.AREA).plugins();
        this.active = all.stream().filter(plugin -> atStart.on(plugin.id(), plugin.enabledByDefault()))
                .map(PluginDescriptor::id).collect(Collectors.toUnmodifiableSet());
    }

    /** all plugins, on or off, by id */
    public List<PluginDescriptor> all() {
        return all;
    }

    public Optional<PluginDescriptor> find(String id) {
        return all.stream().filter(descriptor -> descriptor.id().equals(id)).findFirst();
    }

    /** on in the settings — loaded from the next start */
    public boolean enabled(String id) {
        return find(id).map(plugin -> settings.get(ServerSettings.AREA).plugins().on(id, plugin.enabledByDefault()))
                .orElse(false);
    }

    /** loaded at this start, its beans are working */
    public boolean active(String id) {
        return active.contains(id);
    }

    /** the actions of all loaded plugins */
    public List<PluginAction<?>> actions() {
        return actions;
    }

    /** the actions of one plugin, none while it is not loaded */
    public List<PluginAction<?>> actions(String id) {
        return actions.stream().filter(action -> action.pluginId().equals(id)).toList();
    }

    /** the structured read-only queries of all loaded plugins */
    public List<PluginQuery> queries() {
        return queries;
    }

    /**
     * Runs an action of a plugin for the player, as an option of its choice does (Perl: the action of a radio item);
     * an action of a plugin that is not loaded does nothing
     */
    public CompletableFuture<ActionResult> run(PlayerId player, String pluginId, String actionName, Record params) {
        return actions(pluginId).stream().filter(action -> action.name().equals(actionName)).findFirst()
                .map(action -> action.run(Optional.of(player), params))
                .orElseGet(() -> CompletableFuture.completedFuture(new ActionResult.Done(null)));
    }

    /** Switches a plugin on or off from the next start (Perl: Slim::Utils::PluginManager enablePlugin/disablePlugin) */
    public void enable(String id, boolean on) {
        if (find(id).isEmpty()) throw new IllegalArgumentException("no plugin " + id);
        settings.update(ServerSettings.AREA, server -> server.withPlugins(server.plugins().switched(id, on)));
    }
}
