package net.haraldkreuzer.jslimserver.core.playback;


/**
 * The settings the playback reads (Perl: server prefs prioritizeNative, bufferSecs; player pref maxBitrate).
 * Implemented by core.player Playback on the typed server and player settings.
 */
public interface PlaybackSettings {

    /** Server pref prioritizeNative (default on): the source's own format first */
    boolean prioritizeNative();

    /** Player pref maxBitrate in kbps, null if not set (then {@link PlayerDevice#defaultMaxBitrate}) */
    Integer maxBitrate();

    /** Server pref bufferSecs (Perl default 3) */
    int bufferSecs();

    /** Player pref replayGainMode — {@link ReplayGain#OFF} … {@link ReplayGain#SMART} */
    default int replayGainMode() {
        return ReplayGain.OFF;
    }

    /** Player pref remoteReplayGain — dB for a remote stream (Perl default −5) */
    default double remoteReplayGain() {
        return -5;
    }

    /** Playlist repeat — 0 off, 1 song, 2 playlist */
    default int repeat() {
        return 0;
    }
}
