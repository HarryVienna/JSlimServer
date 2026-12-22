package net.haraldkreuzer.jslimserver.core.alarm;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Shuffle;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Hidden;
import net.haraldkreuzer.jslimserver.core.settings.InUnit;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.NoneLabel;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.hibernate.validator.constraints.time.DurationMin;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * The alarms of one player and how they behave (Perl: the client prefs alarms, alarmsEnabled, alarmDefaultVolume,
 * alarmSnoozeSeconds, alarmTimeoutSeconds, alarmfadeseconds of Slim::Utils::Alarm). Stored in
 * {@code players/<player>/alarms.yaml}; the {@link AlarmClock} plans and sounds them.
 *
 * The order of the components is the order of the settings page.
 *
 * @param enabled       all alarms of the player on or off (Perl: alarmsEnabled)
 * @param snooze        Perl: alarmSnoozeSeconds. Unlike Perl, at least a minute: the settings show minutes, as the
 *                      settings page of the LMS does, and no client sets less
 * @param timeout       an alarm ends by itself after this, empty: never (Perl: alarmTimeoutSeconds, 0 = never)
 * @param defaultVolume the volume of an alarm without its own (Perl: alarmDefaultVolume)
 * @param fadeIn        an alarm fades in (Perl: alarmfadeseconds — "Boolean only, despite the name")
 * @param alarms        changed by the alarm commands, not by the settings
 */
