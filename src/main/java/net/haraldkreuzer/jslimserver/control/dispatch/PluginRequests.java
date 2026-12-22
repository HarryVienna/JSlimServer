package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.plugin.PluginAction;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.PluginQuery;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.server.ServerLifecycle;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues.Problem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The plugins towards clients: the query {@code plugins}, the command
 * {@code pluginenable}, {@code pluginsettings schema|get|set} and the actions of the plugins as commands
 * {@code <plugin> <action> key:value …}. Unlike Perl: the LMS has none of the first ones — it shows its plugins and their
 * settings only on its own web pages (Slim::Web::Settings); the actions are its plugins' addDispatch.
 */
@Component
public class PluginRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(PluginRequests.class);

    private final Plugins plugins;
    private final MenuFeeds menuFeeds;
    private final Translations translations;
    private final SettingsStore store;
    private final PlayerSettingsService playerSettings;
    private final SettingsValues values;
    private final SettingsSchemaJson json;
    private final ServerLifecycle lifecycle;

    public PluginRequests(Plugins plugins, MenuFeeds menuFeeds, Translations translations, SettingsStore store,
                          PlayerSettingsService playerSettings, SettingsValues values, SettingsSchemaJson json,
                          ServerLifecycle lifecycle) {
        this.lifecycle = lifecycle;
        this.plugins = plugins;
        this.menuFeeds = menuFeeds;
        this.translations = translations;
        this.store = store;
        this.playerSettings = playerSettings;
        this.values = values;
        this.json = json;
    }

    /** The commands into the dispatch table (Perl: Request.pm init, and addDispatch of each plugin) */
    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("plugins", "_index", "_quantity"), 0, 1, 1, this::plugins);
        registry.addDispatch(List.of("pluginenable", "_id", "_enable"), 0, 0, 0, this::enable);
        registry.addDispatch(List.of("pluginsettings", "schema", "_id"), 0, 1, 1, this::schema);
        registry.addDispatch(List.of("pluginsettings", "get", "_id"), 0, 1, 1, this::get);
        registry.addDispatch(List.of("pluginsettings", "set", "_id"), 0, 0, 1, this::set);
        for (PluginAction<?> action : plugins.actions()) {
            List<String> terms = new ArrayList<>(List.of(action.pluginId(), action.name()));
            action.positional().forEach(key -> terms.add("_" + key));
            registry.addDispatch(terms,
                    action.scope() == PluginAction.Scope.PLAYER ? 1 : 0, 0, 1, request -> run(action, request));
        }
        for (PluginQuery query : plugins.queries()) {
            registry.addDispatch(List.of(query.pluginId(), query.name()),
                    0, 1, 1, query.subscribable(), request -> runQuery(query, request));
        }
    }

    // =================================================================================================================
    // plugins, pluginenable
    // =================================================================================================================

    /**
     * {@code plugins <start> <count>} — count and plugins_loop: id, name, description (in the language of the
     * request), icon, enabled (on in the settings), active (loaded at this start; differs from enabled until the
     * next start), settings (each area with id and scope server/player). And can_restart: whether
     * {@code restartserver} can start the server anew, so that a switch takes effect at once (Perl:
     * main::canRestartServer, which the LMS shows only on its own plugin page).
     */
    public void plugins(Request request) {
        List<PluginDescriptor> all = plugins.all();
        int count = all.size();
        Request.Normalized range = request.normalize(request.getParams().get("_index"),
                request.getParams().get("_quantity"), count);
        request.addResult("count", count);
        request.addResult("can_restart", lifecycle.canRestart() ? 1 : 0);
        if (range.valid() && count > 0) {
            int cnt = 0;
            for (PluginDescriptor plugin : all.subList(range.startIndex(), range.end() + 1)) {
                String loop = "plugins_loop";
                request.addResultLoop(loop, cnt, "id", plugin.id());
                request.addResultLoop(loop, cnt, "name", translations.text(plugin.nameToken()));
                request.addResultLoop(loop, cnt, "description", translations.text(plugin.descriptionToken()));
                int index = cnt;
                plugin.icon().ifPresent(icon -> request.addResultLoop(loop, index, "icon", icon));
                request.addResultLoop(loop, cnt, "enabled", plugins.enabled(plugin.id()) ? 1 : 0);
                request.addResultLoop(loop, cnt, "active", plugins.active(plugin.id()) ? 1 : 0);
                request.addResultLoop(loop, cnt, "settings", plugin.settings().stream().map(PluginRequests::area).toList());
                request.addResultLoop(loop, cnt, "menus", menuFeeds.of(plugin.id()).stream().map(this::menu).toList());
                cnt++;
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** {@code pluginenable <id> 0|1} — on or off from the next start */
    public void enable(Request request) {
        String id = request.getParam("_id");
        String on = request.getParam("_enable");
        if (id == null || plugins.find(id).isEmpty() || !("0".equals(on) || "1".equals(on))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        plugins.enable(id, "1".equals(on));
        request.setStatus(RequestStatus.DONE);
    }

    /** a menu of a plugin for the WebUI: its tag (the word of its commands), title, node, icon and weight */
    private Map<String, Object> menu(MenuFeed feed) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("tag", feed.tag());
        entry.put("title", translations.text(feed.titleToken()));
        entry.put("node", feed.node().name().toLowerCase(Locale.ROOT));
        entry.put("icon", feed.icon());
        entry.put("weight", feed.weight());
        return entry;
    }

    private static Map<String, Object> area(SettingsArea<?> area) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", area.id());
        entry.put("scope", scope(area));
        return entry;
    }

    private static String scope(SettingsArea<?> area) {
        return area instanceof SettingsArea.PerPlayer<?> ? "player" : "server";
    }

    // =================================================================================================================
    // pluginsettings
    // =================================================================================================================

    /**
     * {@code pluginsettings schema <id>} — areas (id, scope, title, fields) and actions (name, title, scope, params)
     * of a plugin: what a client needs to draw its settings. Texts in the language
     * of the request.
     */
    public void schema(Request request) {
        Optional<PluginDescriptor> plugin = plugins.find(request.getParam("_id"));
        if (plugin.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        List<Map<String, Object>> areas = new ArrayList<>();
        for (SettingsArea<?> area : plugin.get().settings()) {
            Map<String, Object> entry = area(area);
            entry.put("title", translations.text(plugin.get().nameToken()));
            entry.put("fields", json.fields(SettingsSchema.of(area.type()).fields(), false));
            areas.add(entry);
        }
        List<Map<String, Object>> actions = new ArrayList<>();
        for (PluginAction<?> action : plugins.actions(plugin.get().id())) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", action.name());
            entry.put("title", translations.text(action.titleToken()));
            entry.put("scope", action.scope() == PluginAction.Scope.PLAYER ? "player" : "server");
            entry.put("params", json.fields(SettingsSchema.of(action.params()).fields(), true));
            actions.add(entry);
        }
        request.addResult("id", plugin.get().id());
        request.addResult("active", plugins.active(plugin.get().id()) ? 1 : 0);
        request.addResult("areas", areas);
        request.addResult("actions", actions);
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * {@code pluginsettings get <id>} — the values of the plugin's server-wide settings ({@code server}) and, with a
     * player, of the player's ({@code player}); without hidden fields, secrets only as {@code {set: 1|0}}. Only for
     * a plugin loaded at this start.
     */
    public void get(Request request) {
        Optional<PluginDescriptor> plugin = activePlugin(request);
        if (plugin.isEmpty()) return;
        PlayerId player = request.getPlayerId();
        for (SettingsArea<?> area : plugin.get().settings()) {
            switch (area) {
                case SettingsArea.Global<?> global -> request.addResult("server", values.visible(store.get(global)));
                case SettingsArea.PerPlayer<?> perPlayer -> {
                    if (player != null) request.addResult("player", values.visible(playerSettings.get(perPlayer, player)));
                }
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * {@code pluginsettings set <id> [scope:player] <key>:<value> …} — changes the server-wide settings, or with
     * {@code scope:player} those of the request's player (in its mailbox). Answers {@code ok:1}, or {@code error} and
     * {@code field_errors} per key; nothing is changed then.
     */
    public void set(Request request) {
        Optional<PluginDescriptor> plugin = activePlugin(request);
        if (plugin.isEmpty()) return;
        boolean forPlayer = "player".equals(request.getParam("scope"));
        Map<String, String> changes = tagged(request);
        changes.remove("scope");
        if (changes.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Optional<SettingsArea<?>> area = plugin.get().settings().stream()
                .filter(a -> forPlayer == a instanceof SettingsArea.PerPlayer<?>).findFirst();
        if (area.isEmpty() || (forPlayer && request.getPlayerId() == null)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Map<String, Problem> errors = switch (area.get()) {
            case SettingsArea.Global<?> global -> setGlobal(global, changes);
            case SettingsArea.PerPlayer<?> perPlayer -> setPlayer(perPlayer, request.getPlayerId(), changes);
        };
        answer(request, errors);
    }

    /** The changes laid over the settings as the store has them then: a change of another field meanwhile stays */
    private <T extends Record> Map<String, Problem> setGlobal(SettingsArea.Global<T> area, Map<String, String> changes) {
        return store.tryUpdate(area, values.<T>change(changes)).errors();
    }

    private <T extends Record> Map<String, Problem> setPlayer(SettingsArea.PerPlayer<T> area, PlayerId player,
                                                              Map<String, String> changes) {
        return playerSettings.tryUpdate(area, player, values.<T>change(changes)).errors();
    }

    private void answer(Request request, Map<String, Problem> errors) {
        if (errors.isEmpty()) {
            request.addResult("ok", 1);
        } else {
            request.addResult("error", "invalid");
            request.addResult("field_errors", json.errors(errors));
        }
        request.setStatus(RequestStatus.DONE);
    }

    private Optional<PluginDescriptor> activePlugin(Request request) {
        Optional<PluginDescriptor> plugin = plugins.find(request.getParam("_id"));
        if (plugin.isEmpty() || !plugins.active(plugin.get().id())) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return Optional.empty();
        }
        return plugin;
    }

    // =================================================================================================================
    // actions
    // =================================================================================================================

    /**
     * {@code <plugin> <action> key:value …} — checks the parameters, masks the secret ones in the request, runs the
     * action and answers when it is done: {@code ok:1} and {@code message}, or {@code error} and {@code field_errors}
     * (texts in the language of the request).
     */
    <P extends Record> void run(PluginAction<P> action, Request request) {
        Map<String, String> raw = tagged(request);
        // the words after the name (Perl: positional params of addDispatch); a key:value of the same name wins
        for (String key : action.positional()) {
            String value = request.getParam("_" + key);
            // the dispatch puts the next word there, also a "key:value" — then it is that parameter
            if (value != null && value.startsWith(key + ":")) value = value.substring(key.length() + 1);
            if (value != null && !value.isEmpty()) raw.putIfAbsent(key, value);
        }
        SettingsSchema.of(action.params()).fields().stream().filter(FieldSchema::secret)
                .forEach(field -> request.hideSecret(field.key()));
        switch (values.parameters(action.params(), raw)) {
            case SettingsValues.Outcome.Invalid<P> invalid -> answer(request, invalid.errors());
            case SettingsValues.Outcome.Valid<P> valid -> {
                Language language = request.getLanguage();
                request.setStatus(RequestStatus.PROCESSING);
                action.run(Optional.ofNullable(request.getPlayerId()), valid.value()).whenComplete((result, failure) -> {
                    if (failure != null) {
                        LOGGER.warn("{} {}: {}", action.pluginId(), action.name(), failure.getMessage(), failure);
                        request.addResult("error", String.valueOf(failure.getMessage()));
                    } else {
                        switch (result) {
                            case ActionResult.Done done -> {
                                request.addResult("ok", 1);
                                if (done.messageToken() != null)
                                    request.addResult("message", text(language, done.messageToken(), done.args()));
                            }
                            case ActionResult.Failed failed -> {
                                request.addResult("error", text(language, failed.messageToken(), failed.args()));
                                Map<String, String> fieldErrors = new LinkedHashMap<>();
                                failed.fieldErrors().forEach((key, token) -> fieldErrors.put(key, text(language, token, List.of())));
                                if (!fieldErrors.isEmpty()) request.addResult("field_errors", fieldErrors);
                            }
                        }
                    }
                    request.setStatus(RequestStatus.DONE);
                });
            }
        }
    }

    private void runQuery(PluginQuery query, Request request) {
        Map<String, Object> result = query.query().apply(tagged(request));
        if (result != null) {
            result.forEach(request::addResult);
        }
        request.setStatus(RequestStatus.DONE);
    }

    private String text(Language language, String token, List<Object> args) {
        Object[] values = args.toArray();
        return language != null ? translations.text(language, token, values) : translations.text(token, values);
    }

    /** the key:value parameters of the request (the positional ones start with "_") */
    private static Map<String, String> tagged(Request request) {
        Map<String, String> tagged = new LinkedHashMap<>();
        request.getParams().forEach((key, value) -> {
            if (!key.startsWith("_") && value != null) tagged.put(key, String.valueOf(value));
        });
        return tagged;
    }
}
