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
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Entering a text (Perl: Slim::Buttons::Input::Text) on a real Player with a mocked display */
class TextInputTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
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
        when(display.displayWidth()).thenReturn(320);
        when(display.measureText(anyString(), anyInt())).thenAnswer(call -> ((String) call.getArgument(0)).length() * 10);
        ScreenStack.of(player).push(new Screen() {
            @Override
            public String name() {
                return "search";
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        });
    }

    private TextInput search(String text) {
        TextInput input = widgets.textInput(player, "INPUT.Text").chars(TextInput.BOTH_CHARS).text(text)
                .onExit((value, exit) -> exits.add(exit + " " + value));
        ScreenStack.of(player).push(input);
        return input;
    }

    private String shown() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue().line1;
    }

    @Test
    void anEmptyTextShowsTheCursorAtTheRightArrow() {
        ScreenStack.of(player).push(widgets.textInput(player, "INPUT.Text"));
        assertThat(shown()).isEqualTo("|>");
    }

    @Test
    void upAndDownRunThroughTheCharacters_rightTakesTheNext() {
        TextInput input = search("");
        input.button("down");
        assertThat(shown()).isEqualTo("|a");
        input.button("nextChar");
        input.button("down");
        input.button("down");
        assertThat(input.text()).isEqualTo("ab");
        assertThat(shown()).isEqualTo("a|b");
    }

    @Test
    void theRightArrowAtTheCursorFinishes() {
        TextInput input = search("abba");
        input.button("nextChar");
        input.button("nextChar");
        assertThat(exits).containsExactly("nextChar abba");
    }

    @Test
    void aNumberKeyCyclesThroughItsLetters_anotherKeyMovesOn() {
        TextInput input = search("");
        input.button("numberLetter_2");
        input.button("numberLetter_2");
        assertThat(input.text()).isEqualTo("b");
        input.button("numberLetter_3");
        assertThat(input.text()).isEqualTo("bd");
    }

    @Test
    void theLetterStandsWhenTheTimeRunsOut() {
        TextInput input = search("");
        input.button("numberLetter_7");
        timers.removeFirst().run();
        assertThat(shown()).isEqualTo("p|>");
    }

    /** A screen over it (e.g. the screensaver) closes the open letter: the same key afterwards starts anew */
    @Test
    void aScreenOverItClosesTheOpenLetter() {
        TextInput input = search("");
        input.button("numberLetter_2");
        ScreenStack.of(player).push(Screen.NONE);
        assertThat(timers).isEmpty();
        ScreenStack.of(player).pop();
        input.button("numberLetter_2");
        assertThat(input.text()).isEqualTo("a");
    }

    @Test
    void backspaceDeletes_andLeavesAtTheFirstCharacter() {
        TextInput input = search("ab");
        input.button("backspace");
        assertThat(input.text()).isEqualTo("a");
        input.button("backspace");
        assertThat(exits).containsExactly("backspace a");
    }

    @Test
    void aLetterKeyTakesItsLetter() {
        TextInput input = search("");
        input.button("letter_x");
        input.button("letter_space");
        assertThat(input.text()).isEqualTo("x ");
    }

    @Test
    void withoutACallbackLeavingGoesBack() {
        TextInput input = widgets.textInput(player, "INPUT.Text");
        ScreenStack.of(player).push(input);
        input.button("exit_left");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("search");
    }

    /** Perl: numberLetter takes the digit of the key; another argument or a key without letters is not handled */
    @Test
    void aNumberLetterWithoutADigitOrLetters_isNotHandled() {
        TextInput input = search("ab");
        assertThat(input.button("numberLetter_x")).isFalse();
        assertThat(input.button("numberLetter")).isFalse();
        input.numberLetters(List.of(List.of("a"), List.of("b")));
        assertThat(input.button("numberLetter_7")).isFalse();
        assertThat(input.text()).isEqualTo("ab");
    }
}
