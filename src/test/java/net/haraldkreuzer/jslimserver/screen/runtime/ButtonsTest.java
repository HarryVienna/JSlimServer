package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.ButtonMap;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.IrCodes;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteFiles;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteSetup;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The button handling of Slim::Hardware::IR on a real Player: codes → functions of the screen shown, repeat, hold,
 * single and double press, the front panel, the knob, with its real ScreenStack. The timers are caught and fired by
 * hand.
 */
class ButtonsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    // Slim_Devices_Remote.ir
    private static final String VOLUP = "7689807F";
    private static final String PLAY = "768910EF";
    private static final String PAUSE = "768920DF";

    private final List<Runnable> timers = new ArrayList<>();
    private final List<Object> events = new ArrayList<>();
    private final List<DeviceFrame> sent = new ArrayList<>();
    /** The functions run, as "screen:function" */
    private final List<String> executed = new ArrayList<>();
    private final Buttons.ScreenWakeup screenSavers = mock(Buttons.ScreenWakeup.class);
    private final Buttons.FallbackButtons commonFunctions = mock(Buttons.FallbackButtons.class);
    private Player player;
    private Buttons buttons;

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
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));

        buttons = new Buttons(new RemoteFiles(TestTexts.TRANSLATIONS), settings, mailboxes, events::add, screenSavers, commonFunctions);
        player = new Players().connect(ID, TestDevice.to(sent::add), DeviceProfile.CLIENT, "0");
        show("home");
        buttons.connected(player);
    }

    /** A screen that runs every function, noting it */
    private Screen recording(String name) {
        return new Screen() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean button(String function) {
                executed.add(name + ":" + function);
                return true;
            }
        };
    }

    /** These screens on the stack, the last one shown */
    private void show(String... names) {
        ScreenStack.of(player).set(recording(names[0]));
        for (int i = 1; i < names.length; i++) ScreenStack.of(player).push(recording(names[i]));
    }

    /** A set of codes and a map of its own instead of the files */
    private void remote(Map<String, String> codes, Map<String, Map<String, String>> map) {
        IrState.of(player).setRemote(new RemoteSetup(List.of(new IrCodes("test", codes)), List.of(new ButtonMap("test", map))));
    }

    private void fireTimers() {
        List<Runnable> due = new ArrayList<>(timers);
        timers.clear();
        due.forEach(Runnable::run);
    }

    // =================================================================================================================
    // Codes → functions
    // =================================================================================================================

    @Test
    void theRemoteFilesGiveTheFunction() {
        // Slim_Devices_Remote.ir volup = 7689807f, Default.map [common] volup = volume
        buttons.processIr(player, VOLUP, 1.0);
        assertThat(executed).containsExactly("home:volume");
        assertThat(IrState.of(player).getLastButton()).isEqualTo("volup");
        assertThat(IrState.of(player).getLastFunction()).isEqualTo("volume");
    }

    @Test
    void theModeComesBeforeItsClassAndCommon() {
        remote(Map.of("01", "up"), Map.of("common", Map.of("up", "common_up"), "browse", Map.of("up", "class_up"),
                "BROWSE.album", Map.of("up", "mode_up")));
        show("BROWSE.album");
        buttons.processIr(player, "01", 1.0);
        show("BROWSE.artist");
        buttons.processIr(player, "01", 3.0);
        show("other");
        buttons.processIr(player, "01", 5.0);
        assertThat(executed).containsExactly("BROWSE.album:mode_up", "BROWSE.artist:class_up",
                "other:common_up");
    }

    @Test
    void anInputWidgetUsesTheModeThatOpenedIt() {
        remote(Map.of("01", "play"), Map.of("browsedb", Map.of("play", "play_0"), "common", Map.of("play", "play")));
        show("browsedb", "INPUT.List");
        buttons.processIr(player, "01", 1.0);
        assertThat(executed).containsExactly("INPUT.List:play_0");
    }

    /** Default.map [off] play.single = modefunction_off->play: the off screen's own play, through the common functions */
    @Test
    void playWhileOffIsTheModeFunctionOfTheOffScreen() {
        show("off");
        buttons.processIr(player, PLAY, 1.0);
        fireTimers();
        assertThat(executed).containsExactly("off:modefunction_off->play");
    }

    @Test
    void anUnknownCodeIsReportedAndRunsNothing() {
        buttons.processIr(player, "DEADBEEF", 1.0);
        assertThat(executed).isEmpty();
        assertThat(events).containsExactly(new PlayerEvent.UnknownIr(ID,"DEADBEEF", 1.0));
    }

    @Test
    void theNullRepeatAndADuplicateTimestampAreIgnored() {
        buttons.processIr(player, "00000000", 1.0);
        buttons.processIr(player, VOLUP, 1.0);
        buttons.processIr(player, VOLUP, 1.0);
        assertThat(executed).containsExactly("home:volume");
    }

    // =================================================================================================================
    // Repeat, hold, single and double press
    // =================================================================================================================

    @Test
    void aShortPressIsASingleWhenTheReleaseCheckFires() {
        // Default.map [common] play.single = play — nothing on the press itself
        buttons.processIr(player, PLAY, 1.0);
        assertThat(executed).isEmpty();
        fireTimers();
        assertThat(executed).containsExactly("home:play");
        assertThat(IrState.of(player).getLastButton()).isEqualTo("play.single");
    }

    @Test
    void aSecondPressBeforeTheCheckIsADouble() {
        remote(Map.of("01", "play"), Map.of("common", Map.of("play.single", "single", "play.double", "double")));
        buttons.processIr(player, "01", 1.0);
        // released and pressed again: a new press (more than the repeat time later) fires the pending check
        buttons.processIr(player, "01", 1.2);
        assertThat(executed).containsExactly("home:double");
    }

    @Test
    void aHeldButtonRepeatsAndHoldsOnce() {
        // Default.map: volup.repeat = volume, pause.hold = stop
        buttons.processIr(player, VOLUP, 1.0);
        buttons.processIr(player, VOLUP, 1.1);
        assertThat(executed).containsExactly("home:volume", "home:volume");

        executed.clear();
        for (int i = 0; i <= 12; i++) buttons.processIr(player, PAUSE, 10.0 + i * 0.1);
        assertThat(executed).containsOnlyOnce("home:stop");
        assertThat(IrState.of(player).holdTime()).isCloseTo(1.2, Offset.offset(1e-9));
    }

    @Test
    void aCodeOfAnotherButtonWithinTheMinimumTimeIsDropped() {
        buttons.processIr(player, VOLUP, 1.0);
        buttons.processIr(player, PLAY, 1.05);
        assertThat(executed).containsExactly("home:volume");
    }

    // =================================================================================================================
    // Front panel and knob
    // =================================================================================================================

    @Test
    void theFrontPanelSendsDownAndUp() {
        remote(Map.of("10", "preset_1.down", "11", "preset_1.up"),
                Map.of("common", Map.of("preset_1", "down", "preset_1.single", "single", "preset_1.hold", "hold",
                        "preset_1.hold_release", "hold_release")));
        buttons.processIr(player, "10", 1.0);
        buttons.processIr(player, "11", 1.2);
        assertThat(executed).containsExactly("home:down", "home:single");

        // held: the hold timer fires, the release after the hold time is a hold_release
        executed.clear();
        buttons.processIr(player, "10", 5.0);
        fireTimers();
        buttons.processIr(player, "11", 6.5);
        assertThat(executed).containsExactly("home:down", "home:hold", "home:hold_release");
    }

    @Test
    void theSameDownAgainIsARepeat() {
        // Perl: $dir eq 'down' && $irCodeBytes eq $client->lastircodebytes → repeat
        remote(Map.of("10", "arrow_down.down"),
                Map.of("common", Map.of("arrow_down", "down", "arrow_down.repeat", "repeat")));
        buttons.processIr(player, "10", 1.0);
        buttons.processIr(player, "10", 1.2);
        assertThat(executed).containsExactly("home:down", "home:repeat");
    }

    @Test
    void aSpinningKnobRepeatsWithItsVelocity() {
        // Front_Panel.ir knob_right = 0001005b
        remote(Map.of("0001005B", "knob_right", VOLUP, "volup"), Map.of("common", Map.of("knob_right", "right",
                "knob_right.repeat", "right_fast", "volup", "volume")));
        buttons.processIr(player, "0001005B", 1.0);
        buttons.processIr(player, "0001005B", 1.1);
        assertThat(executed).containsExactly("home:right", "home:right_fast");
        IrState.Knob knob = IrState.of(player).getKnob();
        assertThat(knob.event()).isTrue();
        assertThat(knob.velocity()).isCloseTo(10, Offset.offset(1e-6));

        // any other button resets the knob
        buttons.processIr(player, VOLUP, 5.0);
        assertThat(IrState.of(player).getKnob().event()).isFalse();
        assertThat(IrState.of(player).getKnob().velocity()).isZero();
    }

    @Test
    void theKnobFrameOfTheTransporter() {
        IrState.of(player).setKnobSync(3);
        buttons.received(player, new ClientFrame.Knob(1000, 7, 2));
        assertThat(executed).isEmpty();

        buttons.received(player, new ClientFrame.Knob(2000, 7, 3));
        assertThat(executed).containsExactly("home:knob");
        assertThat(IrState.of(player).getKnobPosition()).isEqualTo(7);
        assertThat(sent).extracting(DeviceFrame::op).containsExactly("knoa");
    }

    // =================================================================================================================
    // executeButton and the helpers of the screens
    // =================================================================================================================

    @Test
    void aButtonWithoutTimeWakesTheScreensAndStartsTheHoldAnew() {
        buttons.processIr(player, VOLUP, 1.0);
        buttons.press(player, "sleep", null, null, true);
        assertThat(executed).endsWith("home:sleep");
        verify(screenSavers).wakeup(player, "sleep");
        assertThat(IrState.of(player).getLastTime()).isZero();
        assertThat(IrState.of(player).holdTime()).isZero();
    }

    @Test
    void deadAndBrightnessDoNotCountAsActivity() {
        buttons.press(player, "dead", 1.0, null, true);
        buttons.press(player, "brightness_toggle", 1.0, null, true);
        verifyNoInteractions(screenSavers);
    }

    @Test
    void resendButtonRunsTheLastButtonInTheScreenShownNow() {
        remote(Map.of("10", "arrow_left.down"), Map.of("common", Map.of("arrow_left", "left")));
        buttons.processIr(player, "10", 1.0);
        show("playlist");
        buttons.resendButton(player);
        assertThat(executed).containsExactly("home:left", "playlist:left");
    }

    @Test
    void repeatCountFollowsTheHoldTime() {
        // held for 1 s, the last interval 0.1 s: at 10 per second one step
        buttons.processIr(player, VOLUP, 1.0);
        for (int i = 1; i <= 10; i++) buttons.processIr(player, VOLUP, 1.0 + i * 0.1);
        assertThat(buttons.repeatCount(player, 10, 0)).isEqualTo(1);
        assertThat(buttons.repeatCount(player, 0, 0)).isZero();
    }
}
