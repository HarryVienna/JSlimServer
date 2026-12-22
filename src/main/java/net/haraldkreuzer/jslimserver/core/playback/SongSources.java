package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.queue.PlayQueue;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.streaming.CurrentStreams;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.streaming.SourceResolver;
import net.haraldkreuzer.jslimserver.core.transcode.Ffmpeg;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/** Makes the {@link QueueSongSource} of a player with the server's streaming chain. */
@Component
public class SongSources {

    private final SourceResolver sourceResolver;
    private final ProtocolHandlers protocols;
    private final Ffmpeg ffmpeg;
    private final CurrentStreams currentStreams;
    private final PlayerMailboxes mailboxes;
    private final RemoteTitles remoteTitles;

    public SongSources(SourceResolver sourceResolver, ProtocolHandlers protocols, Ffmpeg ffmpeg,
                       CurrentStreams currentStreams, PlayerMailboxes mailboxes, RemoteTitles remoteTitles) {
        this.sourceResolver = sourceResolver;
        this.protocols = protocols;
        this.ffmpeg = ffmpeg;
        this.currentStreams = currentStreams;
        this.mailboxes = mailboxes;
        this.remoteTitles = remoteTitles;
    }

    /**
     * @param tracks the library track of a queue entry, null for a remote one
     */
    public QueueSongSource forPlayer(PlayerId playerId, PlayQueue queue, Function<QueueItem, Track> tracks,
                                     PlayerDevice<Song> device, PlaybackSettings settings, Consumer<PlayerEvent> events) {
        return new QueueSongSource(playerId, queue, tracks, device, settings, events, mailboxes.of(playerId),
                sourceResolver, protocols, ffmpeg, currentStreams, remoteTitles);
    }

    /** The protocol handler that plays the URL (a file, a stream, an input of the player), if there is one */
    public Optional<ProtocolHandler> handlerFor(String url) {
        return protocols.handlerFor(url);
    }
}
