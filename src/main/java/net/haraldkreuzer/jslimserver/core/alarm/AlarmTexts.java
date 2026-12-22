package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** How an alarm is shown (Perl: Slim::Utils::Alarm displayStr, timeStr, time) */
@Component
public class AlarmTexts {

    /** Perl: the short day names ALARM_SHORT_DAY_1 … _6, _0 — Monday first, Sunday last */
    private static final DayOfWeek[] DISPLAY_ORDER = {DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY};

    private final Translations translations;
    private final DateFormats dateFormats;

    public AlarmTexts(Translations translations, DateFormats dateFormats) {
        this.translations = translations;
        this.dateFormats = dateFormats;
    }

    /** Perl: time — seconds since midnight, or the epoch value of an alarm on one date */
    public static long time(AlarmSettings.Alarm alarm) {
        return alarm.date().isPresent()
                ? LocalDateTime.of(alarm.date().get(), alarm.time()).atZone(ZoneId.systemDefault()).toEpochSecond()
                : alarm.time().toSecondOfDay();
    }

    /** Perl: displayStr — a short, single-line string describing the alarm, e.g. 09:00 Mo Sa Su */
    public String displayStr(AlarmSettings.Alarm alarm) {
        String displayStr = timeStr(alarm);
        // Perl: everyDay — an alarm on one date has no days and counts as every day
        if (alarm.date().isEmpty() && alarm.days().size() < 7) {
            for (DayOfWeek day : DISPLAY_ORDER) {
                if (alarm.days().contains(day))
                    displayStr += " " + translations.text("ALARM_SHORT_DAY_" + (day.getValue() % 7));
            }
        }
        if (!alarm.enabled()) displayStr = translations.text("ALARM_OFF") + " (" + displayStr + ")";
        return displayStr;
    }

    /** Perl: timeStr — the formatted time of the alarm */
    public String timeStr(AlarmSettings.Alarm alarm) {
        return dateFormats.prettyTime(time(alarm)).replaceAll("^\s", "");
    }
}
