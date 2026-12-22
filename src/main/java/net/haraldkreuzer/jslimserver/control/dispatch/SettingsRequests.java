package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingsForms;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.settings.SettingsForm;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues.Problem;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * {@code settings schema|get|set server} and, with a player, {@code settings schema|get|set player|alarms} — the
 * settings of the server, of a player and of its alarms as their pages offer them, for the WebUI. The
 * same wire form as {@code pluginsettings}: the description comes from the core ({@link SettingsForms}), here only its
 * JSON. Not an LMS command: the LMS builds its settings pages on the server (Slim::Web::Settings); its clients keep
 * {@code pref}/{@code playerpref}, which are unchanged.
 * <p>
 * {@code schema}: id, scope, title, help and fields. {@code get}: values — only the fields of the form, secrets as
 * set or not. {@code set <key or path>:<value> …}: {@code ok:1}, or {@code error} and {@code field_errors} per key; then
 * nothing is changed. A change goes through the store (a player's through its mailbox), like one of pref/playerpref,
 * and is reported the same way (ServerEvent/SettingsChanged.PerPlayer).
 */
@Component
public class SettingsRequests implements CommandRegistrar {

    private final SettingsForms forms;
    private final SettingsStore store;
    private final PlayerSettingsService playerSettings;
    private final SettingsValues values;
    private final SettingsSchemaJson json;
    private final Translations translations;

    public SettingsRequests(SettingsForms forms, SettingsStore store, PlayerSettingsService playerSettings,
                            SettingsValues values, SettingsSchemaJson json, Translations translations) {
        this.forms = forms;
        this.store = store;
        this.playerSettings = playerSettings;
        this.values = values;
        this.json = json;
        this.translations = translations;
    }

    /** The commands into the dispatch table */
    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("settings", "schema", "_area"), 0, 1, 1, this::schema);
        registry.addDispatch(List.of("settings", "get", "_area"), 0, 1, 1, this::get);
        registry.addDispatch(List.of("settings", "set", "_area"), 0, 0, 1, this::set);
    }

    /** {@code settings schema <area>} — what a client needs to draw the form, texts in the language of the request */
    public void schema(Request request) {
        SettingsForm<?> form = form(request);
        if (form == null) return;
        request.addResult("id", form.area().id());
        request.addResult("scope", form.area() instanceof SettingsArea.PerPlayer<?> ? "player" : "server");
        request.addResult("title", translations.text(form.title()));
        form.help().ifPresent(help -> request.addResult("help", translations.text(help)));
        request.addResult("fields", json.fields(form.schema().fields(), false));
        request.setStatus(RequestStatus.DONE);
    }

    /** {@code settings get <area>} — the values of the fields of the form */
    public void get(Request request) {
        SettingsForm<?> form = form(request);
        if (form == null) return;
        request.addResult("values", values.visible(form.schema(), current(form, request.getPlayer())));
        request.setStatus(RequestStatus.DONE);
    }

    /** {@code settings set <area> <key or path>:<value> …} */
    public void set(Request request) {
        SettingsForm<?> form = form(request);
        if (form == null) return;
        Map<String, String> changes = new LinkedHashMap<>();
        request.getParams().forEach((key, value) -> {
            if (!key.startsWith("_") && value != null) changes.put(key, String.valueOf(value));
        });
        if (changes.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Map<String, Problem> errors = change(form, request.getPlayer(), changes);
        if (errors.isEmpty()) {
            request.addResult("ok", 1);
        } else {
            request.addResult("error", "invalid");
            request.addResult("field_errors", json.errors(errors));
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * The form of the area of the request: the server's, the library's, or the player's or its alarms' with the
     * request's player
     */
    private SettingsForm<?> form(Request request) {
        String area = request.getParam("_area");
        Player player = request.getPlayer();
        if ("server".equals(area)) return forms.server();
        if ("library".equals(area)) return forms.library();
        if ("player".equals(area) && player != null) return forms.player(player);
        if ("alarms".equals(area) && player != null) return forms.alarms(player);
        request.setStatus(RequestStatus.BAD_PARAMS);
        return null;
    }

    private <T extends Record> T current(SettingsForm<T> form, Player player) {
        return switch (form.area()) {
            case SettingsArea.Global<T> global -> store.get(global);
            case SettingsArea.PerPlayer<T> perPlayer -> playerSettings.get(perPlayer, player.id());
        };
    }

    /** The changes laid over the settings as the store has them then: a change of another field meanwhile stays */
    private <T extends Record> Map<String, Problem> change(SettingsForm<T> form, Player player,
                                                           Map<String, String> changes) {
        Function<T, SettingsValues.Outcome<T>> change = values.change(form.schema(), changes);
        SettingsValues.Outcome<T> outcome = switch (form.area()) {
            case SettingsArea.Global<T> global -> store.tryUpdate(global, change);
            case SettingsArea.PerPlayer<T> perPlayer -> playerSettings.tryUpdate(perPlayer, player.id(), change);
        };
        return outcome.errors();
    }
}
