package net.haraldkreuzer.jslimserver.core.playback;

/**
 * Where to start a song (Perl: seekdata). The driver turns the time into a byte position of the format.
 *
 * @param timeOffset    seconds from the start of the song
 * @param restartOffset a byte of the stream to go on from, 0 for none (Perl: restartOffset — after a player lost its
 *                      connection, the bytes it has already; the stream goes on from there without a header)
 */
public record SeekData(double timeOffset, long restartOffset) {

    public SeekData(double timeOffset) {
        this(timeOffset, 0);
    }

    /** Perl: restartOffset — the stream goes on at a byte */
    public boolean restarts() {
        return restartOffset > 0;
    }
}
