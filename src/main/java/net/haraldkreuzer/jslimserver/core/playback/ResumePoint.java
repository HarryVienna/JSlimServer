package net.haraldkreuzer.jslimserver.core.playback;

/**
 * Where a song goes on after its player lost the connection, by the bytes the player has (Perl:
 * Song::getSeekDataByPosition).
 */
public sealed interface ResumePoint {

    /** Perl: {streamComplete => 1} — the player has the whole stream already */
    record Complete() implements ResumePoint {}

    /** Perl: the seek data with restartOffset — the stream goes on at this byte */
    record At(SeekData seek) implements ResumePoint {}
}
