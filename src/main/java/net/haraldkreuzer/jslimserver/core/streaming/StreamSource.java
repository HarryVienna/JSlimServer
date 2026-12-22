package net.haraldkreuzer.jslimserver.core.streaming;

/** What /stream serves a player: a local file ({@link StreamTarget}), a remote stream (proxy) or a conversion. */
public sealed interface StreamSource permits StreamTarget, RemoteStreamTarget, TranscodedStreamTarget {
}
