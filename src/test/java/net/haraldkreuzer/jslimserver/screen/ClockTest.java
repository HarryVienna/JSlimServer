package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmStates;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The clock (Perl: Slim::Plugin::DateTime::Plugin) on a real Player */
class ClockTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");
    private static final String BRIEF_NAME = "SCREENSAVER_DATETIME::showTimeOrAlarm";

    private final Players players = new Players();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final AlarmClock alarmClock = mock(AlarmClock.class);
    private final Buttons buttons = mock(Buttons.class);
    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
    private final Clock clock;

    ClockTest() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        clock = new Clock(settings, mailboxes, alarmClock, buttons, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        when(display.symbols(anyString())).thenAnswer(call -> "<" + call.getArgument(0) + ">");
        AlarmSettings alarms = AlarmSettings.DEFAULTS.save(
                AlarmSettings.Alarm.newDaily("a", LocalTime.of(7, 30), Instant.now()));
        when(settings.get(AlarmSettings.AREA, ID)).thenReturn(alarms);
    }

    private Player player(DeviceProfile profile) {
        Player player = players.connect(ID, TestDevice.silent(), profile, "0");
        TestDisplays.attach(player, display);
        ScreenStack.of(player).push(Screen.NONE);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(profile));
        return player;
    }

    private Lines lastDrawn() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue();
    }

    @Test
    void dateAndTimeCentered_noSignWithoutAnAlarm() {
        Lines lines = clock.lines(player(DeviceProfile.CLIENT), false);
        assertThat(lines.center0).isNotBlank();
        assertThat(lines.center1).matches(".*\\d\\d.*");
        assertThat(lines.overlay0).isNull();
    }

    /**
     * Perl: the prefs migration of Plugin::DateTime — a Boom's date is SETUP_LONGDATEFORMAT_DEFAULT_N ("Tue, Dec 1,
     * 2026"), the others' the server's longdateFormat ("Tuesday, December 1, 2026")
     */
    @Test
    void theDateOfANarrowDisplayIsShort_theOthersTheServers() {
        String narrow = TestTexts.DATE_FORMATS.longDate(null, "%a, %b |%d, %Y");
        String server = TestTexts.DATE_FORMATS.longDate(null, null);
        assertThat(narrow).isNotEqualTo(server);

        assertThat(clock.lines(player(DeviceProfiles.of(10, 60, ID, "")), false).center0).isEqualTo(narrow);
        assertThat(clock.lines(player(DeviceProfiles.of(4, 137, ID, "")), false).center0).isEqualTo(server);
    }

    /** Perl: $fontDef — the overlay in standard.1, also on the Boom */
    @Test
    void theAlarmSignInTheSmallTopFont() {
        Lines lines = clock.lines(player(DeviceProfile.CLIENT), false);
        assertThat(lines.fonts.get("graphic-320x32")).isEqualTo(ScreenFonts.Parts.overlay("standard.1"));
        assertThat(lines.fonts.get("graphic-160x32")).isEqualTo(ScreenFonts.Parts.overlay("standard.1"));
    }

    @Test
    void anAlarmWithinADay_theBellWithItsTime_onlyTheBellOnTheBoom() {
        Player player = player(DeviceProfile.CLIENT);
        AlarmStates.next(AlarmState.of(player), "a", Instant.now().plus(Duration.ofHours(3)));
        assertThat(clock.lines(player, false).overlay0).startsWith("<bell> ").contains("7:30");

        Player boom = player(DeviceProfiles.of(10, 60, ID, ""));
        AlarmStates.next(AlarmState.of(boom), "a", Instant.now().plus(Duration.ofHours(3)));
        assertThat(clock.lines(boom, false).overlay0).isEqualTo("<bell>");
    }

    @Test
    void anAlarmInMoreThanADay_noSign() {
        Player player = player(DeviceProfile.CLIENT);
        AlarmStates.next(AlarmState.of(player), "a", Instant.now().plus(Duration.ofHours(25)));
        assertThat(clock.lines(player, false).overlay0).isNull();
    }

    @Test
    void whileSnoozing_theSleepSign() {
        Player player = player(DeviceProfile.CLIENT);
        AlarmStates.sounding(AlarmState.of(player), "a", true);
        assertThat(clock.lines(player, false).overlay0).isEqualTo("<sleep>");
    }

    @Test
    void theSaverFlashesTheBellWhileTheAlarmSounds() {
        Player player = player(DeviceProfile.CLIENT);
        AlarmStates.sounding(AlarmState.of(player), "a", false);
        ScreenStack.of(player).push(clock.screen(player, Clock.SAVER));
        assertThat(lastDrawn().overlay0).isEqualTo("<bell>");
        assertThat(timers).hasSize(1);
        timers.getFirst().run();
        assertThat(lastDrawn().overlay0).isNull();
    }

    @Test
    void doneGoesBack_passbackResendsTheButton() {
        Player player = player(DeviceProfile.CLIENT);
        Screen saver = clock.screen(player, "IDLESAVER.datetime");
        ScreenStack.of(player).push(saver);
        assertThat(ScreenStack.of(player).mode()).isEqualTo("IDLESAVER.datetime");
        saver.button("done_passback");
        assertThat(ScreenStack.of(player).mode()).isEqualTo(Screen.NONE.name());
        verify(buttons).resendButton(player);
    }

    @Test
    void snoozeWhileTheAlarmSounds() {
        Player player = player(DeviceProfile.CLIENT);
        AlarmStates.sounding(AlarmState.of(player), "a", false);
        Screen saver = clock.screen(player, Clock.SAVER);
        ScreenStack.of(player).push(saver);
        saver.button("snooze");
        verify(alarmClock).snooze(ID);
    }

    @Test
    void showTimeOrAlarm_firstTheTimeAtLevel4_thenTheNextAlarm() {
        Player player = player(DeviceProfile.CLIENT);
        AlarmStates.next(AlarmState.of(player), "a", Instant.now().plus(Duration.ofHours(3)));
        clock.showTimeOrAlarm(player);
        ArgumentCaptor<DisplayParts> time = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(time.capture(), eq(3000), eq(BRIEF_NAME), eq(4));
        assertThat(time.getValue().center).hasSize(2);

        when(display.getSbName()).thenReturn(BRIEF_NAME);
        clock.showTimeOrAlarm(player);
        ArgumentCaptor<DisplayParts> alarm = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(alarm.capture(), eq(3000), isNull(), eq(4));
        assertThat(alarm.getValue().center.getFirst()).isEqualTo(TEXTS.text("ALARM_NEXT_ALARM"));
        assertThat(alarm.getValue().center.get(1)).startsWith("<bell> ").contains("7:30");
    }
}
