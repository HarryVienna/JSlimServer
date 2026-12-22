package net.haraldkreuzer.jslimserver.control.dispatch;

/**
 * The client connection a request came on (Perl: $request->connectionID), set by the transport that received it: a
 * CLI connection or a Cometd client. It is the key of state that belongs to one connection, e.g. the menu tree a
 * client browses into with follow-up requests. Two requests came on the same connection if their connections are
 * equal.
 * <p>
 * Unlike Perl: Perl takes the HTTP connection of a JSON-RPC request; Java gives JSON-RPC requests
 * none, so they have no per-connection state (no client of the server browses an info menu over JSON-RPC).
 */
public interface ClientConnection {
}
