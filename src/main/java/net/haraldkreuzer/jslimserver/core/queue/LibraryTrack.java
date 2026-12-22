package net.haraldkreuzer.jslimserver.core.queue;

/**
 * A track of the library.
 *
 * @param trackId the id of the track in the library
 * @param url     its URL (file://…)
 */
public record LibraryTrack(long trackId, String url) implements QueueItem {

    @Override
    public boolean isRemote() {
        return false;
    }
}
