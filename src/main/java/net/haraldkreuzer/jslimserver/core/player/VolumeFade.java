package net.haraldkreuzer.jslimserver.core.player;

import java.util.OptionalDouble;
import java.util.concurrent.ScheduledFuture;

/**
 * A running volume fade of one player (Perl: the hash $f of Player::fade_volume / _fadeVolumeUpdate). Kept by the
 * {@link Player}, changed only in its mailbox by {@link VolumeFades}.
 */
final class VolumeFade {

    final double startVolume;
    final double endVolume;
    /** Epoch seconds */
    final double startTime;
    /** Volume per second, negative when fading down; 0: the fade ends at once */
    final double rate;
    /** Called once at the end, also when the user changes the volume (Perl: Bug 9752 — always call callback) */
    final Runnable done;
    ScheduledFuture<?> timer;

    VolumeFade(double startVolume, double endVolume, double startTime, double rate, Runnable done) {
        this.startVolume = startVolume;
        this.endVolume = endVolume;
        this.startTime = startTime;
        this.rate = rate;
        this.done = done;
    }

    /**
     * Perl: _fadeVolumeUpdate — the volume at this time (epoch seconds), computed from the time since the start; empty
     * when the fade has reached its end volume by then (or has no rate)
     */
    OptionalDouble volumeAt(double now) {
        double volume = startVolume + (now - startTime) * rate;
        boolean reached = rate == 0 || rate < 0 && volume < endVolume || rate > 0 && volume > endVolume;
        return reached ? OptionalDouble.empty() : OptionalDouble.of(volume);
    }

    void cancelTimer() {
        if (timer != null) timer.cancel(false);
        timer = null;
    }
}
