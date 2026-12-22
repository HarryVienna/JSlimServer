package net.haraldkreuzer.jslimserver.core.event;

/**
 * A change of the server, not bound to a player.
 */
public sealed interface ServerEvent {

    /** A scan of the library started (Perl: rescan, wipecache). */
    record ScanStarted() implements ServerEvent {}

    /** The scan is done (Perl: rescan done). */
    record ScanFinished() implements ServerEvent {}

    /**
     * The CLI listens on a port now, or on none (0): it opened, closed or moved (Perl: $cli_socket_port of
     * Slim::Plugin::CLI, which the discovery tells as CLIP)
     */
    record CliListening(int port) implements ServerEvent {}
}
