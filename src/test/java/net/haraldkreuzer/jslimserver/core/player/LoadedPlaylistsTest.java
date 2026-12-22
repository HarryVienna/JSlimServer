package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The loaded playlist of the players follows a deleted or renamed saved playlist (Perl: playlistsDeleteCommand,
 * playlistsRenameCommand), each player in its own mailbox.
 */
class LoadedPlaylistsTest {

    private static final PlayerId FIRST = PlayerId.of("00:04:20:00:00:01");
    private static final PlayerId SECOND = PlayerId.of("00:04:20:00:00:02");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final List<Object> events = Collections.synchronizedList(new ArrayList<>());
    private final ApplicationEventPublisher publisher = events::add;
    private final LoadedPlaylists loadedPlaylists = new LoadedPlaylists(players, mailboxes, publisher);

    private final Playback first = mock(Playback.class);
    private final Playback second = mock(Playback.class);
    private final Track playlist = playlist(7, "Old");

    LoadedPlaylistsTest() {
        connect(FIRST, first);
        connect(SECOND, second);
        when(first.loaded()).thenReturn(playlist);
        when(second.loaded()).thenReturn(playlist(8, "Other"));
    }

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    /** a player with its playback, attached in its mailbox as at its HELO */
    private void connect(PlayerId id, Playback playback) {
        Player player = players.connect(id, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        mailboxes.of(id).run(() -> player.playback(playback));
    }

    private static Track playlist(long id, String title) {
        Track track = new Track();
        track.setId(id);
        track.setTitle(title);
        track.setContent_type("ssp");
        return track;
    }

    /** The tasks the event gave the players' mailboxes are done */
    private void drain() {
        mailboxes.of(FIRST).run(() -> { });
        mailboxes.of(SECOND).run(() -> { });
    }

    /** Perl: playlistsRenameCommand — "tell clients to pick up the new name" */
    @Test
    void aRenamedPlaylistGetsItsNewNameOnThePlayerThatHasItLoaded() {
        Track renamed = playlist(7, "New");

        loadedPlaylists.on(new LibraryEvent.SavedPlaylistRenamed(renamed));
        drain();

        var order = inOrder(first);
        order.verify(first).loaded(renamed);
        order.verify(first).touch();
        verify(second, never()).loaded(any());
        verify(second, never()).touch();
        assertThat(events).containsExactly(new PlayerEvent.LoadedPlaylistChanged(FIRST));
    }

    /** Perl: playlistsDeleteCommand — "must send defined, but falsy value" */
    @Test
    void aDeletedPlaylistIsForgottenByThePlayerThatHasItLoaded() {
        loadedPlaylists.on(new LibraryEvent.SavedPlaylistDeleted(7));
        drain();

        verify(first).loaded(null);
        verify(first).touch();
        verify(second, never()).loaded(any());
        assertThat(events).containsExactly(new PlayerEvent.LoadedPlaylistChanged(FIRST));
    }

    /** Its queue has the old order: its position would be a wrong one in the playlist */
    @Test
    void aReorderedPlaylistIsForgottenByThePlayerThatHasItLoaded() {
        loadedPlaylists.on(new LibraryEvent.SavedPlaylistReordered(7));
        drain();

        verify(first).loaded(null);
        verify(second, never()).loaded(any());
        assertThat(events).containsExactly(new PlayerEvent.LoadedPlaylistChanged(FIRST));
    }

    @Test
    void eachPlayerChangesInItsOwnMailbox() {
        when(second.loaded()).thenReturn(playlist);
        List<String> threads = Collections.synchronizedList(new ArrayList<>());
        doAnswer(call -> threads.add("first:" + mailboxes.of(FIRST).isCurrent())).when(first).loaded(any());
        doAnswer(call -> threads.add("second:" + mailboxes.of(SECOND).isCurrent())).when(second).loaded(any());

        loadedPlaylists.on(new LibraryEvent.SavedPlaylistDeleted(7));
        drain();

        assertThat(threads).containsExactlyInAnyOrder("first:true", "second:true");
    }

    /** The request ran in the first player's mailbox: its change is done before the request goes on (Perl order) */
    @Test
    void thePlayerOfTheRequestChangesAtOnce() {
        mailboxes.of(FIRST).run(() -> {
            loadedPlaylists.on(new LibraryEvent.SavedPlaylistDeleted(7));
            verify(first).loaded(null);
        });
    }
}
