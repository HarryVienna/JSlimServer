package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestPlugins;
import com.sun.net.httpserver.HttpServer;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.plugin.PluginAction;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.PluginQuery;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.core.server.ServerLifecycle;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerAccounts;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerClient;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerPlugin;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The plugins towards clients: plugins, pluginenable, pluginsettings schema/get/set,
 * the scrobbler's actions against a stand-in for Last.fm, and that a password never comes back.
 */
class PluginRequestsTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @TempDir
    Path prefs;

    private SettingsStore store;
    private PluginRequests requests;
    private Plugins plugins;
    private HttpServer lastFm;
    /** what the stand-in for Last.fm answers to a handshake */
    private final AtomicReference<String> handshakeAnswer = new AtomicReference<>("OK\nsession\nhttp://np\nhttp://sub\n");
    private final List<String> handshakes = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        store = new SettingsStore(prefs, VALIDATOR, event -> { });
        lastFm = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        lastFm.createContext("/", exchange -> {
            handshakes.add(exchange.getRequestURI().getQuery());
            byte[] body = handshakeAnswer.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        lastFm.start();

        PluginDescriptor scrobbler = new AudioScrobblerPlugin().audioScrobblerDescriptor();
        PluginDescriptor demo = new PluginDescriptor("demo", "PLUGIN_AUDIOSCROBBLER_MODULE_NAME",
                "SETUP_PLUGIN_AUDIOSCROBBLER_OVERVIEW", "1.0", Optional.of("/plugins/Demo/html/images/icon.png"), List.of(), true);
        AudioScrobblerAccounts accounts = new AudioScrobblerAccounts(store, new AudioScrobblerClient());
        plugins = TestPlugins.of(List.of(scrobbler, demo),
                List.of(accounts.audioScrobblerAddAccount(), accounts.audioScrobblerRemoveAccount()), store);
        requests = new PluginRequests(plugins, TestPlugins.menus(plugins, List.of()), TestTexts.TRANSLATIONS, store,
                null, new SettingsValues(VALIDATOR),
                new SettingsSchemaJson(TestTexts.TRANSLATIONS), lifecycle);
    }

    private final ServerLifecycle lifecycle = mock(ServerLifecycle.class);

    @AfterEach
    void tearDown() {
        lastFm.stop(0);
    }

    private String apiUrl() {
        return "http://127.0.0.1:" + lastFm.getAddress().getPort() + "/";
    }

    private static Request request(String command, Map<String, Object> params) {
        return new Request(null, Operation.of(command, false), new HashMap<>(params));
    }

    private PluginAction<?> action(String name) {
        return plugins.actions(AudioScrobblerPlugin.ID).stream().filter(a -> a.name().equals(name)).findFirst().orElseThrow();
    }

    private Request runAction(String name, Map<String, Object> params) throws Exception {
        Request request = request(AudioScrobblerPlugin.ID, params);
        List<Object> line = new ArrayList<>(List.of(AudioScrobblerPlugin.ID, name));
        params.forEach((key, value) -> line.add(key + ":" + value));
        request.setRequestLine(line);
        requests.run(action(name), request);
        return request.whenDone().get(10, TimeUnit.SECONDS);
    }

    @SuppressWarnings("unchecked")
    private static <T> T result(Request request, String key) {
        return (T) request.getResult(key);
    }

    // =================================================================================================================
    // plugins, pluginenable
    // =================================================================================================================

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> plugins(Object index, Object quantity) {
        Request request = request("plugins", Map.of("_index", index, "_quantity", quantity));
        requests.plugins(request);
        assertThat(request.getResult("count")).isEqualTo(2);
        Object loop = request.getResult("plugins_loop");
        return loop == null ? List.of() : (List<Map<String, Object>>) loop;
    }

    /** whether a switch can take effect at once: the server says if restartserver can start it anew */
    @Test
    void thePluginsTellWhetherTheServerCanRestart() {
        Request request = request("plugins", Map.of("_index", "0", "_quantity", "10"));
        requests.plugins(request);
        assertThat(request.getResult("can_restart")).isEqualTo(0);

        when(lifecycle.canRestart()).thenReturn(true);
        request = request("plugins", Map.of("_index", "0", "_quantity", "10"));
        requests.plugins(request);
        assertThat(request.getResult("can_restart")).isEqualTo(1);
    }

    @Test
    void thePluginsWithNameSettingsAndState() {
        List<Map<String, Object>> loop = plugins("0", "10");

        assertThat(loop).hasSize(2);
        Map<String, Object> scrobbler = loop.getFirst();
        assertThat(scrobbler).containsEntry("id", "audioscrobbler").containsEntry("name", "Last.fm Audioscrobbler")
                .containsEntry("enabled", 1).containsEntry("active", 1).doesNotContainKey("icon")
                .containsEntry("settings", List.of(Map.of("id", "plugins/audioscrobbler", "scope", "server"),
                        Map.of("id", "plugins/audioscrobbler", "scope", "player")));
        assertThat((String) scrobbler.get("description")).isNotBlank();
        assertThat(loop.get(1)).containsEntry("id", "demo").containsEntry("icon", "/plugins/Demo/html/images/icon.png")
                .containsEntry("settings", List.of());
    }

    @Test
    void aPageOfThePlugins() {
        assertThat(plugins("1", "1")).singleElement().satisfies(p -> assertThat(p).containsEntry("id", "demo"));
        assertThat(plugins("2", "5")).isEmpty();
    }

    @Test
    void switchedOffItIsDisabledButStillActiveUntilTheNextStart() {
        Request request = request("pluginenable", Map.of("_id", "audioscrobbler", "_enable", "0"));
        requests.enable(request);

        assertThat(request.isStatusError()).isFalse();
        assertThat(store.get(ServerSettings.AREA).plugins().disabled()).containsExactly("audioscrobbler");
        assertThat(store.get(ServerSettings.AREA).plugins().enabled()).isEmpty();
        assertThat(plugins("0", "1").getFirst()).containsEntry("enabled", 0).containsEntry("active", 1);
    }

    @Test
    void anUnknownPluginOrValueIsRejected() {
        for (Map<String, Object> params : List.<Map<String, Object>>of(Map.of("_id", "none", "_enable", "1"),
                Map.of("_id", "demo", "_enable", "yes"), Map.of("_enable", "1"))) {
            Request request = request("pluginenable", params);
            requests.enable(request);
            assertThat(request.isStatusError()).as(params.toString()).isTrue();
        }
        assertThat(store.get(ServerSettings.AREA).plugins()).isEqualTo(ServerSettings.DEFAULTS.plugins());
    }

    // =================================================================================================================
    // pluginsettings
    // =================================================================================================================

    @Test
    @SuppressWarnings("unchecked")
    void theSchemaDescribesFieldsAndActionsInTheLanguageOfTheRequest() {
        Request request = request("pluginsettings", Map.of("_id", "audioscrobbler"));
        requests.schema(request);

        List<Map<String, Object>> areas = result(request, "areas");
        assertThat(areas).extracting(area -> area.get("scope")).containsExactly("server", "player");
        List<Map<String, Object>> server = (List<Map<String, Object>>) areas.get(0).get("fields");
        assertThat(server).extracting(field -> field.get("key")).containsExactly("enableScrobbling", "includeRadio",
                "ignoreGenres", "ignoreArtists", "ignoreAlbums", "ignoreTitles", "accounts");
        assertThat(server.getFirst()).containsEntry("type", "boolean")
                .containsEntry("label", "Submit (scrobble) all tracks played to Last.fm.");
        assertThat(server.get(3)).containsEntry("type", "list").containsEntry("items", Map.of("type", "string"));
        Map<String, Object> accounts = server.get(6);
        assertThat(accounts).containsEntry("type", "list").containsEntry("readonly", 1)
                .containsEntry("add", "addAccount").containsEntry("remove", "removeAccount");
        List<Map<String, Object>> accountFields = (List<Map<String, Object>>) ((Map<String, Object>) accounts.get("items")).get("fields");
        assertThat(accountFields).extracting(field -> field.get("key") + "=" + field.get("type"))
                .containsExactly("username=string", "passwordMd5=secret", "apiUrl=string");

        List<Map<String, Object>> player = (List<Map<String, Object>>) areas.get(1).get("fields");
        assertThat(player).singleElement().satisfies(field -> assertThat(field).containsEntry("key", "account")
                .containsEntry("type", "choice").containsEntry("choicesFrom", "accounts.username")
                .containsEntry("optional", 1));      // the queue is hidden

        List<Map<String, Object>> actions = result(request, "actions");
        assertThat(actions).extracting(action -> action.get("name")).containsExactly("addAccount", "removeAccount");
        List<Map<String, Object>> params = (List<Map<String, Object>>) actions.getFirst().get("params");
        assertThat(params).extracting(field -> field.get("key") + "=" + field.get("type"))
                .containsExactly("username=string", "password=password", "apiUrl=string");
        assertThat(params.getFirst()).containsEntry("required", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void getShowsWhetherASecretIsSetButNeverTheSecret() {
        store.update(AudioScrobblerSettings.AREA, s -> s.withAccounts(List.of(
                new Account("harald", Account.hashCleartextPassword("geheim"), Optional.empty()))));
        Request request = request("pluginsettings", Map.of("_id", "audioscrobbler"));
        requests.get(request);

        Map<String, Object> server = result(request, "server");
        assertThat(server).containsEntry("enableScrobbling", true);
        Map<String, Object> account = ((List<Map<String, Object>>) server.get("accounts")).getFirst();
        assertThat(account).containsEntry("username", "harald").containsEntry("passwordMd5", Map.of("set", 1));
        assertThat(server.toString()).doesNotContain(Account.hashCleartextPassword("geheim"));
        assertThat(request.getResult("player")).isNull();      // no player in the request
    }

    @Test
    void setChangesTheServerWideSettings() {
        Request request = request("pluginsettings", Map.of("_id", "audioscrobbler",
                "includeRadio", "1", "ignoreArtists", "ABBA, AC/DC", "ignoreTitles", "[\"Intro, Part 1\", Outro]"));
        requests.set(request);

        assertThat(request.getResult("ok")).isEqualTo(1);
        AudioScrobblerSettings now = store.get(AudioScrobblerSettings.AREA);
        assertThat(now.includeRadio()).isTrue();
        assertThat(now.ignoreArtists()).containsExactly("ABBA", "AC/DC");
        assertThat(now.ignoreTitles()).containsExactly("Intro, Part 1", "Outro");
    }

    @Test
    void setRefusesSecretsUnknownKeysAndWrongValuesAndChangesNothing() {
        Request request = request("pluginsettings", Map.of("_id", "audioscrobbler",
                "accounts", "[]", "nonsense", "1", "enableScrobbling", "maybe", "includeRadio", "1"));
        requests.set(request);

        assertThat(request.getResult("ok")).isNull();
        Map<String, String> errors = result(request, "field_errors");
        assertThat(errors).containsOnlyKeys("accounts", "nonsense", "enableScrobbling");
        assertThat(store.get(AudioScrobblerSettings.AREA)).isEqualTo(AudioScrobblerSettings.DEFAULTS);
    }

    @Test
    void settingsOfAPluginNotLoadedAreRefused() {
        Request request = request("pluginsettings", Map.of("_id", "none"));
        requests.get(request);
        assertThat(request.isStatusError()).isTrue();
    }

    // =================================================================================================================
    // actions
    // =================================================================================================================

    @Test
    void addAccountChecksThePasswordAndStoresOnlyItsHash() throws Exception {
        Request request = runAction("addAccount", Map.of("username", "harald", "password", "geheim", "apiUrl", apiUrl()));

        assertThat(request.getResult("ok")).isEqualTo(1);
        assertThat(request.getResult("message")).isEqualTo("Successfully verified Last.fm username and password.");
        assertThat(store.get(AudioScrobblerSettings.AREA).accounts()).singleElement().satisfies(account -> {
            assertThat(account.username()).isEqualTo("harald");
            assertThat(account.passwordMd5()).isEqualTo(Account.hashCleartextPassword("geheim"));
        });
        assertThat(handshakes).singleElement().satisfies(query -> assertThat(query).contains("u=harald")
                .doesNotContain("geheim"));
        // masked wherever the request shows up: echo, CLI answer, notifications
        assertThat(request.getParams()).containsEntry("password", Request.MASK);
        assertThat(request.getRequestLine()).contains("password:" + Request.MASK).doesNotContain("password:geheim");
        assertThat(String.join(" ", request.renderAsArray())).doesNotContain("geheim");
    }

    @Test
    void aWrongPasswordIsShownAtItsFieldAndNothingIsStored() throws Exception {
        handshakeAnswer.set("BADAUTH\n");
        Request request = runAction("addAccount", Map.of("username", "harald", "password", "falsch", "apiUrl", apiUrl()));

        assertThat(request.getResult("ok")).isNull();
        assertThat(request.getResult("error")).isEqualTo("Invalid Last.fm username or password.");
        assertThat(PluginRequestsTest.<Map<String, String>>result(request, "field_errors")).isEqualTo(Map.of("password", "Invalid Last.fm username or password."));
        assertThat(store.get(AudioScrobblerSettings.AREA).accounts()).isEmpty();
    }

    @Test
    void aServiceThatCannotBeReachedIsAnErrorWithItsReason() throws Exception {
        String unreachable = apiUrl();
        lastFm.stop(0);
        Request request = runAction("addAccount", Map.of("username", "harald", "password", "geheim", "apiUrl", unreachable));

        assertThat((String) request.getResult("error")).startsWith("There was an error verifying your account with Last.fm.");
        assertThat(store.get(AudioScrobblerSettings.AREA).accounts()).isEmpty();
    }

    @Test
    void missingParametersAreErrorsPerFieldWithoutAskingLastFm() throws Exception {
        Request request = runAction("addAccount", Map.of("username", " "));

        assertThat(PluginRequestsTest.<Map<String, String>>result(request, "field_errors")).containsOnlyKeys("username", "password");
        assertThat(handshakes).isEmpty();
    }

    @Test
    void removeAccountRemovesItByName() throws Exception {
        store.update(AudioScrobblerSettings.AREA, s -> s.withAccounts(List.of(
                new Account("harald", Account.hashCleartextPassword("a"), Optional.empty()),
                new Account("other", Account.hashCleartextPassword("b"), Optional.empty()))));

        Request request = runAction("removeAccount", Map.of("username", "harald"));

        assertThat(request.getResult("ok")).isEqualTo(1);
        assertThat(store.get(AudioScrobblerSettings.AREA).accounts()).extracting(Account::username).containsExactly("other");
    }

    @Test
    void pluginQueriesRegisterAsReadOnlySubscribableDispatchCommands() {
        PluginDescriptor monitorDesc = new PluginDescriptor("demo", "PLUGIN_DEMO", "PLUGIN_DEMO_DESC", "1.0",
                Optional.empty(), List.of(), true);
        PluginQuery query = new PluginQuery("demo", "snapshot", true,
                params -> Map.of("ok", 1, "history", "1".equals(params.get("history")) ? List.of(1, 2) : List.of()));
        Plugins withQuery = TestPlugins.of(List.of(monitorDesc), List.of(), List.of(query), store);

        PluginRequests queryRequests = new PluginRequests(withQuery, TestPlugins.menus(withQuery, List.of()),
                TestTexts.TRANSLATIONS, store, null, new SettingsValues(VALIDATOR),
                new SettingsSchemaJson(TestTexts.TRANSLATIONS), lifecycle);
        AtomicReference<java.util.function.Consumer<Request>> registeredHandler = new AtomicReference<>();
        AtomicReference<Integer> registeredIsQuery = new AtomicReference<>();
        AtomicReference<Boolean> registeredSubscribable = new AtomicReference<>();
        queryRequests.register((terms, needsClient, isQuery, hasTaggedParams, subscribable, handler) -> {
            if (terms.equals(List.of("demo", "snapshot"))) {
                registeredIsQuery.set(isQuery);
                registeredSubscribable.set(subscribable);
                registeredHandler.set(handler);
            }
            return null;
        });

        assertThat(registeredIsQuery.get()).isEqualTo(1);
        assertThat(registeredSubscribable.get()).isTrue();
        assertThat(registeredHandler.get()).isNotNull();

        Request req = new Request(null, Operation.of("demo", "snapshot", null, true),
                new java.util.LinkedHashMap<>(Map.of("history", "1")));
        registeredHandler.get().accept(req);
        assertThat(req.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(req.getResult("ok")).isEqualTo(1);
        assertThat(req.getResult("history")).isEqualTo(List.of(1, 2));
    }
}
