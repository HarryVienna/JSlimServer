package net.haraldkreuzer.jslimserver.core.queue;

import java.util.OptionalInt;
import java.util.function.IntUnaryOperator;

/**
 * What the {@link PlayQueue} needs from its player: the settings, the grouping of entries for shuffling and the
 * playback, whose song queue refers to positions of the play queue (Perl: the subs of Slim::Player::Playlist call
 * the controller and Slim::Player::Source).
 */
public interface PlayQueueContext {

    // ---- settings ----

    /** Perl: Slim::Player::Playlist::shuffle — 0 off, 1 by track, 2 by album */
    int shuffleMode();

    /** At most so many entries, empty for no limit (ServerSettings.Queue maxLength; Perl: maxPlaylistLength) */
    OptionalInt maxLength();

    /** ServerSettings.Queue balancedShuffle (Perl: useBalancedShuffle) */
    boolean balancedShuffle();

    // ---- grouping for shuffling ----

    /** The artist an entry is spread by in a balanced shuffle, "" if unknown */
    String artistOf(QueueItem item);

    /**
     * The id of the album an entry is grouped by when shuffling by album, 0 for a track without album; null for an
     * entry that cannot have one (remote entries)
     */
    Long albumOf(QueueItem item);

    // ---- playback ----

    /** Perl: Slim::Player::Source::playingSongIndex */
    int playingIndex();

    /** Perl: Slim::Player::Source::streamingSongIndex */
    int streamingIndex();

    /** Perl: $client->isPlaying */
    boolean isPlaying();

    /** Perl: $client->controller()->stop */
    void stop();

    /**
     * The positions changed: renumber the songs of the playback queue (Perl: $song->index)
     */
    void renumber(IntUnaryOperator newPosition);

    /** Perl: $client->execute(['playlist', 'jump', $index, undef, $noplay]) */
    void jump(int index, boolean noplay);

    /** Perl: refreshPlaylist($client, $index) — index null for the playing song */
    void refresh(Integer index);

    /**
     * The entries or their order changed — the player publishes PlaylistChanged, and the playback checks the song it
     * already streams as the next one (Perl: the calls of Slim::Player::Source::flushStreamingSong). Comes once per
     * change, so an operation made of several (load: clear and add) reports several times.
     */
    void changed();

    /**
     * Perl removeTrack: refreshPlaylist with the entry the playlist view shows, unless it shows the playing song
     * (browseplaylistindex)
     */
    void refreshKeepingView();

    /** Perl: the showBriefly of addTracks — the playlist is full (added 0) or almost full */
    void playlistFull(int added, int requested);
}
