package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * The playback is the state of the player that changes while it plays: only the player's mailbox reads and sets it
 * (one player, one thread). Readers outside get a snapshot from PlayerQueries.
 */
class PlayerPlaybackTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");
    private static final PlayerId OTHER = PlayerId.of("00:04:20:dd:dd:dd");

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Player player = new Player(ID);

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    @Test
    void theMailboxOfThePlayerSetsAndReadsItsPlayback() {
        Playback playback = mock(Playback.class);

        mailboxes.of(ID).run(() -> player.playback(playback));

        Optional<Playback> read = mailboxes.of(ID).call(() -> player.playback());
        assertThat(read).contains(playback);
    }

    @Test
    void anyOtherThread_evenTheMailboxOfAnotherPlayer_isRefused() {
        assertThatThrownBy(player::playback).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(ID.toString());
        assertThatThrownBy(() -> player.playback(mock(Playback.class))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(player::playsInput).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> mailboxes.of(OTHER).call(() -> player.playback()))
                .isInstanceOf(IllegalStateException.class);
    }
}
