package net.haraldkreuzer.jslimserver.core.player;

import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Forgetting a player (Perl: forget_disconnected_client, clientForgetCommand, Client::forgetClient) */
class PlayerForgettingTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:ff:00:04");

    private final Players players = new Players();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final List<Object> events = new ArrayList<>();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerForgetting forgetting = new PlayerForgetting(players, mailboxes, settings, events::add);
    private final Player player = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(4, 137, ID, ""),
            "137");

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    /** forgetting runs in the player's mailbox (as from the timer or the command) */
    private boolean forget() {
        return mailboxes.of(ID).call(() -> forgetting.forget(ID));
    }

    @Test
    void aConnectedPlayerIsNotForgotten() {
        // Perl: Bug 6508 — not forgetting as connected again
        assertThat(forget()).isFalse();
        assertThat(players.all()).contains(player);
        assertThat(events).isEmpty();
    }

    @Test
    void aDisconnectedOneIsNotListed_untilItsNextHelo() {
        player.disconnect();
        assertThat(forget()).isTrue();
        assertThat(players.all()).doesNotContain(player);
        assertThat(players.of(ID)).contains(player);   // its queue stays for the resume
        assertThat(events).containsExactly(new PlayerEvent.Forgotten(ID));

        players.connect(ID, TestDevice.silent(), DeviceProfiles.of(4, 137, ID, ""), "137");
        assertThat(players.all()).contains(player);
    }

    @Test
    void forgettingAfterFiveMinutes_withoutPlaybackNothingIsKept() {
        player.disconnect();
        mailboxes.of(ID).run(() -> forgetting.forgetDisconnected(ID));
        assertThat(players.all()).doesNotContain(player);
        // no playback attached: nothing to keep
        verifyNoInteractions(settings);
        assertThat(PlayerForgetting.FORGET_AFTER.toSeconds()).isEqualTo(300);
    }

    @Test
    void forgettingClosesAndDropsEphemeralAttachments() {
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        Player.Key<AutoCloseable> key = Player.Key.perPlayer("ephemeral", p -> () -> closed.set(true));
        AutoCloseable first = player.get(key);
        player.disconnect();

        assertThat(forget()).isTrue();
        assertThat(closed).isTrue();
        assertThat(player.find(key)).isEmpty();
        assertThat(player.get(key)).isNotSameAs(first);
    }
}
