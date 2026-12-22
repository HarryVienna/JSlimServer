package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.menu.settings.SaverChoices;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingsForms;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@code settings schema|get|set}: the settings of the server and of a player as their pages offer them, in the
 * wire form of pluginsettings; a change goes through the store and is reported like one of pref, an error stays at its
 * field and changes nothing.
 */
class SettingsRequestsTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    @TempDir
    Path prefs;

    private final List<Object> events = new ArrayList<>();
    private final PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
    private SettingsStore store;
    private SettingsRequests requests;
    private Player boom;
    private final AtomicReference<PlayerSettings> playerNow = new AtomicReference<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        store = new SettingsStore(prefs, VALIDATOR, events::add);
        PlayerSettingsMenu menu = new PlayerSettingsMenu(playerSettings, null, store, mock(SaverChoices.class),
                TestTexts.MENU_TEXTS, mock(MenuFeeds.class));
        SettingsForms forms = new SettingsForms(playerSettings, menu, TestTexts.MENU_TEXTS,
                TestTexts.TRANSLATIONS);
        requests = new SettingsRequests(forms, store, playerSettings, new SettingsValues(VALIDATOR),
                new SettingsSchemaJson(TestTexts.TRANSLATIONS), TestTexts.TRANSLATIONS);

        DeviceProfile profile = DeviceProfiles.of(10, 100, ID, "");
        boom = mock(Player.class);
        when(boom.id()).thenReturn(ID);
        when(boom.profile()).thenReturn(profile);
        playerNow.set(PlayerSettings.defaults(profile));
        when(playerSettings.get(PlayerSettings.AREA, ID)).thenAnswer(invocation -> playerNow.get());
        when(playerSettings.tryUpdate(eq(PlayerSettings.AREA), eq(ID), any())).thenAnswer(tryUpdateOf(playerNow));
    }

    /** The service in the test: the change on the settings held, kept if it is valid */
    @SuppressWarnings("unchecked")
    private static <T> Answer<SettingsValues.Outcome<T>> tryUpdateOf(AtomicReference<T> now) {
        return invocation -> {
            SettingsValues.Outcome<T> outcome =
                    ((Function<T, SettingsValues.Outcome<T>>) invocation.getArgument(2)).apply(now.get());
            if (outcome instanceof SettingsValues.Outcome.Valid<T>(T after)) now.set(after);
            return outcome;
        };
    }

    private static Request request(Player player, Map<String, Object> params) {
        return new Request(player, Operation.of("settings", false), new HashMap<>(params));
    }

    @SuppressWarnings("unchecked")
    private static <T> T result(Request request, String key) {
        return (T) request.getResult(key);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSchemaOfTheServer_hasItsPagesWithLabelsAndChoices_butNoHiddenField() {
        Request request = request(null, Map.of("_area", "server"));
        requests.schema(request);

        assertThat(request.getResult("id")).isEqualTo("server");
        assertThat(request.getResult("scope")).isEqualTo("server");
        assertThat(request.getResult("title")).isEqualTo("Server");
        List<Map<String, Object>> fields = result(request, "fields");
        assertThat(fields).extracting(f -> f.get("key"))
                .containsExactly("identity", "queue", "streaming", "text", "randomMix");
        Map<String, Object> identity = fields.getFirst();
        assertThat((List<Map<String, Object>>) identity.get("fields")).extracting(f -> f.get("key"))
                .containsExactly("name");
        Map<String, Object> streaming = fields.get(2);
        Map<String, Object> buffer = ((List<Map<String, Object>>) streaming.get("fields")).getFirst();
        assertThat(buffer).containsEntry("type", "duration").containsEntry("min", BigDecimal.valueOf(3))
                .containsEntry("max", BigDecimal.valueOf(30));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSchemaOfTheLibrary_isAnAreaOfItsOwn() {
        Request request = request(null, Map.of("_area", "library"));
        requests.schema(request);

        assertThat(request.getResult("id")).isEqualTo("library");
        assertThat(request.getResult("scope")).isEqualTo("server");
        assertThat(request.getResult("title")).isEqualTo("Library");
        List<Map<String, Object>> fields = result(request, "fields");
        assertThat(fields).extracting(f -> f.get("key")).containsExactly("library", "rescan", "browse");
        Map<String, Object> library = fields.getFirst();
        assertThat(library).containsEntry("type", "record").containsEntry("label", "Media library & scanner");
        Map<String, Object> folders = ((List<Map<String, Object>>) library.get("fields")).getFirst();
        assertThat(folders).containsEntry("key", "folders").containsEntry("label", "Music folders")
                .containsEntry("type", "list");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getShowsTheValuesOfTheForm_only() {
        Request request = request(null, Map.of("_area", "server"));
        requests.get(request);

        Map<String, Object> values = result(request, "values");
        assertThat(values).containsKeys("identity", "text").doesNotContainKeys("library", "cli", "plugins");
        assertThat((Map<String, Object>) values.get("identity")).doesNotContainKey("uuid");
        assertThat((Map<String, Object>) values.get("randomMix")).doesNotContainKey("excludedGenres")
                .containsEntry("newTracks", 10);
        assertThat((Map<String, Object>) values.get("streaming")).containsEntry("buffer", "PT3S");
    }

    @Test
    void setChangesTheServer_andReportsItLikePref() {
        Request request = request(null, Map.of("_area", "server", "identity.name", "Wohnzimmer",
                "streaming.buffer", "PT5S"));
        requests.set(request);

        assertThat(request.getResult("ok")).isEqualTo(1);
        ServerSettings now = store.get(ServerSettings.AREA);
        assertThat(now.identity().name()).contains("Wohnzimmer");
        assertThat(now.streaming().buffer()).hasSeconds(5);
        assertThat(events).hasSize(1).first().isInstanceOfSatisfying(SettingsChanged.Global.class, change -> {
            assertThat(change.area()).isEqualTo(ServerSettings.AREA);
            assertThat(((ServerSettings) change.after()).streaming().buffer()).hasSeconds(5);
        });
    }

    @Test
    void setChangesTheLibrary() {
        Request request = request(null, Map.of("_area", "library", "library.groupDiscs", "0"));
        requests.set(request);

        assertThat(request.getResult("ok")).isEqualTo(1);
        assertThat(store.get(LibrarySettings.AREA).library().groupDiscs()).isFalse();
        assertThat(events).hasSize(1).first().isInstanceOfSatisfying(SettingsChanged.Global.class,
                change -> assertThat(change.area()).isEqualTo(LibrarySettings.AREA));
    }

    @Test
    void aWrongValue_isAnErrorAtItsField_inTheLanguageOfTheRequest_andChangesNothing() {
        Request request = request(null, Map.of("_area", "server",
                "queue.maxLength", "5", "randomMix.newTracks", "500", "text.language", "XX",
                "identity.uuid", "0f0f0f0f-0000-0000-0000-000000000000"));
        requests.set(request);

        assertThat(request.getResult("ok")).isNull();
        Map<String, String> errors = result(request, "field_errors");
        assertThat(errors).containsEntry("queue.maxLength", "At least 10")
                .containsEntry("randomMix.newTracks", "At most 100")
                .containsEntry("text.language", "Not one of the possible values")
                .containsEntry("identity.uuid", "Unknown setting");
        assertThat(store.get(ServerSettings.AREA)).isEqualTo(ServerSettings.DEFAULTS);
        assertThat(events).isEmpty();

        // a rule of the record: at its field, nothing stored
        Request relative = request(null, Map.of("_area", "library", "library.folders", "[\"Music\"]"));
        requests.set(relative);
        assertThat(SettingsRequestsTest.<Map<String, String>>result(relative, "field_errors"))
                .containsEntry("library.folders", "A music folder must be an absolute path");
        assertThat(store.get(LibrarySettings.AREA)).isEqualTo(LibrarySettings.DEFAULTS);
        assertThat(events).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void thePlayer_hasTheFieldsAndRangesOfItsDevice_andAChangeGoesThroughItsMailbox() {
        Request schema = request(boom, Map.of("_area", "player"));
        requests.schema(schema);
        assertThat(schema.getResult("scope")).isEqualTo("player");
        assertThat(schema.getResult("title")).isEqualTo("General");
        List<Map<String, Object>> fields = result(schema, "fields");
        assertThat(fields).extracting(f -> f.get("key")).contains("name", "audio", "hardware", "display")
                .doesNotContain("playback", "presets", "remote", "homeMenu");

        PlayerSettings before = playerNow.get();
        Request tooLoud = request(boom, Map.of("_area", "player", "audio.bass", "30"));
        requests.set(tooLoud);
        assertThat(SettingsRequestsTest.<Map<String, String>>result(tooLoud, "field_errors"))
                .containsEntry("audio.bass", "At most 23");
        assertThat(playerNow.get()).isEqualTo(before);

        Request bass = request(boom, Map.of("_area", "player", "audio.bass", "-5", "browse.playWholeAlbum", "0"));
        requests.set(bass);
        assertThat(bass.getResult("ok")).isEqualTo(1);
        assertThat(playerNow.get().audio().bass()).isEqualTo(-5);
        assertThat(playerNow.get().browse().playWholeAlbum()).contains(false);

        Request values = request(boom, Map.of("_area", "player"));
        requests.get(values);
        Map<String, Object> got = result(values, "values");
        assertThat((Map<String, Object>) got.get("audio")).containsEntry("bass", -5).doesNotContainKey("volume");
        assertThat(got).doesNotContainKeys("playback", "presets");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theAlarmsOfThePlayer_inMinutes_andAChangeGoesThroughItsMailbox() {
        AtomicReference<AlarmSettings> alarmsNow = new AtomicReference<>(AlarmSettings.DEFAULTS);
        when(playerSettings.get(AlarmSettings.AREA, ID)).thenAnswer(invocation -> alarmsNow.get());
        when(playerSettings.tryUpdate(eq(AlarmSettings.AREA), eq(ID), any())).thenAnswer(tryUpdateOf(alarmsNow));

        Request schema = request(boom, Map.of("_area", "alarms"));
        requests.schema(schema);
        assertThat(schema.getResult("scope")).isEqualTo("player");
        assertThat(schema.getResult("title")).isEqualTo("Settings for all alarms");
        List<Map<String, Object>> fields = result(schema, "fields");
        assertThat(fields).extracting(f -> f.get("key"))
                .containsExactly("enabled", "snooze", "timeout", "defaultVolume", "fadeIn");
        assertThat(fields.get(2)).containsEntry("type", "duration").containsEntry("unit", "minutes")
                .containsEntry("min", BigDecimal.ONE).containsEntry("optional", 1).containsEntry("none", "never");

        Request tooShort = request(boom, Map.of("_area", "alarms", "snooze", "PT30S"));
        requests.set(tooShort);
        assertThat(SettingsRequestsTest.<Map<String, String>>result(tooShort, "field_errors"))
                .containsEntry("snooze", "At least 1");
        assertThat(alarmsNow.get()).isEqualTo(AlarmSettings.DEFAULTS);

        Request change = request(boom, Map.of("_area", "alarms", "snooze", "PT10M", "timeout", "", "fadeIn", "0"));
        requests.set(change);
        assertThat(change.getResult("ok")).isEqualTo(1);
        assertThat(alarmsNow.get()).isEqualTo(AlarmSettings.DEFAULTS.withSnooze(Duration.ofMinutes(10))
                .withTimeout(Optional.empty()).withFadeIn(false));

        Request values = request(boom, Map.of("_area", "alarms"));
        requests.get(values);
        assertThat(SettingsRequestsTest.<Map<String, Object>>result(values, "values"))
                .containsEntry("snooze", "PT10M").containsEntry("timeout", null).doesNotContainKey("alarms");
    }

    @Test
    void thePlayersSettingsWithoutAPlayer_orAnUnknownArea_areRefused() {
        Request noPlayer = request(null, Map.of("_area", "player"));
        requests.schema(noPlayer);
        assertThat(noPlayer.isStatusError()).isTrue();
        assertThat(noPlayer.getResult("fields")).isNull();

        Request unknown = request(null, Map.of("_area", "favorites"));
        requests.get(unknown);
        assertThat(unknown.isStatusError()).isTrue();
        assertThat(unknown.getResult("values")).isNull();
    }
}
