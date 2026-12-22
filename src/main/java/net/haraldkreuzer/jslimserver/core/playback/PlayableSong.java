package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

/**
 * A song in the queue of the engine (Perl: Slim::Player::Song). The driver creates it; the engine keeps its status,
 * retry state and start offset.
 */
public interface PlayableSong {

    /** Position in the playlist (Perl: index); renumbered when the playlist changes. */
    int getIndex();

    SongStatus getStatus();

    void setStatus(SongStatus status);

    /** Seconds, 0 if unknown (radio). Perl: duration */
    double getDuration();

    /** Perl: canSeek */
    boolean canSeek();

    /** Perl: isRemote */
    boolean isRemote();

    /**
     * Perl: $song->currentTrackHandler->overridePlayback — the handler of the URL plays it itself (Line-In switches
     * the input, Random Mix fills the queue); true: no stream is opened
     *
     * @param fadeIn seconds the volume was to fade in, null if not
     */
    default boolean overridePlayback(PlayerId playerId, Double fadeIn) {
        return false;
    }

    /** A live stream (Perl: isLive). */
    boolean isLive();

    /** Where this song starts (Perl: seekdata of Song->new and Song->open), null for the beginning. */
    SeekData getSeekData();

    void setSeekData(SeekData seekData);

    /** Seconds from the start of the song where streaming began (Perl: startOffset). */
    double getStartOffsetSeconds();

    void setStartOffsetSeconds(double seconds);

    RetryState getRetry();

    void setRetry(RetryState retry);
}
