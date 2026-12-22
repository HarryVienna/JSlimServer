package net.haraldkreuzer.jslimserver.core.menu.alarm;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmTexts;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The alarm clock menus of a controller (Perl: Slim::Control::Jive alarmSettingsQuery, getCurrentAlarms,
 * alarmUpdateMenu, alarmUpdateDays, jiveAlarmVolumeSlider): all alarms on or off, one entry per daily alarm, add an
 * alarm, the alarm volume (not with a fixed volume, Bug 9226), fade in; the menu of one alarm; its days. The displays
 * have their own alarm menu (Perl: Slim::Buttons::Alarm, {@code core.screen.AlarmMenu}).
 */
@Component
public class ControllerAlarmMenu {

    /** Perl: the volume of the slider when the default volume is 0 */
    private static final int FALLBACK_VOLUME = 50;

    /** An entry of the alarm clock menu */
    public sealed interface Entry {
        /** all alarms on or off (Perl: ALARM_ALL_ALARMS) */
        record AllAlarms(boolean enabled) implements Entry {}

        /** a daily alarm, numbered from 1 (Perl: getCurrentAlarms); shown: its time and days (Perl: displayStr) */
        record Alarm(int number, AlarmSettings.Alarm alarm, String shown) implements Entry {
            /** "Alarm 1: 07:00 Mon-Fri" */
            public MenuText title() {
                return MenuText.join(MenuText.token("ALARM_ALARM"),
                        MenuText.text(" " + number + ": " + shown));
            }
        }

        /** add an alarm, by a time (Perl: ALARM_ADD, 7:00 at first) */
        record AddAlarm() implements Entry {}

        /** the volume of the alarms (Perl: alarmVolumeSettings) */
        record Volume() implements Entry {}

        /** fade in on or off (Perl: ALARM_FADE) */
        record FadeIn(boolean on) implements Entry {}
    }

    /** A day of an alarm, on or off */
    public record Day(DayOfWeek day, boolean on) {
    }

    private final PlayerSettingsService settings;
    private final AlarmTexts alarmTexts;

    public ControllerAlarmMenu(PlayerSettingsService settings, AlarmTexts alarmTexts) {
        this.alarmTexts = alarmTexts;
        this.settings = settings;
    }

    /** Perl: alarmSettingsQuery */
    public List<Entry> top(Player player) {
        AlarmSettings alarms = alarms(player);
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry.AllAlarms(alarms.enabled()));
        int count = 1;
        for (AlarmSettings.Alarm alarm : alarms.daily()) entries.add(new Entry.Alarm(count++, alarm, alarmTexts.displayStr(alarm)));
        entries.add(new Entry.AddAlarm());
        if (AlarmSettings.volumeOffered(settings.get(PlayerSettings.AREA, player.id()))) {
            entries.add(new Entry.Volume());
        }
        entries.add(new Entry.FadeIn(alarms.fadeIn()));
        return entries;
    }

    /**
     * Perl: alarmUpdateMenu — the alarm whose settings it shows (on, the time, the days, the sound, the shuffle mode,
     * repeat or once, delete); empty if the player has no alarm of this id
     */
    public Optional<AlarmSettings.Alarm> alarm(Player player, String id) {
        return alarms(player).alarm(id);
    }

    /** Perl: alarmUpdateDays — the week from Sunday to Saturday, as the controllers show it, each day on or off */
    public Optional<List<Day>> days(Player player, String id) {
        return alarms(player).alarm(id).map(alarm -> {
            List<Day> days = new ArrayList<>();
            for (int i = 0; i < 7; i++) {
                DayOfWeek day = DayOfWeek.SUNDAY.plus(i);
                days.add(new Day(day, alarm.days().contains(day)));
            }
            return days;
        });
    }

    /** Perl: jiveAlarmVolumeSlider — the default volume of the alarms, 50 when it is 0 */
    public int volume(Player player) {
        int volume = alarms(player).defaultVolume();
        return volume != 0 ? volume : FALLBACK_VOLUME;
    }

    /** Whether the alarms have a default volume of their own (Perl: a true alarmDefaultVolume) */
    public boolean hasDefaultVolume(Player player) {
        return alarms(player).defaultVolume() != 0;
    }

    private AlarmSettings alarms(Player player) {
        return settings.get(AlarmSettings.AREA, player.id());
    }
}
