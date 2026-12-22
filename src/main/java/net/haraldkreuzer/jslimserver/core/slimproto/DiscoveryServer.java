package net.haraldkreuzer.jslimserver.core.slimproto;

import jakarta.annotation.PreDestroy;
import net.haraldkreuzer.jslimserver.core.event.ServerEvent;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Function;

/**
 * Discovery on UDP 3483 (Perl: Slim::Networking::UDP readUDP, Slim::Networking::Discovery): players send "d", newer
 * players and controllers "e" with TLVs. SliMP3 packets are ignored (no SliMP3 support). The other servers are asked
 * the same way every minute; their answers "E" go to {@link KnownServers} (Perl: Slim::Networking::Discovery::Server).
 */
@Component
public class DiscoveryServer {

    private static final Logger LOGGER = LoggerFactory.getLogger(DiscoveryServer.class);

    /** Perl: gotTLVRequest — "Response packet too long not sending!" */
    private static final int MAX_RESPONSE = 1450;

    private final ServerHost serverHost;
    private final SettingsStore settings;
    private final KnownServers knownServers;
    private final int udpPort;
    private final boolean autoStart;

    /** Perl: $cli_socket_port — the port the CLI listens on, 0 while it does not */
    private volatile int cliPort;
    private volatile DatagramSocket socket;

    public DiscoveryServer(ServerHost serverHost, SettingsStore settings, KnownServers knownServers,
                           @Value("${application.udpPort}") int udpPort,
                           @Value("${application.autoStart:false}") boolean autoStart) {
        this.knownServers = knownServers;
        this.serverHost = serverHost;
        this.settings = settings;
        this.udpPort = udpPort;
        this.autoStart = autoStart;
    }

    /**
     * Perl: Slim::Networking::UDP::init — listens on the port and returns at once. Perl serves the players only from
     * its main loop, after every init; here the way in opens when the application is ready: a player that came earlier
     * would send events no listener receives yet.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void listen() {
        if (!autoStart) return;
        LOGGER.info("Starting UDP discovery");
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.setBroadcast(true);
            s.bind(new InetSocketAddress(udpPort));
            socket = s;
            LOGGER.info("Discovery server listening on port {}", s.getLocalPort());
            Thread.ofVirtual().name("slimproto-discovery").start(() -> receive(s));
            Thread.ofVirtual().name("slimproto-server-discovery").start(() -> askServers(s));
        } catch (IOException e) {
            // e.g. a LMS holds the port (golden master runs): HTTP keeps working, players cannot connect
            LOGGER.error("Cannot listen on UDP port {}: {}", udpPort, e.getMessage());
        }
    }

    @EventListener
    public void on(ServerEvent.CliListening event) {
        cliPort = event.port();
    }

    /**
     * What the server tells now. The address only if the server was told one (server.address; Perl: $::httpaddr, also
     * the CLI's $::cliaddr). Not ported: RADIO_COMPATIBLE_VERSION (7.999.999), which Perl answers once a SqueezePlay
     * firmware before 7.8.0 has asked serverstatus (Discovery::getFakeVersion) — like serverstatus itself.
     */
    DiscoveryInfo info() {
        String address = serverHost.configuredAddress().orElse(null);
        return new DiscoveryInfo(serverHost.libraryName(), address, serverHost.httpPort(),
                settings.get(ServerSettings.AREA).identity().uuid().toString(), serverHost.version(), address,
                cliPort);
    }

    @PreDestroy
    public void stop() {
        DatagramSocket s = socket;
        if (s != null) s.close();
    }

