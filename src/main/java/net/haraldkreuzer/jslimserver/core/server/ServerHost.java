package net.haraldkreuzer.jslimserver.core.server;

import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Enumeration;
import java.util.Optional;

/**
 * The server as clients and players see it: its version, the machine it runs on (host name, the address clients reach
 * it at, the library name) and its HTTP port and base URL. The one place that knows them and asks the operating
 * system for them.
 */
@Component
public class ServerHost {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerHost.class);

    /**
     * Perl: $::VERSION in slimserver.pl — the LMS version this server follows and reports everywhere (SlimProto vers,
     * discovery, serverstatus, version ?, the information menu). A protocol fact, not the version of the Java build
     * (that is {@link #revision()}).
     */
    private static final String VERSION = "8.3.0";

    /** Perl: Slim::Utils::IPDetect LOCALHOST — the address when the machine has no other */
    private static final String LOCALHOST = "127.0.0.1";

    private static final DateTimeFormatter BUILD_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final SettingsStore settings;
    private final String configuredAddress;
    private final int httpPort;
    private final Optional<BuildProperties> build;

    public ServerHost(SettingsStore settings, @Value("${server.address:}") String configuredAddress,
                      @Value("${server.port}") int httpPort, Optional<BuildProperties> build) {
        this.settings = settings;
        this.configuredAddress = configuredAddress;
        this.httpPort = httpPort;
        this.build = build;
    }

    /** Perl: $::VERSION */
    public String version() {
        return VERSION;
    }

    /**
     * Perl: $::REVISION (Slim::Utils::Misc::parseRevision, revision.txt) — here the version of the Java build
     * (META-INF/build-info.properties); without build information "TRUNK" like Perl without revision.txt
     */
    public String revision() {
        return build.map(BuildProperties::getVersion).orElse("TRUNK");
    }

    /** Perl: $::BUILDDATE (parseRevision) — the time of the build; without build information "UNKNOWN" like Perl */
    public String buildDate() {
        return build.map(BuildProperties::getTime).map(BUILD_DATE::format).orElse("UNKNOWN");
    }

    /** Perl: $prefs->get('httpport') — the port of the web server (server.port) */
    public int httpPort() {
        return httpPort;
    }

    /** Perl: $::httpaddr — the address the server was told to listen on (server.address), empty if none */
    public Optional<String> configuredAddress() {
        return configuredAddress.isBlank() ? Optional.empty() : Optional.of(configuredAddress);
    }

    /**
     * Perl: Slim::Utils::Network::serverAddr — the configured address ($::httpaddr, here server.address), else the
     * first non-loopback IPv4 address of this machine (hostAddr), else 127.0.0.1 (IPDetect LOCALHOST).
     */
    public String address() {
        return configuredAddress().or(ServerHost::localIpAddress).orElse(LOCALHOST);
    }

    /**
     * Perl: Slim::Utils::Network::serverURL — "scheme://address:port/path" at {@link #address()} and the HTTP port;
     * an IPv6 address in brackets (RFC 3986). The path starts with "/".
     */
    public String url(String scheme, String path) {
        String address = address();
        String host = address.contains(":") && !address.startsWith("[") ? "[" + address + "]" : address;
        return scheme + "://" + host + ":" + httpPort + path;
    }

    /** Perl: Slim::Utils::Network::hostName — the name of this machine, empty if unknown */
    public String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            LOGGER.warn("Unable to determine host name: {}", e.getMessage());
            return "";
        }
    }

    /**
     * Perl: Slim::Utils::Misc::getLibraryName — the setting library.name, else the host name up to the first line
     * and the first dot; the Unicode apostrophe (Mac server names) as ASCII
     */
    public String libraryName() {
        String name = settings.get(ServerSettings.AREA).identity().name().orElse("");
        if (name.isEmpty() || name.equals("''") || name.equals("\"\"")) {
            name = hostName().split("\n")[0].split("\\.")[0];
        }
        return name.replace('’', '\'');
    }

    private static Optional<String> localIpAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback()) continue;
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        return Optional.of(address.getHostAddress());
                    }
                }
            }
        } catch (SocketException e) {
            LOGGER.warn("Could not determine local IP address", e);
        }
        return Optional.empty();
    }
}
