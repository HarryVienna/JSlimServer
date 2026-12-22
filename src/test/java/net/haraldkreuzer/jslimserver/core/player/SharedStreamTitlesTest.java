package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Perl bug 17174: a new stream title also to the other players of the station */
class SharedStreamTitlesTest {

    private static final String SWR3 = "https://liveradio.swr.de/sw282p3/swr3/play.mp3";
    private static final PlayerId RADIO = PlayerId.of("00:04:20:2b:05:91");

    private final Players players = mock(Players.class);
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final List<Object> published = new CopyOnWriteArrayList<>();
    private final SharedStreamTitles shared = new SharedStreamTitles(players, mailboxes, published::add);

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    /** A player whose playback plays (or not) the entry as its current one */
    private Player player(String mac, RemoteEntry current, boolean playing) {
        Player player = mock(Player.class);
        Playback playback = mock(Playback.class);
        when(player.id()).thenReturn(PlayerId.of(mac));
        when(player.playback()).thenReturn(Optional.of(playback));
        when(playback.isPlaying(false)).thenReturn(playing);
        when(playback.currentIndex()).thenReturn(0);
        when(playback.item(0)).thenReturn(current);
        return player;
    }

    @Test
    void theOtherPlayersThatPlayTheUrlAreToldTheNewTitle() {
        // Perl bug 17174: 'playlist newsong' also to the players that listen to the same station
        Player radio = player(RADIO.value(), RemoteEntry.of(SWR3), true);
        Player same = player("00:04:20:00:00:02", RemoteEntry.of(SWR3), true);
        Player stopped = player("00:04:20:00:00:03", RemoteEntry.of(SWR3), false);
        Player other = player("00:04:20:00:00:04", RemoteEntry.of("http://other.example/live"), true);
        when(players.all()).thenReturn(List.of(radio, same, stopped, other));

        shared.on(new RemoteTitles.TitleChanged(RADIO, SWR3, "Foreigner - Urgent"));
        mailboxes.of(PlayerId.of("00:04:20:00:00:02")).call(() -> null);
        mailboxes.of(PlayerId.of("00:04:20:00:00:03")).call(() -> null);
        mailboxes.of(PlayerId.of("00:04:20:00:00:04")).call(() -> null);

        assertThat(published).containsExactly(new PlayerEvent.StreamTitleChanged(PlayerId.of("00:04:20:00:00:02"),
                "Foreigner - Urgent"));
    }
}