    private void receive(DatagramSocket s) {
        byte[] buffer = new byte[1500];
        while (!s.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                s.receive(packet);
                byte[] message = Arrays.copyOf(packet.getData(), packet.getLength());
                if (message.length > 0 && message[0] == 'E') {
                    // Perl: Discovery::Server::gotTLVResponse — the answer of a server (this one too)
                    knownServers.heard(message, packet.getAddress().getHostAddress());
                    continue;
                }
                byte[] response = respond(message, info(), packet.getSocketAddress());
                if (response != null) s.send(new DatagramPacket(response, response.length, packet.getSocketAddress()));
            } catch (IOException e) {
                if (!s.isClosed()) LOGGER.warn("Discovery: {}", e.getMessage());
            }
        }
    }

    /**
     * Perl: Discovery::Server fetch_servers — the broadcast to all servers every minute; they answer with "E"
     */
    private void askServers(DatagramSocket s) {
        InetSocketAddress everyone = new InetSocketAddress("255.255.255.255", udpPort);
        while (!s.isClosed()) {
            try {
                s.send(new DatagramPacket(KnownServers.REQUEST, KnownServers.REQUEST.length, everyone));
            } catch (IOException e) {
                if (!s.isClosed()) LOGGER.warn("Discovery of the servers: {}", e.getMessage());
            }
            try {
                Thread.sleep(KnownServers.POLL_INTERVAL);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** The answer to a packet, null for none */
    static byte[] respond(byte[] message, DiscoveryInfo info, SocketAddress from) {
        if (message.length == 0) return null;
        if (LOGGER.isDebugEnabled()) LOGGER.debug("discovery packet from {}: {}", from, printable(message));
        return switch ((char) message[0]) {
            case 'd' -> discoveryResponse(message, info, from);
            case 'e' -> tlvResponse(message, info, from);
            case 'E' -> null;   // the answer of a server: KnownServers
            default -> {
                LOGGER.warn("Ignoring client: {} that sent bogus message {}", from, (char) message[0]);
                yield null;
            }
        };
    }

    /**
     * Perl: gotDiscoveryRequest — unpack 'axCCxxxxxxxxH2H2H2H2H2H2'; the answer is "D" and the library name, 16
     * characters ISO-8859-1 padded with zeros to 17 (SliMP3: 17 zeros, no support).
     */
    private static byte[] discoveryResponse(byte[] message, DiscoveryInfo info, SocketAddress from) {
        int deviceId = message.length > 2 ? message[2] & 0xFF : 0;
        int revision = message.length > 3 ? message[3] & 0xFF : 0;
        LOGGER.info("gotDiscoveryRequest: deviceid = {}, revision = {}.{} from {}", deviceId, revision / 16,
                revision % 16, from);

        byte[] response = new byte[18];
        response[0] = 'D';
        if (deviceId != 1) {
            byte[] name = info.libraryName().getBytes(StandardCharsets.ISO_8859_1);
            System.arraycopy(name, 0, response, 1, Math.min(16, name.length));
        }
        return response;
    }

    /** Perl: Data::Dump of the packet — printable ASCII as is, every other byte as \xNN */
    private static String printable(byte[] message) {
        StringBuilder text = new StringBuilder();
        for (byte b : message) {
            int c = b & 0xFF;
            if (c >= 0x20 && c < 0x7F) text.append((char) c);
            else text.append(String.format("\\x%02x", c));
        }
        return text.toString();
    }

    /** Perl: gotTLVRequest — T (4 bytes), L (1 byte), V (L bytes); the answer is "E" and the known TLVs */
    private static byte[] tlvResponse(byte[] message, DiscoveryInfo info, SocketAddress from) {
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        response.write('E');

        int pos = 1;
        while (message.length - pos >= 5) {
            String type = new String(message, pos, 4, StandardCharsets.US_ASCII);
            int length = message[pos + 4] & 0xFF;
            LOGGER.debug(" TLV: {} len: {}", type, length);

            Function<DiscoveryInfo, String> handler = switch (type) {
                case "NAME" -> DiscoveryInfo::libraryName;
                case "IPAD" -> DiscoveryInfo::ipAddress;
                case "JSON" -> i -> String.valueOf(i.httpPort());
                case "VERS" -> DiscoveryInfo::version;
                case "UUID" -> DiscoveryInfo::uuid;
                // Perl: Slim::Plugin::CLI initPlugin — addTLVHandler; a closed CLI (port 0) sends nothing
                case "CLIA" -> DiscoveryInfo::cliAddress;
                case "CLIP" -> i -> i.cliPort() != 0 ? String.valueOf(i.cliPort()) : null;
                default -> null;   // JVID: info only
            };
            String value = handler != null ? handler.apply(info) : null;
            if (value != null && !value.isEmpty()) {
                byte[] v = value.getBytes(StandardCharsets.UTF_8);
                if (v.length > 255) {
                    LOGGER.warn("Response: {} too long truncating!", type);
                    v = Arrays.copyOf(v, 255);
                }
                response.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
                response.write(v.length);
                response.writeBytes(v);
            }
            pos += 5 + length;
        }

        if (response.size() > MAX_RESPONSE) {
            LOGGER.warn("Response packet too long not sending!");
            return null;
        }
        LOGGER.info("Sending TLV discovery response to {}", from);
        return response.toByteArray();
    }
}
