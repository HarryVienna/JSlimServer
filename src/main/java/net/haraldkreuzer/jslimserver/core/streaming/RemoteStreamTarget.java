package net.haraldkreuzer.jslimserver.core.streaming;


/**
 * A remote stream the server reads for the player (Perl: streamMode I — "Opening stream (no direct streaming)"); the
 * ICY metadata is already taken out.
 */
public record RemoteStreamTarget(RemoteStream stream) implements StreamSource {
}
