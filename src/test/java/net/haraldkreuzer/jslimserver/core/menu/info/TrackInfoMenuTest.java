package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.QueueEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.QueueOp;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.QueueView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The information on a track (Perl: Slim::Menu::TrackInfo): what it offers for an entry of the play queue */
class TrackInfoMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:04");

    private final PlayerQueries queries = mock(PlayerQueries.class);
    private final Player player = mock(Player.class);
    private final Track track = new Track();
    private final TrackInfoMenu menu = new TrackInfoMenu(mock(LibraryCatalog.class),
            mock(ContributorService.class), TestTexts.TRANSLATIONS,
            new PlayQueueEntries(queries), new BitrateEntry(queries, TestTexts.TRANSLATIONS));

    @BeforeEach
    void setUp() {
        when(player.id()).thenReturn(ID);
        track.setId(5L);
        track.setTitle("Infra-Red");
        track.setUrl("file:///infra-red.flac");
    }

    private List<DisplayEntry> entries(QueueView queue, boolean inPlaylist, int index) {
        when(queries.queue(ID)).thenReturn(Optional.of(queue));
        return menu.menu(new MenuContext(player, true), new TrackInfoMenu.About(track,
                inPlaylist ? OptionalInt.of(index) : OptionalInt.empty(), null)).items();
    }

    @Test
    void anEntryOfTheQueueIsRemoved_movedBehindThePlayingOne_orPlayed() {
        assertThat(entries(new QueueView(5, 0, true, true), true, 3).subList(0, 3)).containsExactly(
                new QueueEntry(MenuText.token("REMOVE_FROM_PLAYLIST"), new QueueOp.Remove(3)),
                new QueueEntry(MenuText.token("PLAY_NEXT"), new QueueOp.Move(3, 1)),
                new QueueEntry(MenuText.token("PLAY"), new QueueOp.Jump(3)));
    }

    @Test
    void nonApplicableQueueActionsAreOmittedWithoutPlaceholders() {
        // the only entry, and it plays — none of the three queue actions applies
        assertThat(entries(new QueueView(1, 0, true, true), true, 0))
                .noneMatch(QueueEntry.class::isInstance);
        // the next one is already next — only remove and jump are offered
        assertThat(entries(new QueueView(5, 0, true, true), true, 1).stream()
                .filter(QueueEntry.class::isInstance).toList()).containsExactly(
                new QueueEntry(MenuText.token("REMOVE_FROM_PLAYLIST"), new QueueOp.Remove(1)),
                new QueueEntry(MenuText.token("PLAY"), new QueueOp.Jump(1)));
        // the current one while the player is stopped — remove and jump are offered, not move
        assertThat(entries(new QueueView(5, 2, false, true), true, 2).stream()
                .filter(QueueEntry.class::isInstance).toList()).containsExactly(
                new QueueEntry(MenuText.token("REMOVE_FROM_PLAYLIST"), new QueueOp.Remove(2)),
                new QueueEntry(MenuText.token("PLAY"), new QueueOp.Jump(2)));
    }
}
