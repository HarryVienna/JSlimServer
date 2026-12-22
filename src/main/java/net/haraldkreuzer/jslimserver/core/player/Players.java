package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The players the server knows: one {@link Player} each, from its first HELO
 * on; forgotten ones ({@link PlayerForgetting}) are not listed. Connecting and closing run in the player's mailbox
 * ({@code core.connect.PlayerConnections}, at the HELO and after the last frame of the connection).
 */
@Component
public class Players {

    private final Map<PlayerId, Player> players = new ConcurrentHashMap<>();

    /** At the HELO: a new player, or a known one on its new connection */
    public Player connect(PlayerId id, DeviceConnection connection, DeviceProfile profile, String revision) {
        Player player = players.computeIfAbsent(id, Player::new);
        player.connect(connection, profile, revision);
        return player;
    }

    /** The connection closed: the player is disconnected, unless it has reconnected on a newer one meanwhile */
    public void closed(PlayerId id, DeviceConnection connection) {
        of(id).filter(player -> player.connection() == connection).ifPresent(Player::disconnect);
    }

    /** A known player, connected or not */
    public Optional<Player> of(PlayerId id) {
        return Optional.ofNullable(players.get(id));
    }

    /** A player that is connected now */
    public Optional<Player> connected(PlayerId id) {
        return of(id).filter(Player::connected);
    }

    /** All known players, not the forgotten ones (Perl: Slim::Player::Client::clients) */
    public Collection<Player> all() {
        return players.values().stream().filter(player -> !player.forgotten()).toList();
    }

    /**
     * Perl: Client::forgetClient — the player is not listed any more; its next HELO makes it new again. Its play queue
     * stays (Perl keeps it in the database: persistPlaylists) for the resume at the next connect.
     */
    public void forget(PlayerId id) {
        of(id).ifPresent(Player::forget);
    }
}
