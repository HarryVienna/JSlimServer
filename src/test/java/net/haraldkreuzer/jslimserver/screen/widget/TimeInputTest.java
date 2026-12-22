package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Entering a time (Perl: Slim::Buttons::Input::Time) on a real Player with a mocked display. Mostly the minutes, as
 * the hours and am/pm follow the server's time format.
 */
class TimeInputTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");
    private static final long SEVEN_THIRTY = 7 * 3600 + 30 * 60;

    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
    private final List<Long> changes = new ArrayList<>();
    private final List<String> exits = new ArrayList<>();
    private Player player;
    private Widgets widgets;

    @BeforeEach
    void setUp() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            Runnable task = call.getArgument(0);
            timers.add(task);
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            when(future.cancel(anyBoolean())).thenAnswer(cancel -> timers.remove(task));
            return future;
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        widgets = new Widgets(mock(Buttons.class), mock(PlayerSettingsService.class), mailboxes, store, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.symbols("cursorpos")).thenReturn("|");
        when(display.symbols("rightarrow")).thenReturn(">");
        ScreenStack.of(player).push(new Screen() {
            @Override
            public String name() {
                return "alarm";
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        });
    }

    private TimeInput minutes() {
        TimeInput time = widgets.timeInput(player, "INPUT.Time").header(() -> "Alarm Time").value(SEVEN_THIRTY)
                .cursor(1).onChange(changes::add).onExit((value, exit) -> exits.add(exit));
        ScreenStack.of(player).push(time);
        return time;
    }

    private String shown() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue().line1;
    }

    @Test
    void itShowsTheTimeWithTheCursorBeforeTheColumn() {
        minutes();
        assertThat(shown()).contains("7:3|0");
    }

    @Test
    void upAndDownChangeTheColumnAtTheCursor() {
        TimeInput time = minutes();
        time.button("up");
        assertThat(time.value()).isEqualTo(SEVEN_THIRTY + 60);
        time.button("down");
        time.button("down");
        assertThat(time.value()).isEqualTo(SEVEN_THIRTY - 60);
        assertThat(changes).hasSize(3);
    }

    @Test
    void twoNumberKeysMakeTheMinutes_andMoveOn() {
        TimeInput time = minutes();
        time.button("numberLetter_4");
        assertThat(changes).isEmpty();   // waiting for the second digit
        time.button("numberLetter_5");
        assertThat(time.value()).isEqualTo(7 * 3600 + 45 * 60);
        assertThat(time.cursor()).isEqualTo(2);
        assertThat(changes).containsExactly(time.value());
        assertThat(timers).isEmpty();
    }

    @Test
    void aDigitThatCannotStartTheMinutesStandsAlone() {
        TimeInput time = minutes();
        time.button("numberLetter_7");
        assertThat(time.value()).isEqualTo(7 * 3600 + 7 * 60);
        assertThat(time.cursor()).isEqualTo(2);
    }

    @Test
    void aSingleDigitStandsWhenTheTimeRunsOut() {
        TimeInput time = minutes();
        time.button("numberLetter_3");
        timers.removeFirst().run();
        assertThat(time.value()).isEqualTo(7 * 3600 + 3 * 60);
        assertThat(time.cursor()).isEqualTo(2);
        assertThat(changes).containsExactly(time.value());
    }

    /** A screen over it (e.g. the screensaver) closes the open digit: no timer, no second digit to it afterwards */
    @Test
    void aScreenOverItClosesTheOpenDigit() {
        TimeInput time = minutes();
        time.button("numberLetter_4");
        ScreenStack.of(player).push(Screen.NONE);
        assertThat(timers).isEmpty();
        ScreenStack.of(player).pop();
        time.button("numberLetter_5");
        assertThat(time.value()).isNotEqualTo(7 * 3600 + 45 * 60);
        assertThat(time.cursor()).isEqualTo(1);
    }

    @Test
    void leftAtTheHoursLeaves() {
        TimeInput time = minutes();
        time.button("left");
        assertThat(time.cursor()).isZero();
        time.button("left");
        assertThat(exits).containsExactly("left");
    }

    @Test
    void withoutACallbackLeavingGoesBack() {
        TimeInput time = widgets.timeInput(player, "INPUT.Time").value(SEVEN_THIRTY);
        ScreenStack.of(player).push(time);
        time.button("left");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("alarm");
    }

    @Test
    void aNumberLetterWithoutADigit_isNotHandled() {
        TimeInput time = minutes();
        assertThat(time.button("numberLetter_x")).isFalse();
        assertThat(time.button("numberLetter")).isFalse();
        assertThat(time.value()).isEqualTo(SEVEN_THIRTY);
        assertThat(changes).isEmpty();
    }
}
