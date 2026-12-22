package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings.Alarm;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Shuffle;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * The client pref {@code alarms} in the LMS form (Perl: Slim::Utils::Alarm _createSaveable): a map alarm id → hash
 * {@code _time} (seconds since midnight, or an epoch value for a calendar alarm), {@code _days} (seven 0/1 from
 * Sunday, undef for a calendar alarm), {@code _enabled}, {@code _repeat}, {@code _shufflemode}, {@code _playlist},
 * {@code _title}, {@code _volume}, {@code _comment}, {@code _id}, {@code _createTime}. Used by the table for
 * {@code playerpref alarms}.
 */
public final class LmsAlarms {

    private static final int SECONDS_OF_A_DAY = 86400;

    private LmsAlarms() {
    }

    public static Map<String, Object> toLms(List<Alarm> alarms) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (Alarm alarm : alarms) {
            Map<String, Object> hash = new LinkedHashMap<>();
            hash.put("_time", alarm.date().isPresent()
                    ? LocalDateTime.of(alarm.date().get(), alarm.time()).atZone(ZoneId.systemDefault()).toEpochSecond()
                    : (long) alarm.time().toSecondOfDay());
            hash.put("_days", alarm.date().isPresent() ? null : days(alarm.days()));
            hash.put("_enabled", alarm.enabled() ? 1 : 0);
            hash.put("_repeat", alarm.repeat() ? 1 : 0);
            hash.put("_shufflemode", alarm.shuffle().map(Enum::ordinal).orElse(null));
            hash.put("_playlist", alarm.playlist().orElse(null));
            hash.put("_title", alarm.title().orElse(null));
            hash.put("_volume", alarm.volume().isPresent() ? alarm.volume().getAsInt() : null);
            hash.put("_comment", alarm.comment().orElse(null));
            hash.put("_id", alarm.id());
            hash.put("_createTime", alarm.created().toEpochMilli() / 1000.0);
            map.put(alarm.id(), hash);
        }
        return map;
    }

    /**
     * Throws IllegalArgumentException for an alarm without time or id. The image of an alarm is not in the LMS hash:
     * an alarm set again with the same id and playlist keeps the one it had (the rule of the core).
     */
    public static List<Alarm> fromLms(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException("not a map of alarms: " + value);
        List<Alarm> alarms = new ArrayList<>();
        for (Object entry : map.values()) {
            if (!(entry instanceof Map<?, ?> hash)) continue;
            Object time = hash.get("_time");
            Object id = hash.get("_id");
            if (time == null || id == null) throw new IllegalArgumentException("an alarm without time or id: " + hash);
            long seconds = Math.round(LmsPref.decimal(time));
            Optional<LocalDateTime> calendar = seconds >= SECONDS_OF_A_DAY
                    ? Optional.of(LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), ZoneId.systemDefault()))
                    : Optional.empty();
            Object created = hash.get("_createTime");
            Optional<String> playlist = text(hash.get("_playlist"));
            alarms.add(new Alarm(id.toString(),
                    calendar.map(LocalDateTime::toLocalTime).orElseGet(() -> LocalTime.ofSecondOfDay(seconds)),
                    calendar.isPresent() ? Set.of() : days(hash.get("_days")),
                    calendar.map(LocalDateTime::toLocalDate),
                    truth(hash.get("_enabled")), truth(hash.get("_repeat")),
                    Optional.ofNullable(hash.get("_shufflemode"))
                            .map(v -> LmsPref.constant(Shuffle.class, LmsPref.integer(v))),
                    playlist, text(hash.get("_title")), Optional.empty(),
                    hash.get("_volume") != null ? OptionalInt.of(LmsPref.integer(hash.get("_volume"))) : OptionalInt.empty(),
                    text(hash.get("_comment")),
                    // Perl loadAlarms: an alarm from before createTime gets the current time
                    created != null ? Instant.ofEpochMilli(Math.round(LmsPref.decimal(created) * 1000)) : Instant.now()));
        }
        return alarms;
    }

    /** Perl: 0=Sun 6=Sat */
    private static List<Integer> days(Set<DayOfWeek> days) {
        List<Integer> flags = new ArrayList<>();
        for (int i = 0; i < 7; i++) flags.add(days.contains(dayOfWeek(i)) ? 1 : 0);
        return flags;
    }

    private static Set<DayOfWeek> days(Object value) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        if (value instanceof List<?> flags) {
            for (int i = 0; i < Math.min(7, flags.size()); i++) {
                if (flags.get(i) != null && LmsPref.truth(flags.get(i))) days.add(dayOfWeek(i));
            }
        }
        return days;
    }

    private static DayOfWeek dayOfWeek(int perlIndex) {
        return perlIndex == 0 ? DayOfWeek.SUNDAY : DayOfWeek.of(perlIndex);
    }

    private static boolean truth(Object value) {
        return value != null && LmsPref.truth(value);
    }

    private static Optional<String> text(Object value) {
        return Optional.ofNullable(value).map(Object::toString);
    }
}
