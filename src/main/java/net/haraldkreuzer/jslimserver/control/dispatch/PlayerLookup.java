package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.springframework.stereotype.Component;

/**
 * How an LMS request names its player (Perl: Slim::Player::Client::getClient): the player id, the ip:port or the ip
 * it connects from, its name, or the id in other case. The players are those that said HELO since the start, also
 * the disconnected ones (Perl: the clients are kept until forgotten).
 */
@Component
public class PlayerLookup {

    private final Players players;
    private final PlayerSettingsService settings;

    public PlayerLookup(Players players, PlayerSettingsService settings) {
        this.players = players;
        this.settings = settings;
    }

    /** Perl: getClient($id) — null if no player is named so */
    public Player find(String id) {
        if (id == null || id.isEmpty()) return null;
        if (PlayerId.isValid(id)) {
            // Perl: a forgotten client is not in %clientHash
            Player exact = players.of(PlayerId.of(id)).filter(player -> !player.forgotten()).orElse(null);
            if (exact != null && exact.id().value().equals(id)) return exact;
        }
        for (Player player : players.all()) {
            String ipport = player.remoteAddress()
                    .map(address -> address.getAddress().getHostAddress() + ":" + address.getPort()).orElse("");
            if (ipport.equals(id) || ipport.startsWith(id + ":")) return player;
            if (id.equals(settings.get(PlayerSettings.AREA, player.id()).name())) return player;
            if (id.equalsIgnoreCase(player.id().value())) return player;
        }
        return null;
    }
}
