package net.haraldkreuzer.jslimserver.core.server;

import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServerHostTest {

    private static ServerHost host(Optional<String> libraryName, String httpAddress) {
        SettingsStore store = mock(SettingsStore.class);
        ServerSettings settings = ServerSettings.DEFAULTS
                .withIdentity(ServerSettings.DEFAULTS.identity().withName(libraryName));
        when(store.get(ServerSettings.AREA)).thenReturn(settings);
        return new ServerHost(store, httpAddress, 9000, Optional.empty());
    }

    private static ServerHost host(String httpAddress) {
        return host(Optional.empty(), httpAddress);
    }

    /** Perl: $::VERSION — the LMS version the server reports to clients and players (SlimProto vers too) */
    @Test
    void versionIsTheLmsVersion() {
        assertThat(host("").version()).isEqualTo("8.3.0");
    }

    /** Perl: parseRevision without revision.txt — "TRUNK" and "UNKNOWN" */
    @Test
    void revisionAndBuildDateWithoutBuildInformation() {
        assertThat(host("").revision()).isEqualTo("TRUNK");
        assertThat(host("").buildDate()).isEqualTo("UNKNOWN");
    }

    @Test
    void revisionAndBuildDateFromTheBuildInformation() {
        Properties properties = new Properties();
        properties.setProperty("version", "0.0.1-SNAPSHOT");
        properties.setProperty("time", "2026-11-26T12:34:56Z");
        ServerHost host = new ServerHost(mock(SettingsStore.class), "", 9000,
                Optional.of(new BuildProperties(properties)));

        assertThat(host.revision()).isEqualTo("0.0.1-SNAPSHOT");
        assertThat(host.buildDate()).isEqualTo(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.systemDefault()).format(Instant.parse("2026-11-26T12:34:56Z")));
    }

    @Test
    void httpPortIsTheConfiguredOne() {
        assertThat(host("").httpPort()).isEqualTo(9000);
    }

    /** Perl: serverAddr — $::httpaddr first */
    @Test
    void addressIsTheConfiguredOneWhenSet() {
        assertThat(host("10.1.2.3").address()).isEqualTo("10.1.2.3");
        assertThat(host("10.1.2.3").configuredAddress()).contains("10.1.2.3");
    }

    /** Perl: serverAddr — hostAddr, else IPDetect's 127.0.0.1; never empty */
    @Test
    void addressWithoutConfigurationIsALocalIpv4Address() {
        assertThat(host("").address()).matches("\\d+\\.\\d+\\.\\d+\\.\\d+");
        assertThat(host("").configuredAddress()).isEmpty();
    }

    /** Perl: serverURL — scheme, address, HTTP port, path */
    @Test
    void urlWithAnIpv4Address() {
        assertThat(host("192.168.0.10").url("http", "/firmware/baby.bin"))
                .isEqualTo("http://192.168.0.10:9000/firmware/baby.bin");
        assertThat(host("192.168.0.10").url("https", "/html/images/radio.png"))
                .isEqualTo("https://192.168.0.10:9000/html/images/radio.png");
    }

    /** RFC 3986: an IPv6 literal in brackets, once */
    @Test
    void urlWithAnIpv6AddressHasBrackets() {
        assertThat(host("fe80::1").url("http", "/x")).isEqualTo("http://[fe80::1]:9000/x");
        assertThat(host("[fe80::1]").url("http", "/x")).isEqualTo("http://[fe80::1]:9000/x");
    }

    @Test
    void urlWithAHostName() {
        assertThat(host("musicserver.local").url("http", "/x")).isEqualTo("http://musicserver.local:9000/x");
    }

    @Test
    void libraryNameIsTheSettingWithAnAsciiApostrophe() {
        assertThat(host(Optional.of("Harald\u2019s Music"), "").libraryName()).isEqualTo("Harald's Music");
    }

    /** Perl: getLibraryName — '' and "" count as empty: the host name up to the first dot */
    @Test
    void libraryNameFallsBackToTheShortHostName() {
        ServerHost host = host(Optional.of("''"), "");
        String expected = host.hostName().split("\\.")[0].replace('\u2019', '\'');
        assertThat(host.libraryName()).isEqualTo(expected).doesNotContain(".");
    }
}
