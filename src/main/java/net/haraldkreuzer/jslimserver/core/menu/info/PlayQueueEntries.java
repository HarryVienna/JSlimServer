package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.QueueEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.QueueOp;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.QueueView;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The first entries of the info of a track or a stream (Perl: Slim::Menu::TrackInfo addTrackEnd, addTrackNext,
 * playTrack): add it to the play queue, play it next, play it. For an entry of the queue itself (its position is
 * given; Perl: menuContext playlist) they remove it, move it behind the playing one, or jump to it — returning only
 * the actions that apply to the current queue state. None without a player or before its HELO.
 */
@Component
public class PlayQueueEntries {

    /** Number of leading action slots (add/remove, play next/move, play/jump) */
    public static final int ACTION_SLOTS = 3;

    private final PlayerQueries playerQueries;

    public PlayQueueEntries(PlayerQueries playerQueries) {
        this.playerQueries = playerQueries;
    }

    private Optional<QueueView> queue(MenuContext context) {
        return context.player() != null ? playerQueries.queue(context.player().id()) : Optional.empty();
    }

    /** Perl: addTrackEnd — "Remove from playlist" in the play queue */
    List<DisplayEntry> addToEnd(MenuContext context, OptionalInt position, long trackId) {
        Optional<QueueView> queue = queue(context);
        if (queue.isEmpty()) return List.of();
        if (position.isPresent()) {
            // Do not offer removal if only one item is in the playlist
            if (queue.get().count() < 2) return List.of();
            return List.of(new QueueEntry(MenuText.token("REMOVE_FROM_PLAYLIST"),
                    new QueueOp.Remove(position.getAsInt())));
        }
        return List.of(new Enqueue(MenuText.token("ADD_TO_END"), new Playable.Track(trackId), Placement.END));
    }

    /** Perl: addTrackNext — in the play queue: move it behind the playing track */
    List<DisplayEntry> playNext(MenuContext context, OptionalInt position, long trackId) {
        Optional<QueueView> queue = queue(context);
        if (queue.isEmpty()) return List.of();
        MenuText title = MenuText.token("PLAY_NEXT");
        if (position.isPresent()) {
            // Do not offer move if only one item is in the playlist
            if (queue.get().count() < 2) return List.of();

            int index = position.getAsInt();
            int playing = queue.get().playingIndex();
            // Do not offer move if this is the current track or already the next track
            if (index == playing || index == playing + 1) return List.of();
            return List.of(new QueueEntry(title, new QueueOp.Move(index, index > playing ? playing + 1 : playing)));
        }
        return List.of(new Enqueue(title, new Playable.Track(trackId), Placement.NEXT));
    }

    /** Perl: playTrack — "Play Song" in the play queue is jump */
    List<DisplayEntry> play(MenuContext context, OptionalInt position, long trackId) {
        Optional<QueueView> queue = queue(context);
        if (queue.isEmpty()) return List.of();
        MenuText title = MenuText.token("PLAY");
        if (position.isPresent()) {
            // Do not offer jump if this is the current track and already playing
            if (position.getAsInt() == queue.get().playingIndex() && queue.get().playing()) return List.of();
            return List.of(new QueueEntry(title, new QueueOp.Jump(position.getAsInt())));
        }
        return List.of(new Enqueue(title, new Playable.Track(trackId), Placement.PLAY));
    }
}
