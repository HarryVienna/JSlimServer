package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The volume screen (Perl: Slim::Buttons::Volume) on a real Player with a mocked display */
class VolumeScreenTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Display display = mock(Display.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final Buttons buttons = mock(Buttons.class);
    private final List<Runnable> timers = new ArrayList<>();
    private Player player;
    private VolumeScreen volume;

    @BeforeEach
    void setUp() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        PlayerSettings defaults = PlayerSettings.defaults(DeviceProfile.CLIENT);
        when(settings.get(PlayerSettings.AREA, ID))
                .thenReturn(defaults.withAudio(defaults.audio().withVolume(40)));
        volume = new VolumeScreen(new Widgets(buttons, settings, mailboxes, null, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS), control, settings, mailboxes,
                buttons, TestTexts.TRANSLATIONS);
        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.displayWidth()).thenReturn(320);
        when(display.sliderBar(anyInt(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean(), any())).thenReturn("bar");
        ScreenStack.of(player).push(screen("playlist"));
    }

    private static Screen screen(String name) {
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

    @Test
    void itShowsTheVolume_andRunsTheOpeningButtonAgain() {
        IrState.of(player).setLastButton("volup");
        volume.open(player, Duration.ofSeconds(1));
        assertThat(ScreenStack.of(player).mode()).isEqualTo(VolumeScreen.NAME);
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        assertThat(lines.getValue().line0).isEqualTo(TEXTS.text("VOLUME") + " (40)");
        verify(buttons).press(player, "volup", 0.0, null, false);
    }

    @Test
    void upChangesTheVolumeByOne() {
        volume.open(player, Duration.ofSeconds(1));
        ScreenStack.of(player).top().orElseThrow().button("up");
        verify(control).execute(ID,new PlayerCommand.SetVolume(1, true));
        ScreenStack.of(player).top().orElseThrow().button("down");
        verify(control).execute(ID,new PlayerCommand.SetVolume(-1, true));
    }

    @Test
    void itClosesWhenNoButtonCameForTheTimeout() {
        volume.open(player, Duration.ofSeconds(1));
        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0);
        timers.removeFirst().run();
        assertThat(ScreenStack.of(player).mode()).isEqualTo(VolumeScreen.NAME);   // checks again

        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0 - 2);
        timers.removeFirst().run();
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
    }

    @Test
    void leftClosesIt_andAScreensaverBelow() {
        ScreenStack.of(player).push(screen("screensaver"));
        volume.open(player, Duration.ofSeconds(1));
        ScreenStack.of(player).top().orElseThrow().button("exit_left");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
    }

    @Test
    void passbackClosesIt_andRunsTheButtonBelow() {
        volume.open(player, Duration.ofSeconds(1));
        ScreenStack.of(player).top().orElseThrow().button("exit_passback");
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
        verify(buttons).passback(player, "playlist");
        verify(control, never()).execute(any(), any());
    }

    @Test
    void theVolumeText() {
        assertThat(VolumeScreen.volumeText(player, 0, TestTexts.TRANSLATIONS)).isEqualTo(" (" + TEXTS.text("MUTED") + ")");
        assertThat(VolumeScreen.volumeText(player, 55, TestTexts.TRANSLATIONS)).isEqualTo(" (55)");
    }
}
