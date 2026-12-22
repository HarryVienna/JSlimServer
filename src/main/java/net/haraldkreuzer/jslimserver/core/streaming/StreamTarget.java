package net.haraldkreuzer.jslimserver.core.streaming;

import java.nio.file.Path;

/**
 * Describes what to stream for one player request.
 * For normal tracks: just the audio file from start to end.
 * For CUE sheet tracks: a byte-range segment of the audio file.
 *
 * @param stripHeader only the samples, without the header of the file (Perl: Song stripHeader — a WAV or AIFF the
 *                    player gets as pcm)
 */
public record StreamTarget(Path audioFile, Long startMs, Long endMs, long restartOffset, boolean stripHeader)
        implements StreamSource {

    public StreamTarget(Path audioFile, Long startMs, Long endMs) {
        this(audioFile, startMs, endMs, 0, false);
    }

    public StreamTarget(Path audioFile, Long startMs, Long endMs, long restartOffset) {
        this(audioFile, startMs, endMs, restartOffset, false);
    }

    /** The same part of the file, only its samples (Perl: stripHeader) */
    public StreamTarget withoutHeader() {
        return new StreamTarget(audioFile, startMs, endMs, restartOffset, true);
    }

    /**
     * True if this is a virtual CUE sheet track.
     * The first CUE track has startMs=0 (not null), so we check for non-null rather than > 0.
     * Non-CUE tracks are constructed with startMs=null.
     */
    public boolean isCueTrack() {
        return startMs != null;
    }
}
