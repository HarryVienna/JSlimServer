package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * What the server knows about the URLs of one protocol (Perl: a class registered in
 * Slim::Player::ProtocolHandlers). The core asks the handler of a URL instead of telling the protocols apart itself;
 * further protocols (randomplay://, linein:, those of plugins) register as further handlers.
 * {@link ProtocolHandlers} is the table.
 */
public interface ProtocolHandler {

    /** The protocols this handler plays, in lower case (Perl: registerHandler($protocol, $class)) */
    Set<String> protocols();

    /** Perl: $handler->isRemote — the server reads the URL over the network for the player */
    boolean isRemote();

    /**
     * Perl: %localHandlers — the URL is a file of the library. A handler that is neither local nor remote (tmp) still
     * counts as remote for isRemoteURL, as in Perl.
     */
    default boolean isLocal() {
        return false;
    }

    /** The URL the server fetches for a remote URL of this protocol (Perl: a handler based on HTTP that maps its URL) */
    default String fetchUrl(String url) {
        return url;
    }

    /**
     * Perl: $handler->shouldLoop — the sound repeats endlessly (the server's own sounds, tone://). In Perl the player
     * loops its buffer (direct streaming, cont with loop); here the server repeats the stream for every player.
     */
    default boolean shouldLoop() {
        return false;
    }

    /**
     * Perl: the handler's contentType 'src' (Slim::Music::Info::isLineIn, isDigitalInput) — the URL is an input of the
     * player itself, not something to stream
     */
    default boolean isInput() {
        return false;
    }

    /** Perl: LineIn and DigitalInput valueForSourceName — the input of the URL the player switches to (audp), 0 none */
    default int inputValue(String url) {
        return 0;
    }

    /**
     * Perl: $handler->overridePlayback — the handler plays the URL itself instead of a stream (Line-In, Digital-In
     * switch the player's input; Random Mix fills the queue). True: the playback does not open a stream; its state
     * stays as the event left it (Perl: StreamingController _Stream returns).
     *
     * @param fadeIn seconds the volume was to fade in for this URL (an alarm), null if not; Perl does not pass it
     */
    default boolean overridePlayback(PlayerId playerId, String url, Double fadeIn) {
        return false;
    }

    /**
     * The image of a remote URL of this protocol without an image of its own (Perl: $handler->getIcon,
     * getMetadataFor cover); empty for a local one, whose image comes from the library.
     */
    default Optional<String> icon() {
        return Optional.empty();
    }

    /**
     * Perl: $handler->getMetadataFor — what the handler tells about a remote URL of this protocol; empty for a
     * handler without (Line-In, a local file), whose entry shows its own title
     */
    default Optional<RemoteMetadata> metadata(RemoteMetadata.Source source) {
        return Optional.empty();
    }

    /**
     * Opens the audio stream directly for a remote URL without going through HTTP ({@link SourceResolver}), e.g. for
     * local audio capture or custom transports. Called off the player's mailbox on a virtual thread.
     *
     * @param url           the queue entry URL
     * @param titleListener callback for stream title updates (may be called from any thread)
     * @return the opened stream, or empty to fall back to {@link SourceResolver#open(String, Consumer)} with
     *         {@link #fetchUrl(String)}
     * @throws SourceException with a string token if opening fails
     */
    default Optional<RemoteStream> openStream(String url, Consumer<String> titleListener) throws SourceException {
        return Optional.empty();
    }

    /**
     * Live playback timeline and seekability of an external remote stream, overriding the engine's continuous stream
     * timer and default non-seekable remote status; empty for ordinary local files and radio streams.
     */
    default Optional<ExternalPlaybackState> playbackState(String url) {
        return Optional.empty();
    }

    /**
     * Handles a relative track skip ({@code +1} next, {@code -1} previous, {@code 0} restart) on an active external
     * stream instead of advancing or restarting the player's local queue.
     *
     * @return {@code true} if handled externally
     */
    default boolean handleSkip(PlayerId playerId, String url, int direction) {
        return false;
    }

    /**
     * Handles a seek command on an active external stream instead of seeking locally in the playback engine.
     *
     * @return {@code true} if handled externally
     */
    default boolean handleSeek(PlayerId playerId, String url, double seconds, boolean relative) {
        return false;
    }

    /**
     * What to save when a user bookmarks a playing URL as a favorite or preset (e.g. a playlist or album URI behind a
     * live capture stream). Empty keeps the queue entry's own URL, title and image.
     */
    default Optional<Bookmark> bookmark(String url) {
        return Optional.empty();
    }

    /** A player-independent target to save as a favorite or preset ({@code image} may be null). */
    record Bookmark(String url, String title, String image) {
    }
}
