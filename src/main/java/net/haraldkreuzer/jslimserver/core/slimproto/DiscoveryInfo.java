package net.haraldkreuzer.jslimserver.core.slimproto;

/**
 * What the server tells players and controllers that look for it, at the time of a request (Perl:
 * Slim::Networking::Discovery %TLVhandlers).
 *
 * @param libraryName Perl: Slim::Utils::Misc::getLibraryName
 * @param ipAddress   Perl: $::httpaddr — null if not known
 * @param httpPort    Perl: $prefs->get('httpport')
 * @param uuid        Perl: $prefs->get('server_uuid') — null if not set
 * @param version     Perl: RADIO_COMPATIBLE_VERSION or $::VERSION
 * @param cliAddress  Perl: Slim::Plugin::CLI — CLIA, $::cliaddr: the address the CLI listens on; null if not set
 * @param cliPort     Perl: Slim::Plugin::CLI — CLIP, $cli_socket_port: the port of the CLI, 0 if it is not open
 */
public record DiscoveryInfo(String libraryName, String ipAddress, int httpPort, String uuid, String version,
                            String cliAddress, int cliPort) {
}
