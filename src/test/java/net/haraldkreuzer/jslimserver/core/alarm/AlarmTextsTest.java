package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** How an alarm is shown (Perl: Slim::Utils::Alarm displayStr, timeStr) */
class AlarmTextsTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private final AlarmSettings.Alarm alarm = AlarmSettings.Alarm.newDaily("a", LocalTime.of(7, 30), Instant.now());

    @Test
    void everyDayShowsNoDays_someDaysMondayFirst() {
        AlarmSettings.Alarm enabled = alarm.withEnabled(true);
        assertThat(TestTexts.ALARM_TEXTS.displayStr(enabled)).isEqualTo(TestTexts.ALARM_TEXTS.timeStr(enabled));
        assertThat(TestTexts.ALARM_TEXTS.displayStr(enabled.withDays(Set.of(DayOfWeek.SUNDAY, DayOfWeek.MONDAY))))
                .isEqualTo(TestTexts.ALARM_TEXTS.timeStr(enabled) + " " + TEXTS.text("ALARM_SHORT_DAY_1") + " "
                        + TEXTS.text("ALARM_SHORT_DAY_0"));
    }

    @Test
    void anAlarmThatIsOff() {
        assertThat(TestTexts.ALARM_TEXTS.displayStr(alarm)).startsWith(TEXTS.text("ALARM_OFF") + " (");
        assertThat(AlarmTexts.time(alarm)).isEqualTo(7 * 3600 + 30 * 60);
    }

    @Test
    void aNewIdHasEightHexDigits() {
        assertThat(AlarmSettings.Alarm.newId()).matches("[0-9a-f]{8}").isNotEqualTo(AlarmSettings.Alarm.newId());
    }
}
