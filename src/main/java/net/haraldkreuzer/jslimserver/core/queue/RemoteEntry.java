package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;

/**
 * A remote entry (Perl: Slim::Schema::RemoteTrack): known by its URL and what the source told about it. It is not
 * in the library; the URL is resolved again every time it is played (redirects, one-time tokens).
 *
 * @param url      the URL as added (a station, a playlist file, a stream)
 * @param title    the title to show, null if unknown (then the URL)
 * @param image    an external URL or a path of the server's files, e.g. a station's logo; null if none
 * @param duration seconds, 0 for a live stream or if unknown
 */
public record RemoteEntry(String url, String title, String image, double duration) implements QueueItem {

    public static RemoteEntry of(String url) {
        return new RemoteEntry(url, null, null, 0);
    }

    /** The entry of a stream the server knows */
    public static RemoteEntry of(RemoteTrack track) {
        return new RemoteEntry(track.getUrl(), track.getTitle(), track.getImage(),
                track.getSecs() != null ? track.getSecs() : 0);
    }

    @Override
    public boolean isRemote() {
        return true;
    }
}
