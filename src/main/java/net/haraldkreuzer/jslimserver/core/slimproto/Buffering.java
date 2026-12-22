package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Buffering.Stage;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Watches the player's buffer while a stream buffers or rebuffers (Perl: Player::buffering, rebuffer, _buffering): every
 * 0.3 s how full the decode and the output buffer are against their thresholds, as {@link PlayerEvent.Buffering} for
 * the display; a rebuffering resumes the playback when the buffer is full and gives up after 30 s with a restart at
 * the same place. Part of the {@link StreamDevice}; in the player's mailbox.
 */
final class Buffering {

    private static final Logger LOGGER = LoggerFactory.getLogger(Buffering.class);

    /** Perl: the first check 0.125 s after the start */
    private static final Duration FIRST = Duration.ofMillis(125);
    /** Perl: "was .125 but too fast sometimes in wireless settings" */
    private static final Duration NEXT = Duration.ofMillis(300);
    /** Perl: Bug 6712, give up after 30s */
    private static final double GIVE_UP = 30;

    private final PlayerId playerId;
    private final StreamDevice device;
    private final Supplier<PlaybackEngine<Song>> engine;
    private final BooleanSupplier powerOn;
    private final PlayerMailbox mailbox;
    private final Consumer<PlayerEvent> events;
    /** epoch seconds */
    private final DoubleSupplier clock;

    private int threshold;
    private int outputThreshold;
    private String title;
    /** Perl: bufferStarted — when the buffering began (epoch seconds), 0 when it is over */
    private double started;
    private ScheduledFuture<?> timer;

    Buffering(PlayerId playerId, StreamDevice device, Supplier<PlaybackEngine<Song>> engine, BooleanSupplier powerOn,
              PlayerMailbox mailbox, Consumer<PlayerEvent> events, DoubleSupplier clock) {
        this.playerId = playerId;
        this.device = device;
        this.engine = engine;
        this.powerOn = powerOn;
        this.mailbox = mailbox;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Perl: buffering($bufferThreshold, $outputThreshold), rebuffer — a timer for feedback during buffering; the
     * thresholds in bytes of the decode and the output buffer
     */
    void start(int threshold, int outputThreshold, String title) {
        stop();
        this.threshold = Math.max(threshold, 1);
        this.outputThreshold = outputThreshold;
        this.title = title;
        this.started = now();
        timer = mailbox.schedule(this::tick, FIRST);
    }

    /** Perl: killTimers($client, \&_buffering) — at pause, resume, stop */
    void stop() {
        if (timer != null) timer.cancel(false);
        timer = null;
    }

    /** Perl: _buffering */
    private void tick() {
        timer = null;
        PlaybackEngine<Song> engine = this.engine.get();
        int buffering = engine.buffering();
        double startedAt = started;

        // If the track has started, stop displaying buffering status; Bug 6549, if the user powers off, stop
        if (buffering == 0 || !powerOn.getAsBoolean()) {
            started = 0;
            publish(Stage.DONE, 0, startedAt);
            return;
        }

        // Bug 6712, give up after 30s
        if (buffering == 2 && now() > startedAt + GIVE_UP) {
            LOGGER.info("{}: rebuffering failed, restarting", playerId);
            started = 0;
            publish(Stage.FAILED, 0, startedAt);
            engine.jumpToTime(engine.playingSongElapsed(), false, true);   // restart
            return;
        }

        // Bug 1827, display better buffering feedback while we wait for data
        int fullness = device.bufferFullness();
        int outputFullness = device.outputBufferFullness();
        LOGGER.debug("{}: Buffering... {} / {}, output {} / {}", playerId, fullness, threshold, outputFullness,
                outputThreshold);
        double fraction = fullness / (double) threshold;
        if (outputThreshold > 0 && outputFullness > 0) fraction += outputFullness / (double) outputThreshold;
        int percent = (int) (fraction * 100);
        boolean stillBuffering = percent < 100;

        if (!stillBuffering && buffering == 2 && started != 0) {
            device.bufferReady();
            engine.playerBufferReady();
            started = 0;   // marker that we are no longer rebuffering
        }

        Stage stage = percent == 0 && buffering == 1 ? Stage.CONNECTING
                : buffering < 2 ? Stage.BUFFERING : Stage.REBUFFERING;
        publish(stage, Math.min(percent, 99), startedAt);

        if (stillBuffering) {
            // call again unless we've reached the threshold; so we get another update soon
            timer = mailbox.schedule(this::tick, NEXT);
            device.requestStatus();
        } else {
            // all done buffering, refresh the screen
            started = 0;
            publish(Stage.DONE, 0, startedAt);
        }
    }

    private void publish(Stage stage, int percent, double startedAt) {
        events.accept(new PlayerEvent.Buffering(playerId, stage, percent, title, startedAt));
    }

    private double now() {
        return clock.getAsDouble();
    }
}
