package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerForgetting;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A player goes to another server (Perl: Commands clientConnectCommand) */
class ServerSwitchTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");

    private final List<DeviceFrame> frames = new ArrayList<>();
    private final List<Runnable> timers = new ArrayList<>();
    private final List<Duration> delays = new ArrayList<>();
    private final PlayerControl control = mock(PlayerControl.class);
    private final PlayerForgetting forgetting = mock(PlayerForgetting.class);
    private final ServerSwitch serverSwitch;

    ServerSwitchTest() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            delays.add(call.getArgument(1));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        serverSwitch = new ServerSwitch(control, mailboxes, forgetting);
    }

    private Player boom() {
        return new Players().connect(ID, TestDevice.to(frames::add), DeviceProfiles.of(10, 60, ID, ""), "60");
    }

    @Test
    void thePlayerStops_isToldTheAddress_andIsForgottenWhenItHasGone() {
        Player boom = boom();
        assertThat(serverSwitch.connect(boom, "192.168.1.30")).isTrue();
        InOrder order = inOrder(control);
        order.verify(control).execute(ID, new PlayerCommand.Stop());
        DeviceFrame serv = frames.getLast();
        assertThat(serv.op()).isEqualTo("serv");
        assertThat(serv.payload()).containsExactly(192, 168, 1, 30);
        assertThat(delays).containsExactly(ServerSwitch.FORGET_AFTER);
        timers.getFirst().run();
        verify(forgetting).forget(ID);
    }

    @Test
    void noAddress_orMysqueezebox_isNoServerToGoTo() {
        Player boom = boom();
        assertThat(serverSwitch.connect(boom, "")).isFalse();
        assertThat(serverSwitch.connect(boom, "www.mysqueezebox.com")).isFalse();
        assertThat(serverSwitch.connect(boom, "no-such-host.invalid")).isFalse();
        verifyNoInteractions(control);
        assertThat(timers).isEmpty();
    }

    /** Perl: hasServ — only Squeezebox2 and its descendants */
    @Test
    void aPlayerWithoutServCannotGo() {
        Player client = new Players().connect(ID, TestDevice.to(frames::add), DeviceProfile.CLIENT, "0");
        assertThat(ServerSwitch.can(client)).isFalse();
        assertThat(serverSwitch.connect(client, "192.168.1.30")).isFalse();
        assertThat(frames).isEmpty();
        assertThat(ServerSwitch.can(boom())).isTrue();
    }
}
