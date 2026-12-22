package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The players the server knows, from their HELO on. */
class PlayersTest {

    private static final PlayerId BOOM_ID = PlayerId.of("00:04:20:1f:67:9a");
    private static final PlayerId SOFTSQUEEZE_ID = PlayerId.of("8f:a6:61:1a:0e:39");
    private static final DeviceProfile BOOM = DeviceProfiles.of(10, 60, BOOM_ID, "");
    private static final DeviceProfile SOFTSQUEEZE = DeviceProfiles.of(3, 2, SOFTSQUEEZE_ID, "");

    private final Players players = new Players();
    private final List<DeviceFrame> frames = new ArrayList<>();

    /** A connection from this address; what it sends goes to {@link #frames} */
    private DeviceConnection connection(String address, int port) {
        DeviceConnection connection = mock(DeviceConnection.class);
        when(connection.remoteAddress()).thenReturn(new InetSocketAddress(address, port));
        when(connection.isOpen()).thenReturn(true);
        doAnswer(call -> frames.add(new DeviceFrame(call.getArgument(0), call.getArgument(1))))
                .when(connection).send(any(), any());
        return connection;
    }

    @Test
    void theHeloMakesThePlayer() {
        DeviceConnection connection = connection("192.168.0.70", 19172);
        Player player = players.connect(BOOM_ID, connection, BOOM, "60");

        assertThat(players.of(BOOM_ID)).containsSame(player);
        assertThat(players.connected(BOOM_ID)).containsSame(player);
        assertThat(player.profile()).isEqualTo(BOOM);
        assertThat(player.revision()).isEqualTo("60");
        assertThat(player.remoteAddress()).hasValue(new InetSocketAddress("192.168.0.70", 19172));

        player.send("grfb", new byte[]{0, 3});
        assertThat(frames).extracting(DeviceFrame::op).containsExactly("grfb");
    }

    @Test
    void aReconnectKeepsThePlayerAndAnOldConnectionDoesNotDisconnectIt() {
        DeviceConnection old = connection("192.168.0.70", 19172);
        Player player = players.connect(BOOM_ID, old, BOOM, "60");
        Player.Key<Object> perConnection = Player.Key.perConnection("what the device keeps", p -> new Object());
        Player.Key<Object> perPlayer = Player.Key.perPlayer("what the player keeps", p -> new Object());
        Object connectionBefore = player.get(perConnection);
        Object playerBefore = player.get(perPlayer);

        DeviceConnection current = connection("192.168.0.70", 19173);
        assertThat(players.connect(BOOM_ID, current, BOOM, "61")).isSameAs(player);
        assertThat(player.get(perConnection)).as("what the device keeps starts anew").isNotSameAs(connectionBefore);
        assertThat(player.get(perPlayer)).as("what the player keeps stays").isSameAs(playerBefore);
        assertThat(player.revision()).isEqualTo("61");

        players.closed(BOOM_ID, old);
        assertThat(players.connected(BOOM_ID)).containsSame(player);
    }

    @Test
    void anAttachmentWithoutInitialValueIsOnlyWhatIsPut() {
        Player player = players.connect(BOOM_ID, TestDevice.to(frames::add), BOOM, "60");
        Player.Key<String> key = Player.Key.perPlayer("set at the HELO");
        assertThat(player.find(key)).isEmpty();
        player.put(key, "device");
        assertThat(player.find(key)).hasValue("device");
    }

    @Test
    void aClosedPlayerIsKnownButNotConnected() {
        DeviceConnection connection = connection("192.168.0.70", 19172);
        Player player = players.connect(BOOM_ID, connection, BOOM, "60");

        players.closed(BOOM_ID, connection);

        assertThat(players.of(BOOM_ID)).containsSame(player);
        assertThat(players.connected(BOOM_ID)).isEmpty();
        assertThat(players.all()).containsExactly(player);
        // Perl: $client->paddr stays
        assertThat(player.remoteAddress()).hasValue(new InetSocketAddress("192.168.0.70", 19172));
        player.send("grfb", new byte[]{0, 3});
        assertThat(frames).isEmpty();
    }

    @Test
    void theSignalOfAWirelessPlayer() {
        Player boom = players.connect(BOOM_ID, TestDevice.to(frames::add), BOOM, "60");
        assertThat(boom.signalStrength()).isEmpty();
        boom.statSignalStrength(73);
        assertThat(boom.signalStrength()).hasValue(73);
        // Perl: above 100 it is not a wireless connection
        boom.statSignalStrength(0xFFFF);
        assertThat(boom.signalStrength()).isEmpty();

        Player softSqueeze = players.connect(SOFTSQUEEZE_ID, TestDevice.to(frames::add), SOFTSQUEEZE, "2");
        softSqueeze.statSignalStrength(50);
        assertThat(softSqueeze.signalStrength()).as("Perl: SoftSqueeze signalStrength undef").isEmpty();
    }

    @Test
    void theRevisionOfTheHelo() {
        ClientFrame.Helo boom = new ClientFrame.Helo(10, 60, BOOM_ID, null, false, false, 0, 0, "", "");
        assertThat(DeviceProfiles.revision(boom)).isEqualTo("60");
        // Perl: SqueezePlay::revision is its firmware
        ClientFrame.Helo radio = new ClientFrame.Helo(12, 0, PlayerId.of("00:04:20:2b:05:91"), null, false, false, 0, 0, "",
                "Model=baby,ModelName=Squeezebox Radio,Firmware=8.0.1-r16936,ogg,flc,pcm,mp3");
        assertThat(DeviceProfiles.revision(radio)).isEqualTo("8.0.1-r16936");
    }
}
