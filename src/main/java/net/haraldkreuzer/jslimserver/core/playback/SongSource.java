package net.haraldkreuzer.jslimserver.core.playback;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Where the engine's songs come from: the entries of the play queue, what they really play and their source for
 * /stream (Perl: Slim::Player::Song new, getNextSong, open; songStreamController). {@link QueueSongSource} is the
 * one of a player. Every method is called in the player's mailbox, and the callbacks of
 * {@link #resolve} must also run there.
 */
public interface SongSource<S extends PlayableSong> {

    /** Perl: Slim::Player::Playlist::count */
    int count();

    /** A song for the entry at the position (Perl: Song->new), null if there is none or no protocol plays it. */
    S newSong(int index, SeekData seek);

    /** True if the song plays the entry that is at the position now */
    boolean isEntry(S song, int index);

    /**
     * Finds out what the song really plays (Perl: $song->getNextSong — remote playlists, redirects); calls exactly one
     * of the callbacks, at once or later in the mailbox.
     */
    void resolve(S song, Runnable onReady, Consumer<String> onError);

    /**
     * The song must be resolved before it is opened: a remote entry each time it starts, also again (a jump, a stream
     * that ended, a retry) — what was resolved serves one start
     */
    boolean needsResolving(S song);

    /** Opens the source of the song for streaming (Perl: $song->open); a song that needs it was resolved before. */
    OpenResult open(S song, SeekData seek);

    /**
     * Perl: Song::getSeekDataByPosition — where the song goes on when its player has these bytes of the stream; empty
     * if it cannot go on at a byte (a conversion, a remote stream, a part of the file), then it starts again at the
     * time played
     */
    default Optional<ResumePoint> resumePoint(S song, long bytesReceived) {
        return Optional.empty();
    }

    /** Closes the source of the current stream, if any (Perl: songStreamController->close). */
    void close();

    /** Discards a resolved song that will not be opened (stop, queue change, or a newer track). */
    default void discard(S song) { }
}
