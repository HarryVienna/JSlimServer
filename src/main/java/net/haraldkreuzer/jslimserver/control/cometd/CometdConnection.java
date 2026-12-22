package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.control.dispatch.ClientConnection;

/** The connection of a Cometd client (Perl: handleRequest — $request->connectionID($clid)) */
record CometdConnection(String clientId) implements ClientConnection {
}
