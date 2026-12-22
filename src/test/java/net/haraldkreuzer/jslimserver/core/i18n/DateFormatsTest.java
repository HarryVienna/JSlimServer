package net.haraldkreuzer.jslimserver.core.i18n;

import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Dates and times in the formats of the server settings (Perl: Slim::Utils::DateTime) */
class DateFormatsTest {

    private static final long SEVEN = 7 * 3600;
    private static final long HALF_PAST_NINE_PM = 21 * 3600 + 30 * 60;

    private final AtomicReference<ServerSettings> server = new AtomicReference<>(ServerSettings.DEFAULTS);
    private final DateFormats formats = new DateFormats(store());

    private SettingsStore store() {
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenAnswer(invocation -> server.get());
        return store;
    }

    private void timeFormat(String format) {
        server.set(server.get().withText(server.get().text().withTime(format)));
    }

    @Test
    void prettyTimeIn24And12Hours() {
        timeFormat("%H:%M");
        assertThat(formats.hasAmPm()).isFalse();
        assertThat(formats.prettyTime(SEVEN)).isEqualTo("07:00");
        assertThat(formats.prettyTime(HALF_PAST_NINE_PM)).isEqualTo("21:30");
        // the change of the setting takes effect at once
        timeFormat("|%I:%M %p");
        assertThat(formats.hasAmPm()).isTrue();
        assertThat(formats.prettyTime(SEVEN)).isEqualTo(" 7:00 AM");
        assertThat(formats.prettyTime(HALF_PAST_NINE_PM)).isEqualTo(" 9:30 PM");
        assertThat(formats.prettyTime(0)).isEqualTo("12:00 AM");
    }

    @Test
    void splitAndJoinATime() {
        assertThat(formats.splitTime(HALF_PAST_NINE_PM, true)).isEqualTo(new DateFormats.SplitTime(9, 30, true));
        assertThat(formats.splitTime(HALF_PAST_NINE_PM, false)).isEqualTo(new DateFormats.SplitTime(21, 30, null));
        assertThat(DateFormats.hourMinToTime(9, 30, true)).isEqualTo(HALF_PAST_NINE_PM);
        assertThat(DateFormats.hourMinToTime(21, 30, null)).isEqualTo(HALF_PAST_NINE_PM);
        // 12am is midnight, 12pm is noon
        assertThat(DateFormats.timeDigitsToTime(1, 2, 0, 0, false)).isZero();
        assertThat(DateFormats.timeDigitsToTime(1, 2, 0, 0, true)).isEqualTo(12 * 3600);
        assertThat(DateFormats.timeDigitsToTime(0, 9, 3, 0, true)).isEqualTo(HALF_PAST_NINE_PM);
        assertThat(DateFormats.timeDigitsToTime(2, 1, 3, 0, null)).isEqualTo(HALF_PAST_NINE_PM);
    }

    @Test
    void strftimeWithTheLmsFormats() {
        ZonedDateTime time = ZonedDateTime.of(2026, 11, 3, 7, 5, 9, 0, ZoneId.of("Europe/Vienna"));
        assertThat(DateFormats.strftime("%A, %B |%d, %Y", time)).isEqualTo("Tuesday, November |03, 2026");
        assertThat(DateFormats.strftime("%a %b %e %j %y %H:%M:%S %I%p %%", time))
                .isEqualTo("Tue Nov  3 307 26 07:05:09 07AM %");
    }
}
