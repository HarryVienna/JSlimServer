package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylistPosition;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Perl: Playlist newSongPlaylist — every new song of a player that has a saved playlist loaded writes its position
 * into the playlist (not while shuffling), so loading it again resumes there; played to its end, it starts at the
 * first song again (as in the LMS 9.0, #1213). The file is written in the player's mailbox, as Perl does in its one
 * thread: a slow disk holds up this player's commands, but the writes keep the order of the songs.
 */
@Component
public class SavedPlaylistTracking {

    private final Players players;
    private final SavedPlaylistPosition position;

    public SavedPlaylistTracking(Players players, SavedPlaylistPosition position) {
        this.players = players;
        this.position = position;
    }

    @EventListener
    public void on(PlayerEvent.NewSong event) {
        write(event.playerId(), event.index());
    }

    @EventListener
    public void on(PlayerEvent.QueueFinished event) {
        write(event.playerId(), 0);
    }

    private void write(PlayerId player, int index) {
        players.of(player).flatMap(Player::playback)
                .filter(playback -> playback.loaded() != null && playback.shuffle() == 0)
                .ifPresent(playback -> position.write(playback.loaded(), index));
    }
}
