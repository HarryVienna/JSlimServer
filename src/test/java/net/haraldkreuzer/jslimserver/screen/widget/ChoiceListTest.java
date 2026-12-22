package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The list widget (Perl: Slim::Buttons::Input::Choice, Input::List) on a real Player with a mocked display */
class ChoiceListTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Buttons buttons = mock(Buttons.class);
    private final Display display = mock(Display.class);
    private Player player;
    private Widgets widgets;

    private record Station(String name, boolean favourite) {}

    private final List<Station> stations = List.of(new Station("One", true), new Station("Two", false),
            new Station("Three", false));

    @BeforeEach
    void setUp() {
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        widgets = new Widgets(buttons, settings, new PlayerMailboxes(), store, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.displayWidth()).thenReturn(320);
        when(display.measureText(anyString(), anyInt())).thenAnswer(call -> ((String) call.getArgument(0)).length() * 10);
        ScreenStack.of(player).push(below("home"));
    }

    private static Screen below(String name) {
        return new Screen() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        };
    }

    private ChoiceList<Station> list() {
        return widgets.choiceList(player, "INPUT.Choice", stations).header(() -> "Radio").label(Station::name);
    }

    private Lines lastDrawn() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue();
    }

    @Test
    void itComesInWithItsCountAndShowsTheSelectedEntry() {
        ChoiceList<Station> list = list().count().overlay(s -> Overlay.text(s.favourite() ? "*" : null));
        ScreenStack.of(player).push(list);
        Lines lines = lastDrawn();
        assertThat(lines.line0).isEqualTo("Radio");
        assertThat(lines.overlay0).isEqualTo(" 1 " + TEXTS.text("OF") + " 3");
        assertThat(lines.line1).isEqualTo("One");
        assertThat(lines.overlay1).isEqualTo("*");
        assertThat(lines.transition).isEqualTo(Transition.PUSH_LEFT);
        assertThat(list.parentMode()).isEqualTo("home");
    }

    @Test
    void upAndDownMoveAndWrap_andTellOnChange() {
        List<Station> changed = new ArrayList<>();
        ChoiceList<Station> list = list().onChange(changed::add);
        ScreenStack.of(player).push(list);
        list.button("down");
        assertThat(list.selected().name()).isEqualTo("Two");
        assertThat(lastDrawn().transition).isEqualTo(Transition.PUSH_DOWN);
        list.button("up");
        list.button("up");
        assertThat(list.selected().name()).isEqualTo("Three");
        assertThat(changed).extracting(Station::name).containsExactly("Two", "One", "Three");
    }

    @Test
    void noWrapBumpsAtTheEnds() {
        ChoiceList<Station> list = list().noWrap(true);
        ScreenStack.of(player).push(list);
        list.button("up");
        assertThat(list.index()).isZero();
        verify(display).bumpUp();
    }

    @Test
    void anEmptyListSaysSo() {
        ScreenStack.of(player).push(widgets.choiceList(player, "INPUT.Choice", List.<Station>of()).header(() -> "Radio"));
        assertThat(lastDrawn().line1).isEqualTo(TEXTS.text("EMPTY"));
    }

    @Test
    void aLongHeaderIsCut() {
        ScreenStack.of(player).push(list().header(() -> "A header far too long for this display of 32 characters"));
        String line1 = lastDrawn().line0;
        assertThat(line1).endsWith("...").hasSizeLessThanOrEqualTo(32);
    }

    @Test
    void rightBumpsWithoutOnRight_leftGoesBack_blockPopBumps() {
        ChoiceList<Station> list = list();
        ScreenStack.of(player).push(list);
        list.button("exit_right");
        verify(display).bumpRight();

        list.blockPop(true).button("exit_left");
        verify(display).bumpLeft();
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Choice");

        list.blockPop(false).button("exit_left");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("home");
    }

    /** Perl: Input::Choice's own exit pops with popMode, which enters the mode below again */
    @Test
    void anotherExitGoesBack_andTheScreenBelowIsEnteredAgain() {
        List<Screen.Move> entered = new java.util.ArrayList<>();
        ScreenStack.of(player).push(new Screen() {
            @Override
            public String name() {
                return "menu";
            }

            @Override
            public void entered(Move how) {
                entered.add(how);
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        });
        ChoiceList<Station> list = list();
        ScreenStack.of(player).push(list);
        list.button("exit_other");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("menu");
        assertThat(entered).containsExactly(Screen.Move.PUSH, Screen.Move.POP);
    }

    @Test
    void onRightAndOnExitGetTheSelectedEntry() {
        List<String> calls = new ArrayList<>();
        ChoiceList<Station> list = list().onRight(s -> calls.add("right " + s.name()));
        ScreenStack.of(player).push(list);
        list.button("down");
        list.button("exit_right");
        list.onExit((s, exit) -> calls.add(exit + " " + s.name()));
        list.button("exit_left");
        assertThat(calls).containsExactly("right Two", "left Two");
    }

    @Test
    void playGoesToOnPlayWithItsArgument_elsePassbackToTheScreenBelow() {
        List<String> calls = new ArrayList<>();
        ChoiceList<Station> list = list().onAdd((s, arg) -> calls.add("add " + s.name() + " " + arg));
        ScreenStack.of(player).push(list);
        list.button("add_single");
        assertThat(calls).containsExactly("add One single");

        list.button("play");
        verify(buttons).passback(player, "home");
    }

    @Test
    void withoutPlayButtonsPlayIsNotTheLists() {
        ChoiceList<Station> list = list().withoutPlayButtons();
        ScreenStack.of(player).push(list);
        assertThat(list.button("play")).isFalse();
        verify(buttons, never()).passback(any(), any());
    }

    @Test
    void aPushedListSelectsItsInitialOrRememberedEntry() {
        ScreenStack.of(player).push(list().initial(s -> s.name().equals("Three")));
        assertThat(lastDrawn().line1).isEqualTo("Three");

        ChoiceList<Station> remembering = list().remember("radio", Station::name);
        ScreenStack.of(player).push(remembering);
        remembering.button("down");
        ScreenStack.of(player).push(list().remember("radio", Station::name));
        assertThat(lastDrawn().line1).isEqualTo("Two");
    }

    @Test
    void aNumberKeyJumpsToThePosition_inASortedListToTheLetter() {
        ChoiceList<Station> list = list();
        ScreenStack.of(player).push(list);
        list.button("numberScroll_3");
        assertThat(list.index()).isEqualTo(2);
        list.button("numberScroll_1");
        assertThat(list.index()).isZero();

        // 8 is T U V: "Three" and "Two" start with T, the first is taken
        ChoiceList<Station> sorted = widgets.choiceList(player, "INPUT.Choice",
                List.of(new Station("One", false), new Station("Three", false), new Station("Two", false)))
                .label(Station::name).sorted(Station::name);
        ScreenStack.of(player).push(sorted);
        sorted.button("numberScroll_8");
        assertThat(sorted.index()).isEqualTo(1);
    }

    @Test
    void itemIsWhatTheCreatorMakesOfTheSelectedEntry() {
        ChoiceList<Station> list = list().playable(station -> Optional.of(Playable.audio("http://radio/" + station.name(),
                station.name())));
        ScreenStack.of(player).push(list);
        list.button("down");
        assertThat(list.item()).map(Playable::url).hasValue("http://radio/Two");
        assertThat(list().item()).isEmpty();
    }
}
