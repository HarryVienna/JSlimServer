package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.ScanType;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Feature;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsForm;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Option;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The settings of the server, the library and a player as the settings pages offer them: which fields of
 * {@link ServerSettings}, {@link LibrarySettings}, {@link PlayerSettings} and {@link AlarmSettings} a user sees, with
 * the options and limits a page offers. What a player has follows its {@link DeviceProfile} (Perl: the
 * prefs($client) of Slim::Web::Settings::Player::Basic, Audio, Display and the has… subs of the players); what a
 * setting of the menus offers comes from {@link PlayerSettingsMenu} — the same options as on the player's display
 * and in Jive.
 * <p>
 * The pages are the records within the settings ({@code library}, {@code audio} …), in the order of the record; the
 * texts are the {@code @Label}/{@code @Help} of the records. The LMS names (pref, playerpref) are control's alone.
 */
@Component
public class SettingsForms {

    /**
     * Fields of the server the pages do not offer: the CLI port (no page had it), the
     * plugins switched on and off (the plugins tab), the genres of Random Mix (the Random Mix page). The id of the
     * server is hidden in its record.
     */
    private static final Set<String> SERVER_ELSEWHERE = Set.of("cli", "plugins", "randomMix.excludedGenres");

    private static final Predicate<Player> ALWAYS = player -> true;

    /** Perl: Display, Menu validFor — !NoDisplay */
    private static final Predicate<Player> DISPLAY = player -> player.profile().display() != DeviceProfile.Display.NONE;

    /** Perl: $client->display->isa('Slim::Display::Graphics') */
    private static final Predicate<Player> GRAPHIC = player -> player.profile().display().graphic();

    private static final Predicate<Player> TEXT = player -> player.profile().display() == DeviceProfile.Display.TEXT;

    /** Perl: the bit rates of Slim::Web::Settings::Player::Audio, as the WebUI offered them */
    private static final List<Integer> BITRATES = List.of(64, 96, 128, 160, 192, 224, 256, 320);

    private final PlayerSettingsService playerSettings;
    private final PlayerSettingsMenu menu;
    private final MenuTexts menuTexts;
    private final Translations translations;

    /**
     * The fields of a player the pages offer and when a player has them; a field not listed is not offered: what the
     * player remembers (hidden in the record), what other pages and menus change (presets, the home menu, the nodes of
     * My Music, the remote, the lists of fonts, modes and title formats), and what no page had (pitch, the buffer
     * threshold, the formats of the clock screensaver).
     */
    private final Map<String, Predicate<Player>> playerFields = new LinkedHashMap<>();

