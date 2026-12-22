package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The players coming and going as Perl's notifications (CLI listen):
 * client new (Perl: Slim::Player::Client new), client reconnect and client disconnect (Perl: Slim::Networking::Slimproto).
 * client forget is the command itself.
 */
@Component
public class ClientNotifications {

    private final RequestNotifier notifier;
    private final Players players;

    public ClientNotifications(RequestNotifier notifier, Players players) {
        this.notifier = notifier;
        this.players = players;
    }

    @EventListener
    public void on(PlayerEvent.Connected event) {
        notifyClient(event.playerId(), "new");
    }

    @EventListener
    public void on(PlayerEvent.Reconnected event) {
        notifyClient(event.playerId(), "reconnect");
    }

    @EventListener
    public void on(PlayerEvent.Disconnected event) {
        notifyClient(event.playerId(), "disconnect");
    }

    private void notifyClient(PlayerId playerId, String what) {
        players.of(playerId).ifPresent(player ->
                notifier.notify(player, Operation.of("client", what, false), null));
    }
}
