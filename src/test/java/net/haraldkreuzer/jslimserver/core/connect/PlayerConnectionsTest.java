package net.haraldkreuzer.jslimserver.core.connect;

import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.TestStreamDevices;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.Connection;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceSettings;
import net.haraldkreuzer.jslimserver.core.slimproto.SlimProtoServer;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevices;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.firmware.FirmwareUpdate;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playbacks;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Displays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * The life of a connection (Perl: Slimproto.pm _hello_handler, the message handlers, slimproto_close): the frames go
 * into the player's mailbox in order; the byte layouts are tested in FrameDecoderTest, the buttons in core.screen
 * ButtonsTest.
 */
class PlayerConnectionsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Players players = new Players();
    private final StreamDevices streamDevices = mock(StreamDevices.class);
    private final StreamDevice stream = mock(StreamDevice.class);
    private final PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
    private final ScreenSession screens = mock(ScreenSession.class);
    private final AlarmClock alarmClock = mock(AlarmClock.class);
    private final FirmwareUpdate firmwareUpdate = mock(FirmwareUpdate.class);
    private final Displays displays = mock(Displays.class);
    private final List<Object> events = new CopyOnWriteArrayList<>();

    private PlayerConnections connections;

    @BeforeEach
    void setUp() {
        when(streamDevices.attach(any())).thenAnswer(invocation -> {
            Player player = invocation.getArgument(0);
            TestStreamDevices.attach(player, stream);
            return stream;
        });
        when(displays.attach(any())).thenReturn(mock(Display.class));
        when(playerSettings.get(eq(PlayerSettings.AREA), any()))
                .thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        connections = new PlayerConnections(0, "", false, mock(SlimProtoServer.class), mailboxes, players, streamDevices,
                mock(Playbacks.class), displays, playerSettings, mock(DeviceSettings.class), events::add,
                screens, alarmClock, mock(LineIn.class),
                mock(PlayerControl.class), firmwareUpdate,
                new ServerHost(mock(SettingsStore.class), "", 9000, Optional.empty()));
    }

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    @Test
    void theHeloOfANewPlayer() {
        Connection connection = connection();
        received(connection, helo(12));

        Player player = players.connected(ID).orElseThrow();
        assertThat(player.profile().model()).isEqualTo("squeezeplay");
        assertThat(events).containsExactly(new PlayerEvent.Connected(ID));
        verify(playerSettings).open(ID);
        verify(screens).connected(player, true);
        verify(firmwareUpdate).connected(player);
    }

    @Test
    void aKnownPlayerOnANewConnection_theOldOneClosesWithoutDisconnect() {
        Connection first = connection();
        received(first, helo(12));
        Connection second = connection();
        received(second, helo(12));

        verify(first).close();
        assertThat(events).containsExactly(new PlayerEvent.Connected(ID), new PlayerEvent.Reconnected(ID));
        verify(alarmClock, never()).forget(any());
    }

    @Test
    void aKnownPlayerAsAnotherKindOfDeviceIsNew() {
        Connection first = connection();
        received(first, helo(12));
        Connection second = connection();
        received(second, helo(4));

        // Perl: forgetClient — the old connection closes, alarms and settings of the other device go
        verify(first).close();
        verify(alarmClock).forget(ID);
        verify(playerSettings).forget(ID);
        // closing the old reader later must not disconnect the new player
        when(first.isOpen()).thenReturn(false);
        connections.connectionClosed(first);
        mailboxes.of(ID).call(() -> null);
        assertThat(events).containsExactly(new PlayerEvent.Connected(ID), new PlayerEvent.Connected(ID));
        assertThat(players.connected(ID)).isPresent();
        assertThat(players.of(ID).orElseThrow().profile().model()).isNotEqualTo("squeezeplay");
    }

    @Test
    void anUnknownDeviceIsNoPlayer() {
        Connection connection = connection();
        received(connection, helo(99));
        verify(connection).close();
        assertThat(players.of(ID)).isEmpty();
        assertThat(events).isEmpty();
    }

    @Test
    void theButtonsGoToTheScreens() {
        Connection connection = connection();
        received(connection, helo(12));
        ClientFrame ir = new ClientFrame.Ir(1, "7689807f");
        received(connection, ir);
        verify(screens).receivedInput(players.of(ID).orElseThrow(), ir);
    }

    @Test
    void theStatAndTheDisconnectGoToTheStreamDevice() {
        Connection connection = connection();
        received(connection, helo(12));
        ClientFrame.Stat stat = stat();
        ClientFrame.Disconnect disco = new ClientFrame.Disconnect(0);
        received(connection, stat);
        received(connection, disco);
        verify(stream).stat(stat);
        verify(stream).disconnected(disco);
    }

    @Test
    void framesOfAClosedConnectionAreDropped() {
        Connection connection = connection();
        when(connection.isOpen()).thenReturn(false);
        received(connection, stat());
        verify(connection, never()).close();
    }

    @Test
    void aFrameBeforeTheHeloClosesTheConnection() {
        Connection connection = connection();
        received(connection, stat());
        verify(connection).close();
    }

    @Test
    void theCloseDisconnectsThePlayer() {
        Connection connection = connection();
        received(connection, helo(12));
        when(connection.isOpen()).thenReturn(false);
        connections.connectionClosed(connection);
        mailboxes.of(ID).call(() -> null);

        assertThat(players.connected(ID)).isEmpty();
        assertThat(events).containsExactly(new PlayerEvent.Connected(ID), new PlayerEvent.Disconnected(ID));
    }

    /** As from the connection's reader thread, then waits for the player's mailbox */
    private void received(Connection connection, ClientFrame frame) {
        connections.frameReceived(connection, frame);
        mailboxes.of(ID).call(() -> null);
    }

    /** An open connection of the player (the server set its id at the HELO) */
    private static Connection connection() {
        Connection connection = mock(Connection.class);
        when(connection.isOpen()).thenReturn(true);
        when(connection.playerId()).thenReturn(ID);
        return connection;
    }

    private static ClientFrame.Helo helo(int deviceId) {
        return new ClientFrame.Helo(deviceId, 0, ID, null, false, false, 0, 0, null, "");
    }

    private static ClientFrame.Stat stat() {
        return new ClientFrame.Stat("STMt", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 53);
    }
}
