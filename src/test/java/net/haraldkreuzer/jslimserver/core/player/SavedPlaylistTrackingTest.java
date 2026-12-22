package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylistPosition;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The position of the loaded saved playlist follows the songs (Perl: Playlist newSongPlaylist) */
class SavedPlaylistTrackingTest {

    private static final PlayerId PLAYER = PlayerId.of("00:04:20:00:00:01");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final SavedPlaylistPosition position = mock(SavedPlaylistPosition.class);
    private final SavedPlaylistTracking tracking = new SavedPlaylistTracking(players, position);
    private final Playback playback = mock(Playback.class);
    private final Track playlist = new Track();

    SavedPlaylistTrackingTest() {
        Player player = players.connect(PLAYER, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        mailboxes.of(PLAYER).run(() -> player.playback(playback));
        when(playback.loaded()).thenReturn(playlist);
    }

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    @Test
    void aNewSongIsThePosition() {
        mailboxes.of(PLAYER).run(() -> tracking.on(new PlayerEvent.NewSong(PLAYER, 3)));
        verify(position).write(playlist, 3);
    }

    @Test
    void afterItsEndThePlaylistStartsAtTheFirstSong() {
        mailboxes.of(PLAYER).run(() -> tracking.on(new PlayerEvent.QueueFinished(PLAYER)));
        verify(position).write(playlist, 0);
    }

    @Test
    void notWhileShuffling_norWithoutASavedPlaylist() {
        when(playback.shuffle()).thenReturn(1);
        mailboxes.of(PLAYER).run(() -> tracking.on(new PlayerEvent.QueueFinished(PLAYER)));
        when(playback.shuffle()).thenReturn(0);
        when(playback.loaded()).thenReturn(null);
        mailboxes.of(PLAYER).run(() -> tracking.on(new PlayerEvent.NewSong(PLAYER, 3)));
        verifyNoInteractions(position);
    }
}
