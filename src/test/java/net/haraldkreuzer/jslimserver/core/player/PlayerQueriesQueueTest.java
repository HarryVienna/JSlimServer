package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The play queue of a player for readers outside its mailbox: a snapshot taken in one task of the mailbox */
class PlayerQueriesQueueTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");
    private static final PlayerId UNKNOWN = PlayerId.of("00:04:20:dd:dd:dd");

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Players players = mock(Players.class);
    private final Player player = mock(Player.class);
    private final Playback playback = mock(Playback.class);
    private final PlayerQueries queries = new PlayerQueries(mailboxes, mock(PlayerSettingsService.class), players,
            mock(RemoteTitles.class));

    @BeforeEach
    void player() {
        when(player.id()).thenReturn(ID);
        when(player.playback()).thenReturn(Optional.of(playback));
        when(players.of(ID)).thenReturn(Optional.of(player));
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    private static Song song(double duration, boolean playlist) {
        Song song = mock(Song.class);
        when(song.getDuration()).thenReturn(duration);
        when(song.isPlaylist()).thenReturn(playlist);
        return song;
    }

    @Test
    void theQueueAsItIs_readInTheMailbox() {
        AtomicReference<Boolean> inMailbox = new AtomicReference<>();
        when(playback.count()).thenAnswer(call -> {
            inMailbox.set(mailboxes.of(ID).isCurrent());
            return 3;
        });
        when(playback.playingSongIndex()).thenReturn(1);
        when(playback.isPlaying(false)).thenReturn(true);
        Song track = song(215, false);
        when(playback.playingSong()).thenReturn(track);

        assertThat(queries.queue(ID)).contains(new QueueView(3, 1, true, true));
        assertThat(inMailbox.get()).isTrue();
    }

    @Test
    void bufferingCountsAsPlaying() {
        when(playback.count()).thenReturn(2);
        when(playback.isPlaying()).thenReturn(false);
        when(playback.isPlaying(false)).thenReturn(true);
        Song track = song(180, false);
        when(playback.playingSong()).thenReturn(track);

        assertThat(queries.queue(ID)).contains(new QueueView(2, 0, true, true));
    }

    @Test
    void aStation_aPlaylist_orNothingPlaying_hasNoEnd() {
        when(playback.count()).thenReturn(1);
        Song station = song(0, false);
        when(playback.playingSong()).thenReturn(station);
        assertThat(queries.queue(ID).orElseThrow().playingHasEnd()).isFalse();

        Song playlist = song(300, true);
        when(playback.playingSong()).thenReturn(playlist);
        assertThat(queries.queue(ID).orElseThrow().playingHasEnd()).isFalse();

        when(playback.playingSong()).thenReturn(null);
        assertThat(queries.queue(ID).orElseThrow().playingHasEnd()).isFalse();
    }

    @Test
    void noQueue_forAnUnknownPlayer_orBeforeItsHelo() {
        assertThat(queries.queue(UNKNOWN)).isEmpty();

        when(player.playback()).thenReturn(Optional.empty());
        assertThat(queries.queue(ID)).isEmpty();
    }

    @Test
    void theEntryAtAPositionOfThePlayingOrder() {
        RemoteEntry station = RemoteEntry.of("http://radio.example/live");
        when(playback.item(2)).thenReturn(station);

        assertThat(queries.queued(ID, 2)).containsSame(station);
        assertThat(queries.queued(ID, 5)).isEmpty();
        assertThat(queries.queued(UNKNOWN, 2)).isEmpty();
    }
}