    public SettingsForms(PlayerSettingsService playerSettings, PlayerSettingsMenu menu, MenuTexts menuTexts,
                         Translations translations) {
        this.playerSettings = playerSettings;
        this.menu = menu;
        this.menuTexts = menuTexts;
        this.translations = translations;
        // Perl: Basic prefs — playername, playtrackalbum; defeatDestructiveTouchToPlay as the Jive menu has it
        offer("name", ALWAYS);
        offer("browse.playWholeAlbum", ALWAYS);
        offer("browse.touchToPlay", ALWAYS);
        // Perl: Audio prefs
        offer("power.onResume", ALWAYS);
        offer("streaming.maxBitrate", ALWAYS);
        offer("audio.fadeIn", ALWAYS);
        offer("hardware.powerOffDac", feature(Feature.POWER_CONTROL));
        offer("hardware.disableDac", feature(Feature.DISABLE_DAC));
        offer("audio.transition", feature(Feature.TRANSITIONS));
        offer("audio.transitionDuration", feature(Feature.TRANSITIONS));
        offer("audio.smartTransition", feature(Feature.TRANSITIONS));
        offer("audio.digitalVolumeControl", feature(Feature.DIGITAL_OUT));
        offer("audio.preampAttenuation", feature(Feature.PRE_AMP));
        offer("hardware.digitalOutput", feature(Feature.AESBEU));
        offer("hardware.clockSource", feature(Feature.EXTERNAL_CLOCK));
        offer("hardware.fxLoopSource", feature(Feature.EFFECTS_LOOP));
        offer("hardware.fxLoopClock", feature(Feature.EFFECTS_LOOP));
        offer("hardware.polarityInversion", feature(Feature.POLARITY_INVERSION));
        offer("hardware.wordClockOutput", feature(Feature.DIGITAL_IN));
        offer("hardware.rolloffSlow", feature(Feature.ROLLOFF));
        offer("audio.replayGain", feature(Feature.REPLAY_GAIN));
        offer("audio.remoteReplayGain", feature(Feature.REPLAY_GAIN));
        offer("hardware.analogOut", feature(Feature.HEAD_SUB_OUT));
        offer("audio.bass", player -> menu.has(player, PlayerSetting.BASS));
        offer("audio.treble", player -> menu.has(player, PlayerSetting.TREBLE));
        offer("audio.stereoXl", player -> menu.has(player, PlayerSetting.STEREO_XL));
        // Perl: can('setLineIn') and the LineIn plugin, which is part of the core here
        offer("hardware.lineInLevel", feature(Feature.LINE_IN));
        offer("hardware.lineInAlwaysOn", feature(Feature.LINE_IN));
        offer("audio.outputChannels", feature(Feature.OUTPUT_CHANNELS));
        offer("audio.balance", feature(Feature.BALANCE));
        // Perl: Basic prefs with a display — the title format, the display mode, the screensavers; the visualizer
        offer("display.titleFormats.current", DISPLAY);
        offer("display.playing.current", DISPLAY);
        offer("display.visualizer.current", player -> menu.has(player, PlayerSetting.VISUALIZER));
        offer("screenSavers.playing", DISPLAY);
        offer("screenSavers.stopped", DISPLAY);
        offer("screenSavers.off", DISPLAY);
        offer("screenSavers.alarm", DISPLAY);
        offer("screenSavers.timeout", DISPLAY);
        // Perl: Display prefs (validFor: a display)
        offer("display.brightness.powerOn", DISPLAY);
        offer("display.brightness.powerOff", DISPLAY);
        offer("display.brightness.idle", DISPLAY);
        offer("display.brightness.minAuto", player -> menu.has(player, PlayerSetting.MIN_AUTO_BRIGHTNESS));
        offer("display.brightness.autoSensitivity",
                player -> menu.has(player, PlayerSetting.AUTO_BRIGHTNESS_SENSITIVITY));
        offer("display.scrolling.mode", DISPLAY);
        offer("display.scrolling.pause", DISPLAY);
        offer("display.scrolling.pauseDouble", DISPLAY);
        offer("display.scrolling.rate", DISPLAY);
        offer("display.scrolling.rateDouble", DISPLAY);
        offer("display.scrolling.pixels", GRAPHIC);
        offer("display.scrolling.pixelsDouble", GRAPHIC);
        offer("display.alwaysShowCount", DISPLAY);
        offer("display.fonts.activeCurrent", GRAPHIC);
        offer("display.fonts.idleCurrent", GRAPHIC);
        offer("display.text.doubleSize", TEXT);
        offer("display.text.offDoubleSize", TEXT);
        offer("display.text.largeFont", TEXT);
    }

    private void offer(String path, Predicate<Player> has) {
        if (SettingsSchema.of(PlayerSettings.class).field(path).isEmpty())
            throw new IllegalStateException("PlayerSettings has no field " + path);
        playerFields.put(path, has);
    }

    private static Predicate<Player> feature(Feature feature) {
        return player -> player.profile().has(feature);
    }

    // =================================================================================================================
    // the server
    // =================================================================================================================

    /** The settings of the server as its pages offer them; the texts in the current language (the request's) */
    public SettingsForm<ServerSettings> server() {
        SettingsSchema schema = SettingsSchema.of(ServerSettings.class)
                .filtered((path, field) -> !field.hidden() && !SERVER_ELSEWHERE.contains(path))
                // Perl: Slim::Utils::Strings languageOptions — each language by its own name
                .refined("text.language", options(languages()))
                .refined("text.longDate", options(formats(DateFormats.LONG_DATE_FORMATS)))
                .refined("text.shortDate", options(formats(DateFormats.SHORT_DATE_FORMATS)))
                .refined("text.time", options(formats(DateFormats.TIME_FORMATS)));
        return new SettingsForm<>(ServerSettings.AREA, "SETTINGS_SERVER", Optional.empty(), schema);
    }

