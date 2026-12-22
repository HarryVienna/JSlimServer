package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;

/**
 * The player device as the playback sees it: start, stop, pause the stream and what the device reports.
 * Implemented by core.slimproto StreamDevice: the playback does not know the protocol of the player. Every method is
 * called in the player's mailbox.
 */
public interface PlayerDevice<S extends PlayableSong> {

    /** What the device decodes and how much (Perl: formats, maxSupportedSamplerate …) */
    DeviceProfile profile();

    /** Starts streaming (Perl: $player->play) — true if the player started. */
    boolean stream(StreamRequest<S> request);

    /** Perl: _stopClient — stop the player and close its data stream. */
    void stop();

    /** Perl: $player->flush — drops the song streamed for after the playing one, which plays on. */
    void flush();

    /** Perl: $player->pause — after the short fade-out of the engine ({@link #fadeVolume}). */
    void pause();

    /** Perl: $player->resume (unpause; also starts a player waiting for its buffer threshold, bug 9125). */
    void resume();

    /** Perl: $player->volume(0, 1) — silent until a fade brings the volume up (core.player VolumeFades). */
    default void silence() {
    }

    /** Perl: _Stream, Bug 10310 — the stored volume again: a fade or the silence before one ends. */
    default void resetVolume() {
    }

    /**
     * Perl: $player->fade_volume($seconds, $done) — up from silence to the stored volume (positive) or down to silence
     * (negative); done is called at the end, also when the user changes the volume (may be null).
     */
    default void fadeVolume(double seconds, Runnable done) {
        if (done != null) done.run();
    }

    /** Perl: $player->rebuffer — after an output underrun. */
    void rebuffer();

    /** Perl: $player->isReadyToStream($song, $playingSong) */
    boolean isReadyToStream(S song, S playingSong);

    /** Perl: $player->isBufferReady */
    boolean isBufferReady();

    /** Perl: $player->reportsTrackStart — false: the engine starts the song itself after streaming. */
    boolean reportsTrackStart();

    /** Seconds the player has played of the current stream (Perl: songElapsedSeconds), null if it does not report it. */
    Double songElapsedSeconds();

    /** Fill level of the player's buffer, 0..1 (Perl: $client->usage). */
    double bufferUsage();

    /** Bytes in the player's decode buffer, the encoded stream (Perl: bufferFullness) */
    int bufferFullness();

    /** Bytes in the player's output buffer, decoded audio (Perl: outputBufferFullness) */
    int outputBufferFullness();

    /**
     * The bitrate limit when the player pref maxBitrate is not set (Perl: Prefs::maxRate — 0, no limit, for the
     * Squeezebox2 family and wired players, else 320).
     */
    int defaultMaxBitrate();
}
