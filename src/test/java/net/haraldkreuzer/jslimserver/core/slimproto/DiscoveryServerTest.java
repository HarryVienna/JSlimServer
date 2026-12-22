package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.event.ServerEvent;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Perl: Slim::Networking::Discovery gotDiscoveryRequest, gotTLVRequest. */
class DiscoveryServerTest {

    private static final InetSocketAddress FROM = new InetSocketAddress("192.168.1.20", 3483);

    private final DiscoveryInfo info = new DiscoveryInfo("Musikbibliothek im Wohnzimmer", "192.168.1.10", 9000, null,
            "7.999.999", null, 9090);

    private static DiscoveryServer server(String httpAddress) {
        SettingsStore settings = mock(SettingsStore.class);
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        ServerHost host = new ServerHost(settings, httpAddress, 8080, Optional.empty());
        return new DiscoveryServer(host, settings, new KnownServers(host, settings), 3483, false);
    }

    @Test
    void theAddressOnlyWhenTheServerWasToldOne() {
        // Perl: IPAD is $::httpaddr, CLIA $::cliaddr — not set unless told; a squeezelite then takes the sender's
        assertThat(server("").info().ipAddress()).isNull();
        assertThat(server("").info().cliAddress()).isNull();
        assertThat(server("192.168.0.100").info().ipAddress()).isEqualTo("192.168.0.100");
        assertThat(server("192.168.0.100").info().cliAddress()).isEqualTo("192.168.0.100");
    }

    @Test
    void theRealVersionAndTheHttpPort() {
        assertThat(server("").info().version()).isEqualTo("8.3.0");
        assertThat(server("").info().httpPort()).isEqualTo(8080);
    }

    @Test
    void theCliPortOnlyWhileTheCliListens() {
        // Perl: $cli_socket_port — set when the CLI listens, the CLIP is left out at 0
        DiscoveryServer server = server("");
        assertThat(server.info().cliPort()).isZero();
        server.on(new ServerEvent.CliListening(9090));
        assertThat(server.info().cliPort()).isEqualTo(9090);
        server.on(new ServerEvent.CliListening(0));
        assertThat(server.info().cliPort()).isZero();
    }

    @Test
    void discoveryAnswerIsTheNamePaddedTo17Characters() {
        byte[] request = new byte[18];
        request[0] = 'd';
        request[2] = 4;      // Squeezebox2
        request[3] = 0x51;   // revision 5.1
        byte[] response = DiscoveryServer.respond(request, info, FROM);

        assertThat(response).hasSize(18);
        assertThat(new String(response, 0, 17, StandardCharsets.ISO_8859_1)).isEqualTo("DMusikbibliothek ");
        assertThat(response[17]).isZero();
    }

    @Test
    void tlvRequestGetsTheKnownValuesAndSkipsTheOthers() {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write('e');
        request.writeBytes("IPAD".getBytes(StandardCharsets.US_ASCII));
        request.write(0);
        request.writeBytes("JVID".getBytes(StandardCharsets.US_ASCII));
        request.write(6);
        request.writeBytes(new byte[]{0, 4, 32, 1, 2, 3});
        request.writeBytes("JSON".getBytes(StandardCharsets.US_ASCII));
        request.write(0);
        request.writeBytes("UUID".getBytes(StandardCharsets.US_ASCII));   // not set: left out
        request.write(0);
        request.writeBytes("VERS".getBytes(StandardCharsets.US_ASCII));
        request.write(0);
        request.writeBytes("CLIA".getBytes(StandardCharsets.US_ASCII));   // not set: left out
        request.write(0);
        request.writeBytes("CLIP".getBytes(StandardCharsets.US_ASCII));
        request.write(0);

        String response = new String(DiscoveryServer.respond(request.toByteArray(), info, FROM),
                StandardCharsets.ISO_8859_1);
        assertThat(response).isEqualTo("EIPAD\u000c192.168.1.10JSON\u00049000VERS\u00097.999.999CLIP\u00049090");
    }

    @Test
    void otherPacketsGetNoAnswer() {
        assertThat(DiscoveryServer.respond("Eanswer".getBytes(StandardCharsets.US_ASCII), info, FROM)).isNull();
        assertThat(DiscoveryServer.respond("h\u0001".getBytes(StandardCharsets.US_ASCII), info, FROM)).isNull();
        assertThat(DiscoveryServer.respond(new byte[0], info, FROM)).isNull();
    }
}
