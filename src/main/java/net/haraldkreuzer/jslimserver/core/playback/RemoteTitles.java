package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The titles of remote URLs (Perl: Slim::Music::Info %currentTitles, setCurrentTitle, getCurrentTitle, and setTitle
 * for the icy-name): the current title of a URL — what its stream says now — belongs to the URL, not to an entry or a
 * player. Every entry of every queue with the URL shows it, also one that does not play, and it stays after the
 * stream has stopped; the last {@value #CAPACITY} URLs, like Perl's LRU. Shared by all players: the lock guards only
 * this cache, no player state. A title new for the URL is published as {@link TitleChanged}; who tells the other
 * players is above, in core.player.
 */
@Component
public class RemoteTitles {

    /** A title that is new for the URL, received by the stream the player plays */
    public record TitleChanged(PlayerId player, String url, String title) {
    }

    /** Perl: tie %currentTitles, 'Tie::Cache::LRU', 64 */
    static final int CAPACITY = 64;

    /** Perl: HTTP parseHeaders — a title that is only the URL (bug 7979) */
    private static final Pattern URL_TITLE = Pattern.compile("^(?:http|mms).*");

    private final Map<String, String> current = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > CAPACITY;
        }
    };

    private final RemoteTracks remoteTracks;
    private final ProtocolHandlers protocols;
    private final ApplicationEventPublisher events;

    public RemoteTitles(RemoteTracks remoteTracks, ProtocolHandlers protocols, ApplicationEventPublisher events) {
        this.remoteTracks = remoteTracks;
        this.protocols = protocols;
        this.events = events;
    }

    /**
     * The track an entry of a queue is known by outside (Perl: the entry is the RemoteTrack), as {@link #entered} made
     * it. One that has dropped out of the {@link RemoteTracks} since becomes known again from what the entry keeps.
     */
    public RemoteTrack track(RemoteEntry remote) {
        RemoteTrack track = remoteTracks.fetch(remote.url());
        return track != null ? track : entered(remote);
    }

    /**
     * A remote entry comes into a queue: its title, image and length become the ones of the track of its URL (Perl:
     * Slim::Music::Info::setRemoteMetadata), as who gets the id of the track asks for it later by the id or the URL
     * alone, and later entries without them show them.
     */
    public RemoteTrack entered(RemoteEntry remote) {
        RemoteTrack track = remoteTracks.updateOrCreate(remote.url());
        track.describe(remote.title(), remote.image());
        if (remote.duration() > 0) track.setSecs(remote.duration());
        return track;
    }

    /**
     * Perl: the title of the RemoteTrack — the one the entry came with, else the one of the URL (a playlist file, the
     * icy-name), else the URL
     */
    public String title(RemoteEntry remote) {
        if (hasText(remote.title())) return remote.title();
        RemoteTrack track = remoteTracks.fetch(remote.url());
        return track != null && hasText(track.getTitle()) ? track.getTitle() : remote.url();
    }

    /** Perl: Music::Info::getCurrentTitle — what the stream of the URL says now, else {@link #title} */
    public String currentTitle(RemoteEntry remote) {
        String title;
        synchronized (current) {
            title = current.get(remote.url());
        }
        return hasText(title) ? title : title(remote);
    }

    /** Perl: $handler->getMetadataFor($client, $url) — empty if the handler of the URL tells nothing */
    public Optional<RemoteMetadata> metadata(RemoteEntry remote) {
        RemoteTrack track = remoteTracks.fetch(remote.url());
        RemoteMetadata.Source source = new RemoteMetadata.Source(remote.url(), currentTitle(remote),
                contentType(remote), track != null ? track.getBitrate() : null, remote.image());
        return protocols.handlerFor(remote.url()).flatMap(handler -> handler.metadata(source));
    }

    /**
     * The image of a remote entry: the handler's cover (Perl: getMetadataFor cover), without a handler that tells one
     * the image the entry came with; empty if none
     */
    public Optional<String> image(RemoteEntry remote) {
        return metadata(remote).map(RemoteMetadata::cover).filter(cover -> !cover.isEmpty())
                .or(() -> Optional.ofNullable(remote.image()));
    }

    /**
     * Perl: RemoteTrack content_type — the one of its stream once it was open; "src" for an input of the player
     * (Line-In, Digital-In: the handler's content type); null if not known
     */
    public String contentType(RemoteEntry remote) {
        RemoteTrack track = remoteTracks.fetch(remote.url());
        if (track != null && track.getContentType() != null) return track.getContentType();
        return protocols.handlerFor(remote.url()).filter(ProtocolHandler::isInput).map(handler -> "src").orElse(null);
    }

    /**
     * Perl: HTTP parseHeaders — the stream of the URL is open: its icy-name is the current title for now
     * (setCurrentTitle without a client: nobody is told) and the title of the URL if it has none but the URL
     * (bug 7979); the content type and the bitrate are the ones of the stream.
     *
     * @param stationName the icy-name, null if none
     * @param bitrate     bits per second, 0 if the stream does not tell it: the one known before stays
     */
    public void streamOpened(String url, String stationName, String contentType, int bitrate) {
        RemoteTrack track = remoteTracks.updateOrCreate(url);
        track.setContentType(contentType);
        if (bitrate > 0) track.setBitrate(bitrate);
        if (!hasText(stationName)) return;
        synchronized (current) {
            current.put(url, stationName);
        }
        if (!hasText(track.getTitle()) || URL_TITLE.matcher(track.getTitle()).matches()) track.setTitle(stationName);
    }

    /**
     * Perl: setCurrentTitle($url, $title, $client) — a new title of the stream the player plays. If it is new for the
     * URL, it is published ({@link TitleChanged}): the other players that play the URL are told too (Perl bug 17174:
     * 'playlist newsong' to them). In the player's mailbox.
     *
     * @return the title is new for the URL: the player tells it (Perl: only then)
     */
    public boolean titleChanged(PlayerId player, String url, String title) {
        String before;
        synchronized (current) {
            before = current.put(url, title);
        }
        if (title.equals(before)) return false;
        events.publishEvent(new TitleChanged(player, url, title));
        return true;
    }

    private static boolean hasText(String text) {
        return text != null && !text.isEmpty();
    }
}
