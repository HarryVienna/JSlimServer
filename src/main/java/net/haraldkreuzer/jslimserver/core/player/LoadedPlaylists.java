package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * The saved playlist loaded on the players (currentPlaylist, playlist_name in status) follows a deleted, renamed or
 * reordered playlist (Perl: playlistsDeleteCommand, playlistsRenameCommand — the loop over
 * Slim::Player::Client::clients). Each
 * player in its own mailbox: the library change comes from whoever deleted or renamed it.
 */
@Component
public class LoadedPlaylists {

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;

    public LoadedPlaylists(Players players, PlayerMailboxes mailboxes, ApplicationEventPublisher events) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.events = events;
    }

    /** Perl: playlistsDeleteCommand — currentPlaylist(0), which reads as no playlist */
    @TransactionalEventListener(fallbackExecution = true)
    public void on(LibraryEvent.SavedPlaylistDeleted deleted) {
        forEachLoading(deleted.playlistId(), playback -> playback.loaded(null));
    }

    /** Perl: playlistsRenameCommand — "tell clients to pick up the new name" */
    @TransactionalEventListener(fallbackExecution = true)
    public void on(LibraryEvent.SavedPlaylistRenamed renamed) {
        forEachLoading(renamed.playlist().getId(), playback -> playback.loaded(renamed.playlist()));
    }

    /**
     * The play queue no longer has the entries of the playlist in its order: it is none of the playlist any more, or
     * its position would be written into the playlist as a wrong one (as in the LMS 9.2, #1761)
     */
    @TransactionalEventListener(fallbackExecution = true)
    public void on(LibraryEvent.SavedPlaylistReordered reordered) {
        forEachLoading(reordered.playlistId(), playback -> playback.loaded(null));
    }

    /**
     * The change in the mailbox of each player that has the playlist loaded, with currentPlaylistUpdateTime. At once
     * for the player whose mailbox runs the request (the rest of the request sees it, as in Perl), queued for the
     * others: a player does not wait for another one.
     */
    private void forEachLoading(Long playlistId, Consumer<Playback> change) {
        for (Player player : players.all()) {
            PlayerMailbox mailbox = mailboxes.of(player.id());
            Runnable task = () -> player.playback().ifPresent(playback -> {
                Track loaded = playback.loaded();
                if (loaded == null || !Objects.equals(loaded.getId(), playlistId)) return;
                change.accept(playback);
                playback.touch();
                events.publishEvent(new PlayerEvent.LoadedPlaylistChanged(player.id()));
            });
            if (mailbox.isCurrent()) task.run();
            else mailbox.post(task);
        }
    }
}