    /** The settings of the library as its pages offer them; the texts in the current language (the request's) */
    public SettingsForm<LibrarySettings> library() {
        SettingsSchema schema = SettingsSchema.of(LibrarySettings.class)
                .filtered((path, field) -> !field.hidden())
                .refined("browse.rolesInArtists", options(LibrarySettings.Browse.OPTIONAL_ARTIST_ROLES.stream()
                        .sorted(Comparator.comparing(ContributorRole::ordinal))
                        .map(role -> Option.token(role.name(), role.name())).toList()))
                .refined("browse.filterAlbumsByGenre", options(switchOptions("SETTINGS_FILTER", "SETTINGS_NO_FILTER")))
                .refined("browse.filterAlbumsByRole", options(switchOptions("SETTINGS_FILTER", "SETTINGS_NO_FILTER")))
                // the names the scanner's menus give the kinds of scan
                .refined("rescan.type", options(List.of(ScanType.values()).stream()
                        .map(type -> Option.token(type.name(), type.nameToken())).toList()));
        return new SettingsForm<>(LibrarySettings.AREA, "SETTINGS_LIBRARY_AREA", Optional.empty(), schema);
    }

    /** Perl: languageOptions — each language by its own name, with its code as the WebUI showed it */
    private List<Option> languages() {
        return translations.languageNames().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(Language::code)))
                .map(entry -> Option.literal(entry.getKey().code(), entry.getValue() + " (" + entry.getKey().code() + ")"))
                .toList();
    }

    private static List<Option> formats(List<DateFormats.FormatChoice> formats) {
        return formats.stream().map(format -> Option.literal(format.format(), format.shown())).toList();
    }

    /** a switch as a choice of two: on first */
    private static List<Option> switchOptions(String on, String off) {
        return List.of(Option.token("true", on), Option.token("false", off));
    }

    private static UnaryOperator<FieldSchema> options(List<Option> options) {
        return field -> field.withOptions(options);
    }

    // =================================================================================================================
    // a player
    // =================================================================================================================

    /**
     * The settings of the player as its pages offer them: only those its device has, the tone controls within the
     * range of its mixer, the choices its display and the server offer; the texts in the current language
     */
    public SettingsForm<PlayerSettings> player(Player player) {
        SettingsSchema schema = SettingsSchema.of(PlayerSettings.class).filtered((path, field) -> offered(path, field, player));
        // the tone controls within the range of the device's mixer (Perl: the mixer of the player class)
        schema = refine(schema, "audio.bass", ranged(player, PlayerSetting.BASS));
        schema = refine(schema, "audio.treble", ranged(player, PlayerSetting.TREBLE));
        schema = refine(schema, "audio.stereoXl", chosen(player, PlayerSetting.STEREO_XL));
        // the choices of the menus: the same names as on the player's display and in Jive
        schema = refine(schema, "display.titleFormats.current", chosen(player, PlayerSetting.TITLE_FORMAT));
        schema = refine(schema, "display.playing.current", chosen(player, PlayerSetting.PLAYING_DISPLAY)
                .andThen(labeled("SETTINGS_PLAYING_DISPLAY"))::apply);
        schema = refine(schema, "display.visualizer.current", chosen(player, PlayerSetting.VISUALIZER)
                .andThen(labeled("SETTINGS_VISUALIZER"))::apply);
        schema = refine(schema, "display.fonts.activeCurrent", chosen(player, PlayerSetting.TEXT_SIZE));
        schema = refine(schema, "display.fonts.idleCurrent", chosen(player, PlayerSetting.TEXT_SIZE_OFF));
        schema = refine(schema, "display.brightness.powerOn", chosen(player, PlayerSetting.BRIGHTNESS_POWER_ON));
        schema = refine(schema, "display.brightness.powerOff", chosen(player, PlayerSetting.BRIGHTNESS_POWER_OFF));
        schema = refine(schema, "display.brightness.idle", chosen(player, PlayerSetting.BRIGHTNESS_IDLE));
        for (PlayerSetting saver : List.of(PlayerSetting.SAVER_PLAYING, PlayerSetting.SAVER_STOPPED,
                PlayerSetting.SAVER_OFF, PlayerSetting.SAVER_ALARM)) {
            schema = refine(schema, "screenSavers." + saverField(saver), chosen(player, saver));
        }
        // what the pages showed as a choice of two or with a name for "none"
        schema = refine(schema, "audio.digitalVolumeControl",
                options(switchOptions("SETTINGS_VOLUME_ADJUSTABLE", "SETTINGS_VOLUME_FIXED")));
        schema = refine(schema, "hardware.polarityInversion", options(List.of(
                Option.token("false", "SETTINGS_POLARITY_NORMAL"), Option.token("true", "SETTINGS_POLARITY_INVERTED"))));
        schema = refine(schema, "hardware.rolloffSlow", options(List.of(
                Option.token("false", "SETTINGS_ROLLOFF_FAST"), Option.token("true", "SETTINGS_ROLLOFF_SLOW"))));
        schema = refine(schema, "display.scrolling.mode", options(List.of(Option.token("0", "SETTINGS_SCROLL_STANDARD"),
                Option.token("1", "SETTINGS_SCROLL_ONCE"), Option.token("2", "SETTINGS_SCROLL_NONE"))));
        schema = refine(schema, "browse.playWholeAlbum", options(List.of(Option.token("", "SETTINGS_AS_SERVER"),
                Option.token("true", "SETTINGS_YES"), Option.token("false", "SETTINGS_NO"))));
        schema = refine(schema, "browse.touchToPlay", withNone("SETTINGS_AS_SERVER"));
        schema = refine(schema, "hardware.analogOut", withNone("SETTINGS_NOT_SET"));
        List<Option> bitrates = new ArrayList<>(List.of(Option.token("", "SETTINGS_NO_LIMIT")));
        BITRATES.forEach(kbps -> bitrates.add(Option.literal(String.valueOf(kbps), kbps + " kbps")));
        schema = refine(schema, "streaming.maxBitrate", options(bitrates));
        return new SettingsForm<>(PlayerSettings.AREA, "SETTINGS_PLAYER", Optional.of("SETTINGS_PLAYER_DESC"), schema);
    }

    // =================================================================================================================
    // the alarms of a player
    // =================================================================================================================

    /**
     * The settings of all alarms of the player (Perl: Slim::Web::Settings::Player::Alarm prefs): the default volume
     * only where the player's volume can be set, as in the alarm menus (Bug 9226); the alarms themselves are changed
     * by their commands
     */
    public SettingsForm<AlarmSettings> alarms(Player player) {
        boolean volume = AlarmSettings.volumeOffered(playerSettings.get(PlayerSettings.AREA, player.id()));
        SettingsSchema schema = SettingsSchema.of(AlarmSettings.class)
                .filtered((path, field) -> !field.hidden() && (volume || !path.equals("defaultVolume")));
        return new SettingsForm<>(AlarmSettings.AREA, "SETTINGS_ALARMS", Optional.empty(), schema);
    }

    /** a field the player has; a record within when one of its fields is offered */
    private boolean offered(String path, FieldSchema field, Player player) {
        if (field.type() instanceof FieldType.Group)
            return playerFields.keySet().stream().anyMatch(offered -> offered.startsWith(path + "."));
        Predicate<Player> has = playerFields.get(path);
        return has != null && has.test(player);
    }

    private static SettingsSchema refine(SettingsSchema schema, String path, UnaryOperator<FieldSchema> change) {
        return schema.field(path).isPresent() ? schema.refined(path, change) : schema;
    }

    /** the range of a slider of the menus (bass and treble: the range of the device's mixer) */
    private UnaryOperator<FieldSchema> ranged(Player player, PlayerSetting setting) {
        return field -> menu.control(player, setting) instanceof SettingControl.Range range
                ? field.withType(new FieldType.Number(true, Optional.of(BigDecimal.valueOf(range.min())),
                Optional.of(BigDecimal.valueOf(range.max()))))
                : field;
    }

    /** the options of a choice of the menus with their values, by their names on the display */
    private UnaryOperator<FieldSchema> chosen(Player player, PlayerSetting setting) {
        return field -> {
            if (!(menu.control(player, setting) instanceof SettingControl.Choice choice)) return field;
            List<Option> options = new ArrayList<>();
            for (SettingControl.Option option : choice.options()) {
                options.add(Option.literal(option.value(), menuTexts.render(option.text(), TextForm.FULL)));
            }
            return field.withOptions(options);
        };
    }

    private static UnaryOperator<FieldSchema> labeled(String token) {
        return field -> field.withLabel(Optional.of(token));
    }

    /** the constants of an optional enum with a name for "none" first */
    /** what no value means on the page, where the record does not say it ({@code NoneLabel}) */
    private static UnaryOperator<FieldSchema> withNone(String none) {
        return field -> field.withNone(Optional.of(none));
    }

    private static String saverField(PlayerSetting saver) {
        return switch (saver) {
            case SAVER_PLAYING -> "playing";
            case SAVER_STOPPED -> "stopped";
            case SAVER_OFF -> "off";
            default -> "alarm";
        };
    }
}
