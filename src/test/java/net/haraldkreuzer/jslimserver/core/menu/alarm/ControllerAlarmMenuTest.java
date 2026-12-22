package net.haraldkreuzer.jslimserver.core.menu.alarm;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.menu.alarm.ControllerAlarmMenu.Entry;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The alarm clock menus of a controller (Perl: Slim::Control::Jive alarmSettingsQuery, alarmUpdateMenu …) */
class ControllerAlarmMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final ControllerAlarmMenu menu = new ControllerAlarmMenu(settings, TestTexts.ALARM_TEXTS);
    private final Player player = mock(Player.class);

    private void given(AlarmSettings alarms, boolean digitalVolumeControl) {
        when(player.id()).thenReturn(ID);
        PlayerSettings playerSettings = PlayerSettings.defaults(DeviceProfile.CLIENT);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(playerSettings.withAudio(
                playerSettings.audio().withDigitalVolumeControl(digitalVolumeControl)));
        when(settings.get(AlarmSettings.AREA, ID)).thenReturn(alarms);
    }

    private static AlarmSettings.Alarm alarm(String id, LocalTime time) {
        return AlarmSettings.Alarm.newDaily(id, time, Instant.EPOCH).withDays(EnumSet.of(DayOfWeek.MONDAY,
                DayOfWeek.SUNDAY));
    }

    @Test
    void theTopMenu_allAlarms_eachAlarm_add_volume_fade() {
        AlarmSettings.Alarm first = alarm("a1", LocalTime.of(7, 0));
        AlarmSettings.Alarm second = alarm("a2", LocalTime.of(8, 0));
        given(AlarmSettings.DEFAULTS.withAlarms(List.of(first, second)).withEnabled(false), true);
        assertThat(menu.top(player)).containsExactly(new Entry.AllAlarms(false), new Entry.Alarm(1, first, TestTexts.ALARM_TEXTS.displayStr(first)),
                new Entry.Alarm(2, second, TestTexts.ALARM_TEXTS.displayStr(second)), new Entry.AddAlarm(), new Entry.Volume(), new Entry.FadeIn(true));
    }

    @Test
    void noVolumeWithAFixedVolume() {
        given(AlarmSettings.DEFAULTS, false);
        assertThat(menu.top(player)).containsExactly(new Entry.AllAlarms(true), new Entry.AddAlarm(),
                new Entry.FadeIn(true));
    }

    @Test
    void oneAlarm_itsSettingsAndDays() {
        AlarmSettings.Alarm alarm = alarm("a1", LocalTime.of(7, 0)).withShuffle(Optional.of(PlayerSettings.Shuffle.ALBUMS))
                .withRepeat(false);
        given(AlarmSettings.DEFAULTS.withAlarms(List.of(alarm)), true);
        assertThat(menu.alarm(player, "a1")).hasValueSatisfying(m -> {
            assertThat(m.shuffle()).contains(PlayerSettings.Shuffle.ALBUMS);
            assertThat(m.repeat()).isFalse();
        });
        assertThat(menu.alarm(player, "none")).isEmpty();
        assertThat(menu.days(player, "a1").orElseThrow()).extracting(ControllerAlarmMenu.Day::on)
                .containsExactly(true, true, false, false, false, false, false);
        assertThat(menu.days(player, "a1").orElseThrow()).extracting(ControllerAlarmMenu.Day::day)
                .startsWith(DayOfWeek.SUNDAY, DayOfWeek.MONDAY).endsWith(DayOfWeek.SATURDAY);
    }

    @Test
    void theVolume_50WithoutOne() {
        given(AlarmSettings.DEFAULTS.withDefaultVolume(0), true);
        assertThat(menu.volume(player)).isEqualTo(50);
        assertThat(menu.hasDefaultVolume(player)).isFalse();
        given(AlarmSettings.DEFAULTS.withDefaultVolume(30), true);
        assertThat(menu.volume(player)).isEqualTo(30);
    }
}