@With
public record AlarmSettings(
        @Label("SETTINGS_ALARMS_ENABLED") @Help("SETTINGS_ALARMS_ENABLED_DESC")
        boolean enabled,
        @Label("SETTINGS_ALARMS_SNOOZE") @Help("SETTINGS_ALARMS_SNOOZE_DESC") @InUnit(ChronoUnit.MINUTES)
        @DurationMin(minutes = 1)
        Duration snooze,
        @Label("SETTINGS_ALARMS_TIMEOUT") @Help("SETTINGS_ALARMS_TIMEOUT_DESC") @InUnit(ChronoUnit.MINUTES)
        @NoneLabel("SETTINGS_ALARMS_TIMEOUT_NEVER")
        Optional<@DurationMin(minutes = 1) Duration> timeout,
        @Label("SETTINGS_ALARMS_DEFAULT_VOLUME") @Help("SETTINGS_ALARMS_DEFAULT_VOLUME_DESC") @Min(0) @Max(100)
        int defaultVolume,
        @Label("SETTINGS_ALARMS_FADE_IN") @Help("SETTINGS_ALARMS_FADE_IN_DESC")
        boolean fadeIn,
        @Hidden
        List<@Valid Alarm> alarms) {

    public AlarmSettings {
        alarms = List.copyOf(alarms);
    }

    /** Perl: Slim::Player::Client initPrefs */
    public static final AlarmSettings DEFAULTS = new AlarmSettings(true, Duration.ofMinutes(9),
            Optional.of(Duration.ofHours(1)), 50, true, List.of());

    public static final SettingsArea.PerPlayer<AlarmSettings> AREA =
            new SettingsArea.PerPlayer<>("alarms", AlarmSettings.class, device -> DEFAULTS);

    /**
     * Bug 9226: whether the alarm menus offer the alarm volume — not if the player is set for a fixed volume
     * (digitalVolumeControl off). The same rule for the controllers' and the players' menu (Perl: Control/Jive.pm
     * alarmSettingsQuery, Buttons/Alarm.pm buildTopMenu).
     */
    public static boolean volumeOffered(PlayerSettings player) {
        return player.audio().digitalVolumeControl();
    }

    @AssertTrue(message = "SETTINGS_ERROR_ALARM_ID_TWICE")
    boolean isEachAlarmOnce() {
        return alarms.stream().map(Alarm::id).distinct().count() == alarms.size();
    }

    /** Perl: getAlarm($client, $id) */
    public Optional<Alarm> alarm(String id) {
        return alarms.stream().filter(a -> a.id().equals(id)).findFirst();
    }

    /** Perl: getAlarms($client) — the daily alarms, by creation time */
    public List<Alarm> daily() {
        return alarms.stream().filter(a -> a.date().isEmpty()).sorted(Comparator.comparing(Alarm::created)).toList();
    }

    /**
     * Perl: save — the alarm replaces the one with its id, or is added; "if there are no other alarms and this is
     * new, force alarmsEnabled to 1 to make sure the alarm sounds"
     */
    public AlarmSettings save(Alarm alarm) {
        if (alarm(alarm.id()).isPresent()) {
            return withAlarms(alarms.stream().map(a -> a.id().equals(alarm.id()) ? alarm : a).toList());
        }
        List<Alarm> added = new ArrayList<>(alarms);
        added.add(alarm);
        return withAlarms(added).withEnabled(enabled || added.size() == 1);
    }

    /**
     * All alarms at once, as a client sets them that knows no picture (the LMS keeps none): an alarm without a picture
     * that keeps the id and playlist it had keeps its picture
     */
    public AlarmSettings withAlarmsKeepingImages(List<Alarm> alarms) {
        return withAlarms(alarms.stream().map(alarm -> alarm.image().isPresent() ? alarm : this.alarms.stream()
                .filter(before -> before.id().equals(alarm.id()) && before.playlist().equals(alarm.playlist()))
                .findFirst().map(before -> alarm.withImage(before.image()))
                .orElse(alarm)).toList());
    }

    /** Perl: delete */
    public AlarmSettings delete(String id) {
        return withAlarms(alarms.stream().filter(a -> !a.id().equals(id)).toList());
    }

    /**
     * One alarm (Perl: Slim::Utils::Alarm). Daily — a time on some days of the week — or for one date (Perl: a
     * calendar alarm, its time an epoch value).
     *
     * @param days     the days of a daily alarm; empty for a calendar alarm
     * @param date     the day of a calendar alarm
     * @param repeat   Perl: _repeat
     * @param shuffle  the shuffle mode while the alarm plays, empty: as set (Perl: _shufflemode)
     * @param playlist what plays, empty: the play queue (Perl: _playlist)
     * @param title    the title of what plays (Perl: _title)
     * @param image    the picture of what plays, e.g. a station's logo (an external URL or a path of the server's
     *                 files). Unlike Perl, which keeps no picture with an alarm.
     * @param volume   empty: the default volume (Perl: _volume)
     * @param created  Perl: _createTime
     */
    @With
    public record Alarm(@NotBlank String id, LocalTime time, Set<DayOfWeek> days, Optional<LocalDate> date,
                        boolean enabled, boolean repeat, Optional<Shuffle> shuffle, Optional<String> playlist,
                        Optional<String> title, Optional<String> image, @Min(0) @Max(100) OptionalInt volume,
                        Optional<String> comment, Instant created) {

        public Alarm {
            days = Set.copyOf(days);
        }

        @AssertTrue(message = "SETTINGS_ERROR_ALARM_DATE_OR_DAYS")
        boolean isDailyOrForOneDate() {
            return date.isEmpty() || days.isEmpty();
        }

        /** The id of a new alarm (Perl: Slim::Utils::Misc::createUUID — 8 hex digits) */
        public static String newId() {
            return UUID.randomUUID().toString().substring(0, 8);
        }

        /**
         * Perl: new($client) — a daily alarm on every day, off until enabled, repeating, shuffle off, the current
         * playlist, the default volume
         */
        public static Alarm newDaily(String id, LocalTime time, Instant created) {
            return new Alarm(id, time, EnumSet.allOf(DayOfWeek.class), Optional.empty(), false, true,
                    Optional.of(Shuffle.OFF), Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(),
                    Optional.empty(), created);
        }

        /** What the alarm plays: a sound of the {@link AlarmSounds}, with its title and picture */
        public Alarm withSound(AlarmSounds.Sound sound) {
            return withUrl(sound.url()).withTitle(sound.url().map(url -> sound.title())).withImage(sound.image());
        }

        /** What the alarm plays: a URL no sound offers (a client set it itself), or empty: the play queue */
        public Alarm withUrl(Optional<String> url) {
            return withPlaylist(url).withTitle(Optional.empty()).withImage(Optional.empty());
        }
    }
}
