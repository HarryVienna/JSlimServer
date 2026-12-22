package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The servers in the network (Perl: Slim::Networking::Discovery::Server) */
class KnownServersTest {

    /** A clock to move by hand */
    private static final class Hand extends Clock {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final Hand clock = new Hand();
    private final SettingsStore settings = mock(SettingsStore.class);
    private final KnownServers servers;

    KnownServersTest() {
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        servers = new KnownServers(new ServerHost(settings, "192.168.1.10", 9000, Optional.empty()), settings, clock);
    }

    /** "E" and the TLVs, as a server answers */
    private static byte[] answer(String... tagsAndValues) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write('E');
        for (int i = 0; i < tagsAndValues.length; i += 2) {
            byte[] value = tagsAndValues[i + 1].getBytes(StandardCharsets.UTF_8);
            out.writeBytes(tagsAndValues[i].getBytes(StandardCharsets.US_ASCII));
            out.write(value.length);
            out.writeBytes(value);
        }
        return out.toByteArray();
    }

    @Test
    void theRequestAsksForAddressNamePortUuidAndVersion() {
        // Perl: pack 'a5xa4xa4xa4xa4x', 'eIPAD', 'NAME', 'JSON', 'UUID', 'VERS'
        assertThat(new String(KnownServers.REQUEST, StandardCharsets.US_ASCII))
                .isEqualTo("eIPAD\0NAME\0JSON\0UUID\0VERS\0");
    }

    @Test
    void theAnswersMakeTheListByName_withTheAddressTheyCameFrom() {
        servers.heard(answer("NAME", "ThinkPad", "JSON", "9000", "UUID", "abc", "VERS", "8.3.0"), "192.168.1.30");
        servers.heard(answer("NAME", "Raspberry", "JSON", "8080"), "192.168.1.20");
        assertThat(servers.all()).containsExactly(
                new KnownServers.Server("Raspberry", "192.168.1.20", 8080, "", ""),
                new KnownServers.Server("ThinkPad", "192.168.1.30", 9000, "abc", "8.3.0"));
    }

    @Test
    void anAnswerWithoutANameOrNotAnAnswerIsIgnored() {
        servers.heard(answer("JSON", "9000"), "192.168.1.30");
        servers.heard("eNAME\0".getBytes(StandardCharsets.US_ASCII), "192.168.1.30");
        assertThat(servers.all()).isEmpty();
    }

    /** Perl: _purge_server_list — not heard for two rounds of asking */
    @Test
    void aServerNotHeardForTwoRoundsIsDropped() {
        servers.heard(answer("NAME", "ThinkPad"), "192.168.1.30");
        clock.now = clock.now.plus(KnownServers.POLL_INTERVAL.multipliedBy(2));
        assertThat(servers.all()).hasSize(1);
        clock.now = clock.now.plus(Duration.ofSeconds(1));
        assertThat(servers.all()).isEmpty();
    }

    /** Perl: is_self — this server's address, or its UUID */
    @Test
    void thisServerByItsAddressOrItsUuid() {
        String uuid = ServerSettings.DEFAULTS.identity().uuid().toString();
        assertThat(servers.isSelf(new KnownServers.Server("x", "192.168.1.10", 9000, "", ""))).isTrue();
        assertThat(servers.isSelf(new KnownServers.Server("x", "10.0.0.1", 9000, uuid.toUpperCase(), ""))).isTrue();
        assertThat(servers.isSelf(new KnownServers.Server("x", "192.168.1.30", 9000, "abc", ""))).isFalse();
    }
}
