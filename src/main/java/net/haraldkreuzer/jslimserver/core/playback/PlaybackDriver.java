package net.haraldkreuzer.jslimserver.core.playback;

import java.time.Duration;

/**
 * What the {@link PlaybackEngine} needs from its player (core.player Playback): the repeat setting, the reshuffle
 * when the playlist starts over, and the timer of the player's mailbox. Every method is called in the mailbox, and
 * {@link #schedule} must also run its task there. The engine's other collaborators are {@link PlayerDevice} and
 * {@link SongSource}; what it reports goes out as domain events.
 */
public interface PlaybackDriver {

    /** Perl: Slim::Player::Playlist::repeat — 0 off, 1 song, 2 playlist */
    int repeat();

    /**
     * The playlist wraps to the start with repeat on (Perl nextsong: reshuffle if shuffle and reshuffleOnRepeat) —
     * true if it was reshuffled
     */
    boolean playlistWrapped();

    /** Player pref fadeInDuration — seconds the volume fades in when playback starts or resumes, 0 none */
    default double fadeInDuration() {
        return 0;
    }

    /** Runs the task in the mailbox after the delay (Perl: Slim::Utils::Timers::setTimer). */
    void schedule(Runnable task, Duration delay);
}
