package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsForm;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Option;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.settings.SettingsTextsTest;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The settings pages of the server and a player: which fields a player has by its device, the ranges of its
 * mixer, the options of its display; what the server offers; hidden fields never (Perl: the prefs($client) of the
 * settings pages)
 */
class SettingsFormsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final SaverChoices saverChoices = mock(SaverChoices.class);
    private final SettingsStore store = mock(SettingsStore.class);
    private final PlayerSettingsMenu menu = new PlayerSettingsMenu(settings, null, store, saverChoices,
            TestTexts.MENU_TEXTS, mock(MenuFeeds.class));
    private final SettingsForms forms = new SettingsForms(settings, menu, TestTexts.MENU_TEXTS,
            TestTexts.TRANSLATIONS);

    private Player player(int deviceId, String capabilities) {
        DeviceProfile profile = DeviceProfiles.of(deviceId, 100, ID, capabilities);
        Player player = mock(Player.class);
        when(player.id()).thenReturn(ID);
        when(player.profile()).thenReturn(profile);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(profile));
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        return player;
    }

    /** the paths of the fields of a schema, the records within left out */
    private static List<String> paths(SettingsSchema schema) {
        List<String> paths = new ArrayList<>();
        collect(schema.fields(), "", paths);
        return paths;
    }

    private static void collect(List<FieldSchema> fields, String prefix, List<String> paths) {
        for (FieldSchema field : fields) {
            if (field.type() instanceof FieldType.Group group) collect(group.fields(), prefix + field.key() + ".", paths);
            else paths.add(prefix + field.key());
        }
    }

    private static FieldSchema field(SettingsForm<?> form, String path) {
        return form.schema().field(path).orElseThrow(() -> new AssertionError("no field " + path));
    }

    @Test
    void aBoom_hasItsToneLineAndLightSensor_withItsRanges_butNoTransporterHardware() {
        SettingsForm<PlayerSettings> boom = forms.player(player(10, ""));
        List<String> paths = paths(boom.schema());

        assertThat(paths).contains("audio.bass", "audio.treble", "audio.stereoXl", "hardware.analogOut",
                "hardware.lineInLevel", "display.brightness.minAuto", "display.fonts.activeCurrent",
                "screenSavers.playing", "audio.transition", "audio.replayGain");
        assertThat(paths).doesNotContain("hardware.clockSource", "hardware.fxLoopSource", "hardware.rolloffSlow",
                "hardware.digitalOutput", "audio.balance", "hardware.disableDac", "display.visualizer.current",
                "display.text.doubleSize");
        assertThat(field(boom, "audio.bass").type()).isEqualTo(new FieldType.Number(true,
                Optional.of(BigDecimal.valueOf(-23)), Optional.of(BigDecimal.valueOf(23))));
        assertThat(field(boom, "display.brightness.minAuto").type()).isEqualTo(new FieldType.Number(true,
                Optional.of(BigDecimal.ONE), Optional.of(BigDecimal.valueOf(5))));
        assertThat(field(boom, "audio.stereoXl").options()).extracting(Option::value).containsExactly("0", "1", "2", "3");
        // the constants of the enum, and what no value means on the page
        assertThat(((FieldType.Choice) field(boom, "hardware.analogOut").type()).values())
                .containsExactly("HEADPHONES", "SUB_OUT", "ALWAYS_ON", "ALWAYS_OFF");
        assertThat(field(boom, "hardware.analogOut").none()).contains("SETTINGS_NOT_SET");
    }

    @Test
    void theFonts_areShownByTheirNames_notTheNamesOfTheirFiles() {
        SettingsForm<PlayerSettings> boom = forms.player(player(10, ""));

        assertThat(field(boom, "display.fonts.activeCurrent").options()).extracting(Option::label)
                .containsExactly(Optional.of(new SettingsSchema.Text.Literal("Light Narrow")),
                        Optional.of(new SettingsSchema.Text.Literal("Standard Narrow")),
                        Optional.of(new SettingsSchema.Text.Literal("Full Narrow")));
        assertThat(field(boom, "display.fonts.activeCurrent").options()).extracting(Option::value)
                .containsExactly("0", "1", "2");
    }

    @Test
    void theBrightness_offersTheLevelsOfTheDisplay_andTheSavers_theirIds() {
        when(saverChoices.choices(any(), eq(PlayerSetting.SAVER_PLAYING))).thenReturn(List.of(
                new SaverChoices.Saver("SCREENSAVER.datetime", "SCREENSAVER_DATETIME"),
                new SaverChoices.Saver("nosaver", "SCREENSAVER_NONE")));

        SettingsForm<PlayerSettings> boom = forms.player(player(10, ""));

        // Perl: the Boom's levels 0–6, the brightest first; 6 follows the light sensor
        assertThat(field(boom, "display.brightness.powerOn").options()).extracting(Option::value)
                .containsExactly("6", "5", "4", "3", "2", "1", "0");
        assertThat(field(boom, "screenSavers.playing").options()).extracting(Option::value)
                .containsOnly("SCREENSAVER.datetime", "nosaver");
        assertThat(field(boom, "display.playing.current").label()).contains("SETTINGS_PLAYING_DISPLAY");
    }

    @Test
    void aTransporter_hasItsClockEffectsLoopAndVisualizer() {
        List<String> transporter = paths(forms.player(player(5, "")).schema());

        assertThat(transporter).contains("hardware.clockSource", "hardware.fxLoopSource", "hardware.fxLoopClock",
                "hardware.polarityInversion", "hardware.wordClockOutput", "hardware.digitalOutput",
                "hardware.powerOffDac", "display.visualizer.current", "audio.balance");
        assertThat(transporter).doesNotContain("audio.bass", "hardware.analogOut", "hardware.lineInLevel",
                "display.brightness.minAuto");
    }

    @Test
    void aSqueezelite_withoutADisplay_hasNoDisplaySettings_andWhatItsCapabilitiesSay() {
        SettingsForm<PlayerSettings> squeezelite = forms.player(player(12,
                "Model=squeezelite,ModelName=SqueezeLite,HasDigitalOut=1,ogg,flc,pcm,mp3"));
        List<String> paths = paths(squeezelite.schema());

        assertThat(paths).contains("name", "power.onResume", "audio.transition", "audio.digitalVolumeControl");
        assertThat(paths).doesNotContain("screenSavers.playing", "display.brightness.powerOn",
                "display.scrolling.mode", "display.titleFormats.current", "audio.bass", "hardware.clockSource");
        // a page without a field goes
        assertThat(squeezelite.schema().field("display")).isEmpty();
        assertThat(squeezelite.schema().field("screenSavers")).isEmpty();
    }

    @Test
    void aTextDisplay_hasTheTextSettings_butNoFontsOrPixels() {
        List<String> text = paths(forms.player(player(8, "")).schema());

        assertThat(text).contains("display.text.doubleSize", "display.text.offDoubleSize", "display.text.largeFont",
                "display.scrolling.rate");
        assertThat(text).doesNotContain("display.fonts.activeCurrent", "display.scrolling.pixels");
    }

    @Test
    void whatThePlayerRemembers_andWhatOtherPagesChange_isNeverOffered() {
        for (int device : List.of(2, 4, 5, 8, 10, 12)) {
            List<String> paths = paths(forms.player(player(device, "")).schema());
            assertThat(paths).as("device " + device).noneMatch(path -> path.startsWith("playback.")
                    || path.equals("audio.volume") || path.equals("power.on") || path.equals("audio.pitch")
                    || path.startsWith("presets") || path.startsWith("homeMenu") || path.startsWith("remote")
                    || path.equals("browse.hiddenMenuNodes") || path.equals("streaming.bufferThreshold")
                    || path.startsWith("screenSavers.clock") || path.equals("display.fonts.active")
                    || path.equals("display.playing.available") || path.equals("display.titleFormats.formats"));
        }
    }

    @Test
    void theServer_offersItsPagesWithTheirChoices_butNotWhatIsChangedElsewhere() {
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);

        SettingsForm<ServerSettings> server = forms.server();
        List<String> paths = paths(server.schema());

        assertThat(server.schema().fields()).extracting(FieldSchema::key)
                .containsExactly("identity", "queue", "streaming", "text", "randomMix");
        assertThat(paths).doesNotContain("identity.uuid", "cli.port", "plugins.enabled", "randomMix.excludedGenres");
        assertThat(field(server, "text.language").options()).extracting(Option::value).contains("DE", "EN", "FR");
        // each language by its own name (Perl: languageOptions), not the token
        assertThat(field(server, "text.language").options()).extracting(Option::label)
                .contains(Optional.of(new SettingsSchema.Text.Literal("Deutsch (DE)")),
                        Optional.of(new SettingsSchema.Text.Literal("English (EN)")),
                        Optional.of(new SettingsSchema.Text.Literal("Français (FR)")))
                .noneMatch(label -> label.toString().contains("LANGUAGE"));
        assertThat(field(server, "text.longDate").options()).hasSize(15);
    }

    @Test
    void theLibrary_offersItsPagesWithTheirChoices() {
        when(store.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);

        SettingsForm<LibrarySettings> library = forms.library();

        assertThat(library.schema().fields()).extracting(FieldSchema::key).containsExactly("library", "rescan",
                "browse");
        assertThat(field(library, "browse.rolesInArtists").options()).extracting(Option::value)
                .containsExactlyInAnyOrder("COMPOSER", "CONDUCTOR", "BAND");
        assertThat(field(library, "rescan.type").options()).extracting(Option::value)
                .containsExactly("CHANGES", "EVERYTHING", "PLAYLISTS");
    }

    @Test
    void everyFieldAndPageOfTheForms_hasALabel_andEveryTextHasGermanAndEnglish() throws IOException {
        Map<String, Set<String>> languages = SettingsTextsTest
                .languagesByToken();
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        List<SettingsForm<?>> all = new ArrayList<>(List.of(forms.server(), forms.library()));
        for (int device : List.of(2, 4, 5, 8, 10, 12)) all.add(forms.player(player(device, "")));
        all.add(forms.alarms(player(10, "")));
        Set<String> missing = new TreeSet<>();
        for (SettingsForm<?> form : all) {
            tokens(form.title(), languages, missing);
            form.help().ifPresent(help -> tokens(help, languages, missing));
            check(form.schema().fields(), languages, missing);
        }
        assertThat(missing).isEmpty();
    }

    private static void check(List<FieldSchema> fields, Map<String, Set<String>> languages,
                              Set<String> missing) {
        for (FieldSchema field : fields) {
            // a record within with a single field is shown as that field: it needs no heading of its own
            boolean single = field.type() instanceof FieldType.Group group && group.fields().size() == 1;
            if (field.label().isEmpty() && !single) missing.add("no label: " + field.key());
            field.label().ifPresent(label -> tokens(label, languages, missing));
            field.help().ifPresent(help -> tokens(help, languages, missing));
            field.none().ifPresent(none -> tokens(none, languages, missing));
            List<Option> options = new ArrayList<>(field.options());
            if (field.type() instanceof FieldType.Choice choice && options.isEmpty()) options.addAll(choice.options());
            for (Option option : options) {
                if (option.label().orElse(null) instanceof SettingsSchema.Text.Token token)
                    tokens(token.token(), languages, missing);
            }
            if (field.type() instanceof FieldType.Group group) check(group.fields(), languages, missing);
        }
    }

    private static void tokens(String token, Map<String, Set<String>> languages, Set<String> missing) {
        Set<String> of = languages.getOrDefault(token, Set.of());
        if (!of.contains("DE") || !of.contains("EN")) missing.add(token);
    }

    @Test
    void aValueTheFormDoesNotOffer_orOutsideItsRange_isAnErrorAtTheField() {
        SettingsForm<PlayerSettings> boom = forms.player(player(10, ""));
        SettingsValues values = new SettingsValues(Validation.buildDefaultValidatorFactory().getValidator());
        PlayerSettings current = PlayerSettings.defaults(DeviceProfiles.of(10, 100, ID, ""));

        Map<String, SettingsValues.Problem> errors = ((SettingsValues.Outcome.Invalid<PlayerSettings>) values.changed(
                boom.schema(), current, Map.of("audio.bass", "30", "hardware.clockSource", "INTERNAL",
                        "display.brightness.powerOn", "7", "audio.volume", "10"))).errors();

        assertThat(errors).containsOnlyKeys("audio.bass", "hardware.clockSource", "display.brightness.powerOn",
                "audio.volume");
        assertThat(errors.get("audio.bass").token()).isEqualTo("SETTINGS_ERROR_MAX");
        assertThat(errors.get("hardware.clockSource").token()).isEqualTo("SETTINGS_ERROR_UNKNOWN");
        assertThat(errors.get("display.brightness.powerOn").token()).isEqualTo("SETTINGS_ERROR_CHOICE");
        assertThat(errors.get("audio.volume").token()).isEqualTo("SETTINGS_ERROR_UNKNOWN");

        assertThat(values.changed(boom.schema(), current, Map.of("audio.bass", "-5", "browse.playWholeAlbum", "",
                "hardware.analogOut", "SUB_OUT"))).isInstanceOf(SettingsValues.Outcome.Valid.class);
    }

    @Test
    void theAlarms_inMinutes_withTheDefaultVolumeOnlyWhereTheVolumeCanBeSet_neverTheAlarmsThemselves() {
        Player boom = player(10, "");
        SettingsForm<AlarmSettings> adjustable = forms.alarms(boom);
        assertThat(paths(adjustable.schema())).containsExactly("enabled", "snooze", "timeout", "defaultVolume", "fadeIn");
        assertThat(field(adjustable, "snooze").type()).isEqualTo(new FieldType.DurationValue(Optional.of(BigDecimal.ONE),
                Optional.empty(), ChronoUnit.MINUTES));
        assertThat(field(adjustable, "timeout").optional()).isTrue();
        assertThat(field(adjustable, "timeout").none()).contains("SETTINGS_ALARMS_TIMEOUT_NEVER");

        // Bug 9226: a player set for a fixed volume
        PlayerSettings fixed = PlayerSettings.defaults(boom.profile());
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(fixed.withAudio(fixed.audio().withDigitalVolumeControl(false)));
        assertThat(paths(forms.alarms(boom).schema())).containsExactly("enabled", "snooze", "timeout", "fadeIn");

        // a client sends a duration; one under a minute is outside the limit, none for the timeout is "never"
        SettingsValues values = new SettingsValues(Validation.buildDefaultValidatorFactory().getValidator());
        assertThat(values.changed(adjustable.schema(), AlarmSettings.DEFAULTS, Map.of("snooze", "PT30S")))
                .isInstanceOf(SettingsValues.Outcome.Invalid.class);
        SettingsValues.Outcome<AlarmSettings> never = values.changed(adjustable.schema(), AlarmSettings.DEFAULTS,
                Map.of("snooze", "PT10M", "timeout", ""));
        assertThat(((SettingsValues.Outcome.Valid<AlarmSettings>) never).value())
                .isEqualTo(AlarmSettings.DEFAULTS.withSnooze(Duration.ofMinutes(10)).withTimeout(Optional.empty()));
        assertThat(values.changed(adjustable.schema(), AlarmSettings.DEFAULTS, Map.of("alarms", "[]")))
                .isInstanceOf(SettingsValues.Outcome.Invalid.class);
    }
}
