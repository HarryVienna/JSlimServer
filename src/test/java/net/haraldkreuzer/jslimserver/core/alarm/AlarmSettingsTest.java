package net.haraldkreuzer.jslimserver.core.alarm;

import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The alarms of a player in their file. */
class AlarmSettingsTest {

    private static final PlayerId BOOM = PlayerId.of("00:04:20:1f:67:9a");

    @TempDir
    Path prefs;

    private SettingsStore store() {
        return new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
    }

    /** Bug 9226: both alarm menus offer the alarm volume only without a fixed volume */
    @Test
    void theAlarmVolumeIsOfferedOnlyWithoutAFixedVolume() {
        PlayerSettings player = PlayerSettings.defaults(DeviceProfile.CLIENT);
        assertThat(AlarmSettings.volumeOffered(player.withAudio(player.audio().withDigitalVolumeControl(true))))
                .isTrue();
        assertThat(AlarmSettings.volumeOffered(player.withAudio(player.audio().withDigitalVolumeControl(false))))
                .isFalse();
    }

    /** A client that knows no picture sets all alarms: what keeps its id and playlist keeps its picture */
    @Test
    void allAlarmsAtOnce_anAlarmWithTheSameIdAndPlaylistKeepsItsPicture() {
        Optional<String> logo = Optional.of("http://swr3/logo.png");
        AlarmSettings.Alarm a = AlarmSettings.Alarm.newDaily("a", LocalTime.of(7, 0), Instant.EPOCH)
                .withSound(new AlarmSounds.Sound("SWR3", Optional.of("http://swr3"), logo));
        AlarmSettings.Alarm b = a.withId("b");
        AlarmSettings alarms = AlarmSettings.DEFAULTS.withAlarms(List.of(a, b));

        List<AlarmSettings.Alarm> set = alarms.withAlarmsKeepingImages(List.of(
                a.withImage(Optional.empty()).withTime(LocalTime.of(8, 0)),
                b.withUrl(Optional.of("http://fm4")))).alarms();

        assertThat(set).extracting(AlarmSettings.Alarm::image).containsExactly(logo, Optional.empty());
        assertThat(set.getFirst().title()).hasValue("SWR3");
        assertThat(set.get(1).title()).isEmpty();
    }

    @Test
    void timesAndDatesAreReadableAndComeBack() throws IOException {
        AlarmSettings.Alarm daily = new AlarmSettings.Alarm("a1", LocalTime.of(7, 30), Set.of(DayOfWeek.MONDAY),
                Optional.empty(), true, false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(),
                Optional.empty(), Instant.parse("2026-10-27T19:44:05Z"));
        AlarmSettings.Alarm once = daily.withId("a2").withDays(Set.of()).withDate(Optional.of(LocalDate.of(2026, 11, 2)));

        SettingsStore store = store();
        store.open(AlarmSettings.AREA, BOOM, DeviceProfile.CLIENT);
        AlarmSettings changed = store.update(AlarmSettings.AREA, BOOM, a -> a.withAlarms(List.of(daily, once)));
        store.close();

        String yaml = Files.readString(prefs.resolve("players/00-04-20-1f-67-9a/alarms.yaml"));
        assertThat(yaml).contains("time: 07:30:00").contains("date: 2026-11-02").contains("2026-10-27T19:44:05Z")
                .contains("snooze: PT9M").contains("- MONDAY");
        SettingsStore again = store();
        assertThat(again.open(AlarmSettings.AREA, BOOM, DeviceProfile.CLIENT)).isEqualTo(changed);
        again.close();
    }

    @Test
    void theFirstNewAlarmSwitchesTheAlarmsOn_anUpdateReplacesIt() {
        // Perl: save — "if there are no other alarms and this is new, force alarmsEnabled to 1"
        AlarmSettings.Alarm alarm = AlarmSettings.Alarm.newDaily("a", LocalTime.of(7, 0), Instant.EPOCH);
        AlarmSettings saved = AlarmSettings.DEFAULTS.withEnabled(false).save(alarm);
        assertThat(saved.enabled()).isTrue();
        assertThat(saved.alarms()).containsExactly(alarm);

        AlarmSettings updated = saved.withEnabled(false).save(alarm.withEnabled(true));
        assertThat(updated.enabled()).isFalse();
        assertThat(updated.alarm("a")).hasValueSatisfying(a -> assertThat(a.enabled()).isTrue());
        assertThat(updated.delete("a").alarms()).isEmpty();
    }

    @Test
    void theDailyAlarmsByCreation_withoutThoseForOneDate() {
        AlarmSettings.Alarm late = AlarmSettings.Alarm.newDaily("late", LocalTime.of(7, 0), Instant.ofEpochSecond(20));
        AlarmSettings.Alarm early = AlarmSettings.Alarm.newDaily("early", LocalTime.of(8, 0), Instant.ofEpochSecond(10));
        AlarmSettings.Alarm once = AlarmSettings.Alarm.newDaily("once", LocalTime.of(9, 0), Instant.EPOCH)
                .withDays(Set.of()).withDate(Optional.of(LocalDate.of(2026, 12, 24)));
        AlarmSettings settings = AlarmSettings.DEFAULTS.withAlarms(List.of(late, once, early));
        assertThat(settings.daily()).containsExactly(early, late);
    }
}
