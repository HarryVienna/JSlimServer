package net.haraldkreuzer.jslimserver.core.transcode;

/**
 * What a conversion can do (Perl: the capability letters of convert.conf, e.g. "# IFB"). Stream modes: how the input
 * gets in; features: what the rule can do with it.
 */
public enum Capability {
    /** I — reads the audio from stdin (a stream the server reads: remote) */
    STDIN,
    /** F — reads a local file */
    FILE,
    /** R — the player fetches the remote URL itself (direct streaming) */
    REMOTE,
    /** T — starts at a time (seeking, CUE tracks) */
    START,
    /** U — ends at a time (CUE tracks) */
    END,
    /** B — limits the bitrate */
    BITRATE,
    /** D — changes the sample rate */
    RESAMPLE,
    /**
     * Reduces the bit depth (no letter in Perl: the LMS does not check it; the SoftSqueeze does not play 24 bit,
     * so the depth is part of the device profile)
     */
    BIT_DEPTH
}
