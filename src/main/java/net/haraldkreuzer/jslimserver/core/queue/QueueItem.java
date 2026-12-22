package net.haraldkreuzer.jslimserver.core.queue;

/**
 * An entry of the play queue: a track of the library or a remote entry (radio station, stream, a track of a
 * service). Perl: the objects of $client->playlist — Slim::Schema::Track or Slim::Schema::RemoteTrack.
 */
public sealed interface QueueItem permits LibraryTrack, RemoteEntry {

    /** What is played (Perl: $track->url). A remote entry keeps the URL it was added with, not a resolved one. */
    String url();

    /** Perl: $track->remote */
    boolean isRemote();
}
