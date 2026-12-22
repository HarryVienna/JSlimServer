package net.haraldkreuzer.jslimserver.screen.widget;

import java.util.Optional;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.GraphicsDisplay;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The slider bar (Perl: Slim::Buttons::Input::Bar) on a real Player with a mocked display */
class SliderTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Buttons buttons = mock(Buttons.class);
    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
    private Player player;
    private Widgets widgets;

    @BeforeEach
    void setUp() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        widgets = new Widgets(buttons, mock(PlayerSettingsService.class), mailboxes, null, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.displayWidth()).thenReturn(320);
        when(display.sliderBar(anyInt(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean(), any())).thenReturn("bar");
        ScreenStack.of(player).push(new Screen() {
            @Override
            public String name() {
                return "settings";
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        });
    }

    private Slider volume(double value) {
        return widgets.slider(player, "INPUT.Bar").range(() -> 0, () -> 100, () -> 0, 1).value(value)
                .header(v -> "Volume (" + (int) v + ")");
    }

    private Lines lastDrawn() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue();
    }

    @Test
    void itComesInAtItsValue() {
        Slider slider = volume(40);
        ScreenStack.of(player).push(slider);
        assertThat(slider.index()).isEqualTo(40);
        assertThat(lastDrawn().line0).isEqualTo("Volume (40)");
        assertThat(lastDrawn().transition).isEqualTo(Transition.PUSH_LEFT);
        assertThat(slider.parentMode()).isEqualTo("settings");
    }

    /** Perl: Input::Bar lines — on a graphic display without midpoint and cursor the bar is the simpleSliderBar */
    @Test
    void onAGraphicDisplayWithoutMidpointTheBarIsABitmap() {
        GraphicsDisplay graphics = mock(GraphicsDisplay.class);
        byte[] bits = {1, 2, 3, 4};
        when(graphics.displayWidth()).thenReturn(320);
        when(graphics.simpleSliderBar(320, 40, 1)).thenReturn(Optional.of(bits));
        Lines lines = volume(40).lines(graphics, Transition.CUT);
        assertThat(lines.line0).isEqualTo("Volume (40)");
        assertThat(lines.line1).isNull();
        assertThat(lines.bits).isSameAs(bits);
    }

    @Test
    void aMidpointKeepsTheBarAsSymbols() {
        Slider balance = widgets.slider(player, "INPUT.Bar").range(() -> 0, () -> 200, () -> 100, 1).value(120);
        GraphicsDisplay graphics = mock(GraphicsDisplay.class);
        when(graphics.displayWidth()).thenReturn(320);
        when(graphics.sliderBar(anyInt(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean(), any())).thenReturn("bar");
        Lines lines = balance.lines(graphics, Transition.CUT);
        assertThat(lines.line1).isEqualTo("bar");
        assertThat(lines.bits).isNull();
    }

    @Test
    void aValueBetweenTheStepsIsKept_noValueStartsAtTheIndex() {
        Slider between = widgets.slider(player, "INPUT.Bar").range(() -> 0, () -> 10, () -> 0, 2.5).value(3);
        ScreenStack.of(player).push(between);
        assertThat(between.index()).isEqualTo(2);
        assertThat(between.value()).isEqualTo(3);

        Slider unset = widgets.slider(player, "INPUT.Bar").range(() -> 0, () -> 10, () -> 0, 2.5).value(Double.NaN)
                .index(3);
        ScreenStack.of(player).push(unset);
        assertThat(unset.value()).isEqualTo(7.5);
    }

    @Test
    void upAndDownMoveByAStep_andTellTheChange() {
        List<Slider.Change> changes = new ArrayList<>();
        Slider slider = volume(40).onChange(changes::add);
        ScreenStack.of(player).push(slider);
        slider.button("up");
        slider.button("down");
        slider.button("down");
        assertThat(changes).containsExactly(new Slider.Change(41, 1, true), new Slider.Change(40, 1, false),
                new Slider.Change(39, 1, false));
    }

    /** Default.map [common] arrow_up.repeat = up_repeat: a held arrow keeps moving the slider (Perl: getFunction) */
    @Test
    void theHeldArrowsMoveItToo() {
        List<Slider.Change> changes = new ArrayList<>();
        Slider slider = volume(40).onChange(changes::add);
        ScreenStack.of(player).push(slider);
        assertThat(slider.button("up_repeat")).isTrue();
        assertThat(slider.button("down_repeat")).isTrue();
        assertThat(changes).extracting(Slider.Change::value).containsExactly(41.0, 40.0);
    }

    @Test
    void atTheEndsNothingHappens() {
        List<Slider.Change> changes = new ArrayList<>();
        Slider slider = volume(100).onChange(changes::add);
        ScreenStack.of(player).push(slider);
        slider.button("up");
        assertThat(changes).isEmpty();
    }

    @Test
    void aHeldButtonMovesByTheRepeatCount_andStopsAtTheMiddle() {
        Slider bass = widgets.slider(player, "INPUT.Bar").range(() -> -50, () -> 50, () -> 0, 1).value(-3);
        ScreenStack.of(player).push(bass);
        IrState.of(player).setLastTime(10.5);   // held (the hold started at 0)
        when(buttons.repeatCount(player, 50, 8)).thenReturn(5);
        bass.button("up");
        assertThat(bass.value()).isZero();
        verify(buttons).resetHoldStart(player);
    }

    @Test
    void anOutsideChangeIsFollowed() {
        double[] outside = {40};
        Slider slider = volume(40).tracking(() -> outside[0]);
        ScreenStack.of(player).push(slider);
        outside[0] = 70;
        slider.button("up");
        assertThat(slider.value()).isEqualTo(71);
    }

    @Test
    void theScreenIsDrawnAtMostEvery50ms() {
        Slider slider = volume(40);
        ScreenStack.of(player).push(slider);
        slider.button("up");
        slider.button("up");
        assertThat(timers).hasSize(1);
        timers.removeFirst().run();
        assertThat(lastDrawn().line0).isEqualTo("Volume (42)");
    }

    @Test
    void exits() {
        List<String> calls = new ArrayList<>();
        Slider slider = volume(40);
        ScreenStack.of(player).push(slider);
        slider.button("exit_right");
        verify(display).bumpRight();
        slider.button("exit_left");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("settings");

        Slider withCallback = volume(40).onExit((value, exit) -> calls.add(exit + " " + value.intValue()));
        ScreenStack.of(player).push(withCallback);
        withCallback.button("exit_passback");
        assertThat(calls).containsExactly("passback 40");
        verify(buttons).passback(player, "INPUT.Bar");
    }
}
