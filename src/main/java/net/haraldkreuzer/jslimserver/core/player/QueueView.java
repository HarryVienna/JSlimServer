package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.playback.Song;

/**
 * The play queue of a player at one moment, for a reader outside the player's mailbox (PlayerQueries#queue): taken in
 * one task of the mailbox, so the values belong together.
 *
 * @param count         the entries of the queue (Perl: Playlist::count)
 * @param playingIndex  the position of the playing entry, else of the current one (Perl: Source::playingSongIndex)
 * @param playing       it plays, also while buffering (Perl: isPlaying)
 * @param playingHasEnd the playing entry has a duration and is no playlist — not a radio stream (Perl:
 *                      playingSong->duration && !playingSong->isPlaylist)
 */
public record QueueView(int count, int playingIndex, boolean playing, boolean playingHasEnd) {

    /** the queue of a player that has none (unknown, before its HELO) */
    public static final QueueView EMPTY = new QueueView(0, 0, false, false);

    /** in the player's mailbox */
    static QueueView of(Playback playback) {
        Song song = playback.playingSong();
        return new QueueView(playback.count(), playback.playingSongIndex(), playback.isPlaying(false),
                song != null && song.getDuration() > 0 && !song.isPlaylist());
    }

    /**
     * Whether a touch on a track asks what to do instead of replacing this queue (Perl: XMLBrowser
     * _defeatDestructiveTouchToPlay, with a client).
     */
    public boolean protectsOnTouch(TouchToPlay mode) {
        return switch (mode) {
            case REPLACE -> false;
            case PROTECT -> true;
            case PROTECT_LONG_QUEUE -> count > 1;
            case PROTECT_WHILE_PLAYING_LONG_QUEUE -> playing && count > 1;
            case PROTECT_UNLESS_RADIO -> playing && playingHasEnd;
        };
    }
}
