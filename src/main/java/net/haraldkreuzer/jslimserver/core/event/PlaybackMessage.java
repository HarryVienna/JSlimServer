package net.haraldkreuzer.jslimserver.core.event;

/** What the engine tells the user on the player (Perl: _playersMessage). The name is the string token. */
public enum PlaybackMessage {
    /** Perl: _showTrackwaitStatus for a local song */
    NOW_PLAYING,
    /** Perl: _showTrackwaitStatus for a remote playlist */
    GETTING_TRACK_DETAILS,
    /** Perl: _showTrackwaitStatus for a remote stream */
    GETTING_STREAM_INFO,
    /** Perl: _willRetry */
    RETRYING,
    /** Perl: _errorOpening — the error token is passed along */
    ERROR
}
