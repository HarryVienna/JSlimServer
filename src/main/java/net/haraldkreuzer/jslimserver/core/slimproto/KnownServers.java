package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The servers in the network, this one too (Perl: Slim::Networking::Discovery::Server): the discovery server asks for
 * them by a broadcast every minute ({@link #REQUEST}) and hands their answers ("E" with TLVs) here. A server that has
 * not answered for two rounds is dropped. The players with a display choose one of them as their music source.
 */
@Component
public class KnownServers {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnownServers.class);

    /** Perl: POLL_INTERVAL — how often the servers are asked */
    static final Duration POLL_INTERVAL = Duration.ofSeconds(60);
    /** Perl: $discovery_packet — pack 'a5xa4xa4xa4xa4x', 'eIPAD', 'NAME', 'JSON', 'UUID', 'VERS' */
    static final byte[] REQUEST = "eIPAD\0NAME\0JSON\0UUID\0VERS\0".getBytes(StandardCharsets.US_ASCII);

    /**
     * A server that answered.
     *
     * @param name     its library name (Perl: NAME), the key of the list
     * @param address  the address it answered from (Perl: IP)
     * @param httpPort Perl: JSON — its web port, 9000 if it did not tell
     * @param uuid     Perl: UUID — empty if it did not tell
     * @param version  Perl: VERS — empty if it did not tell
     */
    public record Server(String name, String address, int httpPort, String uuid, String version) {
    }

    private record Heard(Server server, Instant until) {
    }

    private final ServerHost serverHost;
    private final SettingsStore settings;
    private final Clock clock;
    /** By name, as Perl keys them; read and written from the discovery thread and the players' mailboxes */
    private final Map<String, Heard> servers = new ConcurrentHashMap<>();

    @Autowired
    public KnownServers(ServerHost serverHost, SettingsStore settings) {
        this(serverHost, settings, Clock.systemUTC());
    }

    KnownServers(ServerHost serverHost, SettingsStore settings, Clock clock) {
        this.serverHost = serverHost;
        this.settings = settings;
        this.clock = clock;
    }

    /** The servers known now, by name (Perl: serverListInit — sort keys) */
    public List<Server> all() {
        purge();
        return servers.values().stream().map(Heard::server).sorted(Comparator.comparing(Server::name)).toList();
    }

    /** Perl: is_self — this server: its address, or its UUID */
    public boolean isSelf(Server server) {
        String uuid = settings.get(ServerSettings.AREA).identity().uuid().toString();
        return server.address().equals(serverHost.address()) || server.uuid().equalsIgnoreCase(uuid);
    }

    /**
     * Perl: gotTLVResponse — an answer "E" with T (4 bytes), L (1 byte), V (L bytes) from that address; one without a
     * name is ignored. It counts for two rounds of asking.
     */
    void heard(byte[] message, String address) {
        if (message.length == 0 || message[0] != 'E') {
            LOGGER.warn("bad discovery packet - ignoring");
            return;
        }
        Map<String, String> tlvs = new HashMap<>();
        int pos = 1;
        while (message.length - pos >= 5) {
            String tag = new String(message, pos, 4, StandardCharsets.US_ASCII);
            int length = Math.min(message[pos + 4] & 0xFF, message.length - pos - 5);
            tlvs.put(tag, new String(message, pos + 5, length, StandardCharsets.UTF_8));
            pos += 5 + length;
        }
        String name = tlvs.get("NAME");
        if (name == null || name.isEmpty()) return;
        int port = Optional.ofNullable(tlvs.get("JSON")).filter(p -> p.matches("\\d{1,5}")).map(Integer::parseInt)
                .orElse(9000);
        Server server = new Server(name, address, port, tlvs.getOrDefault("UUID", ""),
                tlvs.getOrDefault("VERS", ""));
        LOGGER.debug(" Discovered server {} ({}), using port {}, UUID {}, version {}", name, address, port,
                server.uuid(), server.version());
        servers.put(name, new Heard(server, clock.instant().plus(POLL_INTERVAL.multipliedBy(2))));
    }

    /** Perl: _purge_server_list — the servers not heard for two rounds */
    private void purge() {
        Instant now = clock.instant();
        servers.values().removeIf(heard -> heard.until().isBefore(now));
    }
}
