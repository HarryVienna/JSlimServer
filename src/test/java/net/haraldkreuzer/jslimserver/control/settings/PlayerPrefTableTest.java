package net.haraldkreuzer.jslimserver.control.settings;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.AnalogOut;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.PowerOnResume;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Preset;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Transition;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The LMS names of the player settings and state. */
class PlayerPrefTableTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    static final DeviceProfile BOOM = new DeviceProfile("boom", "boom", "Squeezebox Boom",
            DeviceProfile.CLIENT.formats(),
            DeviceProfile.CLIENT.maxSampleRate(), DeviceProfile.CLIENT.maxSampleSize(), DeviceProfile.CLIENT.features(),
            DeviceProfile.CLIENT.mixer().withBass(new DeviceProfile.Range(-23, 23))
                    .withTreble(new DeviceProfile.Range(-23, 23)).withXl(new DeviceProfile.Range(0, 3)),
            DeviceProfile.CLIENT.volumeCurve(), DeviceProfile.Display.BOOM, DeviceProfile.Home.BOOM);

    private static final PlayerSettings SETTINGS = PlayerSettings.defaults(DeviceProfile.CLIENT);

    @SuppressWarnings("unchecked")
    private static <T extends Record> Object read(String name, T settings) {
        return ((LmsPref<T>) PlayerPrefTable.named(name).orElseThrow()).read().apply(settings);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> T write(String name, T settings, Object value) {
        return ((LmsPref<T>) PlayerPrefTable.named(name).orElseThrow()).write().apply(settings, value);
    }

    @Test
    void theDefaultsAreValidAndFollowTheDevice() {
        assertThat(VALIDATOR.validate(SETTINGS)).isEmpty();

        PlayerSettings boom = PlayerSettings.defaults(BOOM);
        assertThat(boom.name()).isEqualTo("Squeezebox Boom");
        assertThat(boom.audio().bass()).isZero();
        assertThat(boom.audio().treble()).isZero();
        assertThat(boom.audio().stereoXl()).isZero();
        assertThat(SETTINGS.audio().bass()).isEqualTo(50);
        assertThat(SETTINGS.name()).isEqualTo("Squeezebox");
        assertThat(SETTINGS.audio().volume()).isEqualTo(20);
        assertThat(SETTINGS.power().on()).isTrue();
    }

    @Test
    void everyPrefWritesBackWhatItReads() {
        PlayerSettings settings = SETTINGS.withPresets(List.of(new Preset(2, "http://swr3/", "SWR3", UrlKind.AUDIO,
                Optional.empty(), Optional.empty()))).withBrowse(SETTINGS.browse().withPlayWholeAlbum(Optional.of(false)));
        settings = settings.withDisplay(PlayerSettings.defaults(BOOM).display());
        AlarmSettings alarms = AlarmSettings.DEFAULTS.withAlarms(List.of(DAILY, ONCE));
        for (LmsPref<?> pref : PlayerPrefTable.ALL) {
            Record record = pref.area().equals(AlarmSettings.AREA) ? alarms : settings;
            Object lms = read(pref.name(), record);
            if (lms == null) continue;      // left to the server
            assertThat(write(pref.name(), record, lms)).as(pref.name()).isEqualTo(record);
        }
    }

    @Test
    void theDisplayInTheFormsOfTheLms() {
        PlayerSettings boom = PlayerSettings.defaults(BOOM);
        assertThat(read("powerOnBrightness", boom)).isEqualTo("6");
        assertThat(read("alwaysShowCount", boom)).isEqualTo("0");
        assertThat(read("activeFont", boom)).isEqualTo(List.of("light_n", "standard_n", "full_n"));
        assertThat(read("playingDisplayModes", boom)).isEqualTo(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
        assertThat(read("screensavertimeout", boom)).isEqualTo("30");
        assertThat(read("scrollPause", boom)).isEqualTo("1.5");
        assertThat(read("titleFormatCurr", boom)).isEqualTo("4");
        assertThat(read("menuItem", boom)).asInstanceOf(InstanceOfAssertFactories.LIST)
                .contains("ALARM");
    }

    @Test
    void theDisplayInTheFormsOfTheOldFile() {
        // the SoftSqueeze of the old file: '4' and '1' as strings, alwaysShowCount '0'
        PlayerSettings settings = write("powerOnBrightness", PlayerSettings.defaults(BOOM), "4");
        settings = write("activeFont_curr", settings, "1");
        settings = write("alwaysShowCount", settings, "0");
        settings = write("playingDisplayMode", settings, "5");
        settings = write("playingDisplayModes", settings, List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11));
        settings = write("irmap", settings, "ir/Default.map");
        settings = write("screensavertimeout", settings, 30);

        assertThat(settings.display().brightness().powerOn()).isEqualTo(4);
        assertThat(settings.display().playing().current()).isEqualTo(5);
        assertThat(settings.display().playing().available()).hasSize(12);
        assertThat(settings.screenSavers().timeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(VALIDATOR.validate(settings)).isEmpty();
    }

    @Test
    void aBrightnessPerlRefusesIsNotValid() {
        // sensAutoBrightness 0 (the Boom's old prefs had it): Perl's validator allows 1–20
        PlayerSettings boom = PlayerSettings.defaults(BOOM);
        assertThat(VALIDATOR.validate(write("sensAutoBrightness", boom, 0))).isNotEmpty();
        assertThat(VALIDATOR.validate(write("sensAutoBrightness", boom, "12"))).isEmpty();
    }

    static final AlarmSettings.Alarm DAILY = new AlarmSettings.Alarm("a1", LocalTime.of(7, 30),
            Set.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), Optional.empty(), true, true, Optional.of(PlayerSettings.Shuffle.TRACKS),
            Optional.of("http://swr3/"), Optional.of("SWR3"), Optional.empty(), OptionalInt.of(30), Optional.empty(),
            Instant.ofEpochSecond(1_790_000_000));
    static final AlarmSettings.Alarm ONCE = new AlarmSettings.Alarm("a2", LocalTime.of(9, 15), Set.of(),
            Optional.of(LocalDate.of(2026, 11, 2)), false, false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            OptionalInt.empty(), Optional.of("dentist"), Instant.ofEpochMilli(1_790_000_000_500L));

    @Test
    @SuppressWarnings("unchecked")
    void alarmsInThePerlForm() {
        Map<String, Object> lms = (Map<String, Object>) read("alarms", AlarmSettings.DEFAULTS.withAlarms(List.of(DAILY, ONCE)));

        Map<String, Object> daily = (Map<String, Object>) lms.get("a1");
        assertThat(daily.get("_time")).isEqualTo(27000L);                         // 7:30 in seconds since midnight
        assertThat(daily.get("_days")).isEqualTo(List.of(1, 1, 0, 0, 0, 0, 0)); // from Sunday
        assertThat(daily.get("_shufflemode")).isEqualTo(1);
        assertThat(daily.get("_volume")).isEqualTo(30);
        Map<String, Object> once = (Map<String, Object>) lms.get("a2");
        assertThat((long) once.get("_time")).isGreaterThan(86400);               // a calendar alarm: an epoch value
        assertThat(once.get("_days")).isNull();
        assertThat(once.get("_createTime")).isEqualTo(1_790_000_000.5);
    }

    @Test
    void alarmSettingsInTheLmsForm() {
        assertThat(read("alarmTimeoutSeconds", AlarmSettings.DEFAULTS)).isEqualTo("3600");
        assertThat(write("alarmTimeoutSeconds", AlarmSettings.DEFAULTS, "0").timeout()).isEmpty();
        assertThat(read("alarmSnoozeSeconds", AlarmSettings.DEFAULTS)).isEqualTo("540");
        // seconds as in the LMS; unlike Perl, at least a minute
        assertThat(VALIDATOR.validate(write("alarmSnoozeSeconds", AlarmSettings.DEFAULTS, "600"))).isEmpty();
        assertThat(VALIDATOR.validate(write("alarmSnoozeSeconds", AlarmSettings.DEFAULTS, "30"))).isNotEmpty();
        assertThat(VALIDATOR.validate(write("alarmTimeoutSeconds", AlarmSettings.DEFAULTS, "30"))).isNotEmpty();
        assertThat(read("alarmfadeseconds", AlarmSettings.DEFAULTS)).isEqualTo("1");
        assertThat(VALIDATOR.validate(AlarmSettings.DEFAULTS.withAlarms(List.of(DAILY, ONCE)))).isEmpty();
        assertThat(VALIDATOR.validate(AlarmSettings.DEFAULTS.withAlarms(List.of(DAILY, DAILY)))).isNotEmpty();
    }

    @Test
    void theNamesAreUnique() {
        assertThat(PlayerPrefTable.ALL.stream().map(LmsPref::name).distinct()).hasSameSizeAs(PlayerPrefTable.ALL);
    }

    @Test
    void codesOfTheLms() {
        assertThat(read("transitionType", SETTINGS)).isEqualTo("0");
        assertThat(write("transitionType", SETTINGS, "1").audio().transition()).isEqualTo(Transition.CROSSFADE);
        assertThatThrownBy(() -> write("transitionType", SETTINGS, "5")).isInstanceOf(IllegalArgumentException.class);

        assertThat(read("powerOnResume", SETTINGS)).isEqualTo("PauseOff-PlayOn");
        PowerOnResume reset = write("powerOnResume", SETTINGS, "StopOff-ResetPlayOn").power().onResume();
        assertThat(reset.stopsOnPowerOff()).isTrue();
        assertThat(reset.resetsOnPowerOn()).isTrue();
        assertThat(reset.playsOnPowerOn()).isTrue();
        assertThat(PowerOnResume.PAUSE_OFF_NONE_ON.playsOnPowerOn()).isFalse();

        assertThat(read("repeat", SETTINGS)).isEqualTo("0");
        assertThat(write("shuffle", SETTINGS, 2).playback().shuffle()).isEqualTo(PlayerSettings.Shuffle.ALBUMS);
        assertThat(write("volume", SETTINGS, "-30").audio().volume()).isEqualTo(-30);
    }

    @Test
    void secondsAndDecimals() {
        assertThat(read("transitionDuration", SETTINGS)).isEqualTo("10");
        assertThat(write("transitionDuration", SETTINGS, "2.5").audio().transitionDuration()).isEqualTo(Duration.ofMillis(2500));
        assertThat(read("remoteReplayGain", SETTINGS)).isEqualTo("-5");
        assertThat(write("remoteReplayGain", SETTINGS, "1.5").audio().remoteReplayGain()).isEqualTo(1.5);
    }

    @Test
    void specialFormsOfTheLms() {
        // polarityInversion: 0 or 3 (both channels)
        assertThat(read("polarityInversion", write("polarityInversion", SETTINGS, 3))).isEqualTo("3");
        // analogOutMode: -1 while not chosen
        assertThat(read("analogOutMode", SETTINGS)).isEqualTo("-1");
        assertThat(write("analogOutMode", SETTINGS, "1").hardware().analogOut()).contains(AnalogOut.SUB_OUT);
        // maxBitrate: 0 = no limit
        assertThat(write("maxBitrate", SETTINGS, "0").streaming().maxBitrate()).isEqualTo(OptionalInt.empty());
        assertThat(write("maxBitrate", SETTINGS, 320).streaming().maxBitrate()).isEqualTo(OptionalInt.of(320));
    }

    @Test
    void theServersValueWhileThePlayerHasNone() {
        assertThat(read("playtrackalbum", SETTINGS)).isNull();
        assertThat(read("defeatDestructiveTouchToPlay", SETTINGS)).isNull();

        PlayerSettings own = write("defeatDestructiveTouchToPlay", SETTINGS, "0");
        assertThat(own.browse().touchToPlay()).contains(TouchToPlay.REPLACE);
        assertThat(write("defeatDestructiveTouchToPlay", own, "").browse().touchToPlay()).isEmpty();
    }

    @Test
    void presetsKeepTheirSlots() {
        Map<String, Object> swr3 = new HashMap<>(Map.of("URL", "http://swr3/", "text", "SWR3"));
        PlayerSettings settings = write("presets", SETTINGS, Arrays.asList(null, null, swr3));

        assertThat(settings.presets()).containsExactly(new Preset(3, "http://swr3/", "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty()));
        List<?> slots = (List<?>) read("presets", settings);
        assertThat(slots).hasSize(3);
        assertThat(slots.get(0)).isNull();
        assertThat(slots.get(2)).isEqualTo(Map.of("URL", "http://swr3/", "text", "SWR3", "type", "audio"));
    }

    /** the picture of a preset is not in the LMS form: written back with the same URL, the preset keeps it */
    @Test
    void aPresetWrittenBackKeepsItsPicture_aNewUrlHasNone() {
        PlayerSettings settings = SETTINGS.withPresets(List.of(new Preset(1, "http://swr3/", "SWR3", UrlKind.AUDIO,
                Optional.empty(), Optional.of("http://swr3/logo.png"))));
        Map<String, Object> swr3 = new HashMap<>(Map.of("URL", "http://swr3/", "text", "SWR3 neu"));
        assertThat(write("presets", settings, List.of(swr3)).presets().getFirst().image())
                .contains("http://swr3/logo.png");

        Map<String, Object> fm4 = new HashMap<>(Map.of("URL", "http://fm4/", "text", "FM4"));
        assertThat(write("presets", settings, List.of(fm4)).presets().getFirst().image()).isEmpty();
    }
}
