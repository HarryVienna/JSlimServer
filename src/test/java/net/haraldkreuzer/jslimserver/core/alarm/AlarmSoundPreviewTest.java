package net.haraldkreuzer.jslimserver.core.alarm;

import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PathContents;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The preview of an alarm sound (Perl: playlistPreviewCommand): the sound plays, then the queue is back. */
class AlarmSoundPreviewTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:12:34:57");
    private static final String SOUND = "tone://chime";

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerControl control = mock(PlayerControl.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final Playback playback = mock(Playback.class);
    private final List<PlayerCommand> commands = new ArrayList<>();
    private final AlarmSounds sounds = mock(AlarmSounds.class);
    private final AlarmSoundPreview preview = new AlarmSoundPreview(players, mailboxes, control,
            new UrlItems(catalog, null, mock(PlaylistService.class), mock(DbUrls.class), mock(LibraryTracks.class),
                    mock(PathContents.class), null, null, null, TestProtocols.HANDLERS), sounds);
    private final Playback.Snapshot queue = new Playback.Snapshot(List.of(RemoteEntry.of("http://radio/1")),
            List.of(0), 0, null, false);

    @BeforeEach
    void setUp() {
        Player player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        mailboxes.of(ID).run(() -> player.playback(playback));
        when(playback.snapshot()).thenReturn(queue);
        when(catalog.trackByUrl(anyString())).thenReturn(Optional.empty());
        when(control.execute(any(PlayerId.class), any())).thenAnswer(call -> commands.add(call.getArgument(1)));
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    @Test
    void theSoundPlaysWithItsTitleAndFadeIn_thenTheQueueIsBack() {
        preview.play(ID, SOUND, "Backup Alarm", 20.0);
        assertThat(commands).containsExactly(new PlayerCommand.Load(List.of(new RemoteEntry(SOUND, "Backup Alarm",
                null, 0)), 0, null, false, PlayerCommand.Origin.ITEM, 20.0));

        preview.stop(ID);
        assertThat(commands.getLast()).isEqualTo(new PlayerCommand.RestoreQueue(queue));
    }

    @Test
    void aStationPlaysWithItsLogo() {
        when(sounds.find("http://swr3")).thenReturn(Optional.of(
                new AlarmSounds.Sound("SWR3", Optional.of("http://swr3"), Optional.of("http://swr3/logo.png"))));
        preview.play(ID, "http://swr3", "SWR3", null);
        assertThat(commands).containsExactly(new PlayerCommand.Load(List.of(new RemoteEntry("http://swr3", "SWR3",
                "http://swr3/logo.png", 0)), 0, null, false, PlayerCommand.Origin.ITEM, null));
    }

    @Test
    void aSecondPreviewKeepsTheQueueOfTheFirst() {
        // Perl saves the first sound as the queue to go back to
        preview.play(ID, SOUND, "One", null);
        preview.play(ID, SOUND, "Two", null);
        preview.stop(ID);

        verify(playback, times(1)).snapshot();
        assertThat(commands.getLast()).isEqualTo(new PlayerCommand.RestoreQueue(queue));
    }

    @Test
    void aStopWithoutPreviewClearsTheQueue() {
        // Perl: stopAndClear, and the temporary playlist to resume does not exist
        preview.stop(ID);
        assertThat(commands).containsExactly(new PlayerCommand.Clear());

        preview.play(ID, SOUND, "One", null);
        preview.stop(ID);
        preview.stop(ID);
        assertThat(commands.getLast()).isEqualTo(new PlayerCommand.Clear());
    }
}
