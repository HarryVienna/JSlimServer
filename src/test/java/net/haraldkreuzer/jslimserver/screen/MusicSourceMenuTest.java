package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.KnownServers;
import net.haraldkreuzer.jslimserver.core.slimproto.KnownServers.Server;
import net.haraldkreuzer.jslimserver.core.slimproto.ServerSwitch;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The music source on a player's display (Perl: MUSICSOURCE of Slim::Buttons::Settings) */
class MusicSourceMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:02");
    private static final Server SELF = new Server("Raspberry", "192.168.1.20", 9000, "self", "9.0.0");
    private static final Server THINKPAD = new Server("ThinkPad", "192.168.1.30", 9000, "abc", "8.3.0");

    private final KnownServers servers = mock(KnownServers.class);
    private final ServerSwitch serverSwitch = mock(ServerSwitch.class);
    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
    private final MusicSourceMenu menu;
    private final Player player;

    MusicSourceMenuTest() {
        PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
        when(settingsService.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        Widgets widgets = new Widgets(mock(Buttons.class), settingsService, mailboxes, store, TestTexts.TRANSLATIONS,
                TestTexts.DATE_FORMATS);
        when(servers.all()).thenReturn(List.of(SELF, THINKPAD));
        when(servers.isSelf(SELF)).thenReturn(true);
        menu = new MusicSourceMenu(widgets, servers, serverSwitch, mailboxes, TestTexts.TRANSLATIONS);

        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.symbols(anyString())).thenReturn(">");
        when(display.displayWidth()).thenReturn(320);
        when(display.measureText(anyString(), anyInt())).thenReturn(10);
        ScreenStack.of(player).push(Screen.NONE);
        ScreenStack.of(player).push(menu.screen(player));
    }

    @SuppressWarnings("unchecked")
    private ChoiceList<Server> list() {
        return (ChoiceList<Server>) ScreenStack.of(player).top().orElseThrow();
    }

    @Test
    void theServersByName_thisOneSelected() {
        assertThat(list().items()).containsExactly(SELF, THINKPAD);
        assertThat(list().selected()).isEqualTo(SELF);
    }

    /** Perl: switchServer — is_self: bumpRight */
    @Test
    void thisServerOnlyBumps() {
        list().button("exit_right");
        verify(display).bumpRight();
        assertThat(timers).isEmpty();
    }

    /** Perl: switchServer — the message, a second later connect, if the list is still shown */
    @Test
    void anotherServer_theMessage_thenThePlayerGoesThere() {
        list().button("down");
        list().button("exit_right");
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().line).containsExactly(TestTexts.TRANSLATIONS.text("MUSICSOURCE"),
                TestTexts.TRANSLATIONS.text("SQUEEZEBOX_SERVER_CONNECTING", "ThinkPad"));
        verify(serverSwitch, never()).connect(any(), any());
        timers.getFirst().run();
        verify(serverSwitch).connect(player, "192.168.1.30");
    }

    @Test
    void leftBeforeTheSecond_thePlayerStays() {
        list().button("down");
        list().button("play");
        list().button("exit_left");
        timers.getFirst().run();
        verify(serverSwitch, never()).connect(any(), any());
    }
}
