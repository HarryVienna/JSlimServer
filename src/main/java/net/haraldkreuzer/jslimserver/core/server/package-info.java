/**
 * The server as clients and players see it: its version, the machine it runs on (host name, the address it is reached
 * at, the library name derived from them) and its HTTP port and base URL
 * ({@link net.haraldkreuzer.jslimserver.core.server.ServerHost}; Perl: Slim::Utils::Network, getLibraryName of
 * Slim::Utils::Misc), and its end ({@link net.haraldkreuzer.jslimserver.core.server.ServerLifecycle}; Perl:
 * main::stopServer).
 */
@NamedInterface("server")
package net.haraldkreuzer.jslimserver.core.server;

import org.springframework.modulith.NamedInterface;
