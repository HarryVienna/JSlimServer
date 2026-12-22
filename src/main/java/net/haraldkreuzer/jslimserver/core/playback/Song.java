package net.haraldkreuzer.jslimserver.core.playback;

import lombok.Getter;
import lombok.Setter;
import net.haraldkreuzer.jslimserver.core.format.AudioFormats;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * An entry of the play queue while the engine streams or plays it (Perl: Slim::Player::Song): its position, what it
 * plays, and the state of its stream. Lives from the start of streaming to the end of playing.
 */
@Getter
@Setter
public class Song implements PlayableSong {

    private static final Logger LOGGER = LoggerFactory.getLogger(Song.class);

    /**
     * A conversion for the player
     *
     * @param format  what the player gets (Perl: streamformat)
     * @param bitrate its bits per second (Perl: _streambitrate)
     */
    public record Conversion(StreamFormat format, int bitrate) {
    }

    /** Position in the play queue (Perl: index); renumbered when the queue changes */
    private int index;

    /** The entry of the play queue this song plays */
    private final QueueItem item;

    /** The library track, null for a remote entry (Perl: _track) */
    private final Track track;

    /** The handler of the protocol of the URL (Perl: $song->currentTrackHandler) */
    private final ProtocolHandler handler;

    /** The URL that is streamed (Perl: streamUrl) */
    private String streamUrl;

    private SongStatus status = SongStatus.READY;

    /** Seconds from the start of the song where streaming began (Perl: startOffset) */
    private double startOffsetSeconds;

    /** Where to start (Perl: seekdata of Song->new and open), null for the beginning */
    private SeekData seekData;

    /** Retries after the stream stopped too early (Perl: retryData) */
    private RetryState retry;

    /** A remote entry: its duration, 0 if unknown (radio) */
    private double duration;

    /** A stream without a duration (Perl: isLive) */
    private boolean live;

    /** A remote entry: opened off the mailbox during resolve, waiting for {@link QueueSongSource#open} */
    private QueueSongSource.PendingRemote pendingRemote;

    /** A remote entry: the stream the server reads for the player while it is streamed */
    private RemoteStream remoteStream;

    /**
     * A remote entry: the last title of this stream (ICY StreamTitle, Perl: $client->metaTitle) — whether the next
     * one waits for the buffer; what entries show is the current title of the URL ({@link RemoteTitles})
     */
    private String streamTitle;

    /** What the player gets after a conversion, null if it gets the source as it is */
    private Conversion conversion;

    /** A local file the player gets without its header, only the samples (Perl: stripHeader) */
    private boolean stripHeader;

    /** A remote entry: bits per second of its stream (Perl: _bitrate), 0 if it does not tell them */
    private int remoteBitrate;

    /** The replay gain in dB the player applies (Perl: fetchGainMode at _Stream), null for none */
    private Double replayGain;

    /** Whether a transcoder with Capability.START can seek this local file (e.g. ffmpeg for OGG/M4A/WMA/AIFF) */
    private boolean transcodeSeekable;

    private Song(int index, QueueItem item, Track track, ProtocolHandler handler) {
        this.index = index;
        this.item = item;
        this.track = track;
        this.handler = handler;
        this.streamUrl = item.url();
    }

    /**
     * Perl: Slim::Player::Song::new($owner, $index, $seekdata) — null if the URL has no protocol the server plays.
     *
     * @param track the library track of a library entry, null for a remote entry
     */
    public static Song create(int index, QueueItem item, Track track, SeekData seekData, ProtocolHandlers protocols) {
        ProtocolHandler handler = protocols.handlerFor(item.url()).orElse(null);
        if (handler == null) {
            LOGGER.error("Could not find handler for {}", item.url());
            return null;
        }
        Song song = new Song(index, item, track, handler);
        if (item instanceof RemoteEntry remote) {
            song.duration = remote.duration();
            song.live = remote.duration() == 0;
        }
        song.seekData = seekData;
        return song;
    }

    /**
     * Perl: $song->isPlaylist — the track of the song is a playlist (Slim::Music::Info::isPlaylist). Perl's repeating
     * streams (isRepeatingStream) have no handler here that would be one.
     */
    public boolean isPlaylist() {
        return track != null && ContentTypes.isPlaylist(track.getContent_type()) != null;
    }

    /** External timeline state if this song's protocol handler manages its own track clock (e.g. Connect). */
    public Optional<ExternalPlaybackState> externalPlaybackState() {
        return handler != null ? handler.playbackState(item.url()) : Optional.empty();
    }

    /** Perl: $song->duration — from an external handler or stream if known, else from the track (0 = unknown, radio) */
    @Override
    public double getDuration() {
        Optional<ExternalPlaybackState> external = externalPlaybackState();
        if (external.isPresent()) return external.get().durationSeconds();
        if (duration > 0) return duration;
        return track != null && track.getSecs() != null ? track.getSecs() : 0;
    }

    /** Perl: $song->streambitrate — the bits per second of what the player gets; 0 if not known */
    public int streamBitrate() {
        if (conversion != null) return conversion.bitrate();
        if (remoteBitrate > 0) return remoteBitrate;
        return track != null && track.getBitrate() != null ? track.getBitrate().intValue() : 0;
    }

    /**
     * Perl: $song->canSeek — external streams with their own timeline report it via {@link ExternalPlaybackState};
     * local files seek directly via /stream (FLAC, WAV, MP3) or via ffmpeg (Capability.START); ordinary remote streams,
     * linein: and source: cannot.
     */
    @Override
    public boolean canSeek() {
        Optional<ExternalPlaybackState> external = externalPlaybackState();
        if (external.isPresent()) return external.get().canSeek();
        // Perl: the handler's canSeek — only local files seek; remote, linein: and source: cannot
        if (!handler.isLocal() || streamUrl == null) return false;
        if (transcodeSeekable) return true;
        String path = streamUrl;
        int anchor = path.lastIndexOf('#');
        if (anchor >= 0) path = path.substring(0, anchor);
        return AudioFormats.canSeek(path);
    }

    /** Perl: $song->currentTrackHandler->overridePlayback($client, $url) */
    @Override
    public boolean overridePlayback(PlayerId playerId, Double fadeIn) {
        return handler.overridePlayback(playerId, item.url(), fadeIn);
    }

    /** Perl: $song->isRemote */
    @Override
    public boolean isRemote() {
        return handler.isRemote();
    }

    @Override
    public String toString() {
        return "Song{index=" + index + ", status=" + status + ", url=" + streamUrl + "}";
    }
}
