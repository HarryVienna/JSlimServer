package net.haraldkreuzer.jslimserver.core.streaming;

/**
 * What the protocol handler of a remote URL tells about it (Perl: $handler->getMetadataFor($client, $url)); a field
 * is null if the handler does not know it.
 *
 * @param artist  the artist of what plays now
 * @param title   the title of what plays now
 * @param album   the album of what plays now
 * @param cover   the image to show for it
 * @param type    the kind of stream to show, e.g. "MP3 Radio"
 * @param bitrate the bits per second of the stream
 */
public record RemoteMetadata(String artist, String title, String album, String cover, String type, Integer bitrate) {

    /**
     * What the server knows about a remote URL that the handler may use
     *
     * @param url          the URL of the queue entry
     * @param currentTitle the current title of the URL (Perl: Music::Info::getCurrentTitle): the stream title, else
     *                     the title of the entry
     * @param contentType  the content type of the stream (Perl: RemoteTrack content_type), null until it was opened
     * @param bitrate      the bits per second of the stream (Perl: RemoteTrack bitrate), null if not known
     * @param image        the image the entry came with (Perl: the cache remote_image_$url), null if none
     */
    public record Source(String url, String currentTitle, String contentType, Integer bitrate, String image) {
    }
}
