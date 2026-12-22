package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.control.settings.PlayerPrefs;
import net.haraldkreuzer.jslimserver.control.settings.ServerPrefs;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A changed setting as Perl's notification prefset server <pref> <value> (Perl: Slim::Utils::Prefs::Base set — for
 * the player's prefs with the player), under the LMS names of the prefs: volume, power, mute, repeat, shuffle,
 * playername and the other settings the player or the server keeps.
 * <p>
 * Unlike Perl: Perl also notifies a pref set to the value it had, and lists and hashes as ARRAY(0x…)/HASH(0x…); Java
 * notifies what changed, and values that are not lists or hashes.
 */
@Component
public class PrefNotifications {

    private static final String NAMESPACE = "server";

    private final RequestNotifier notifier;
    private final Players players;
    private final PlayerPrefs playerPrefs;
    private final ServerPrefs serverPrefs;

    public PrefNotifications(RequestNotifier notifier, Players players, PlayerPrefs playerPrefs,
                             ServerPrefs serverPrefs) {
        this.notifier = notifier;
        this.players = players;
        this.playerPrefs = playerPrefs;
        this.serverPrefs = serverPrefs;
    }

    @EventListener
    public void on(SettingsChanged.PerPlayer<?> change) {
        PlayerId id = change.playerId();
        Player player = players.of(id).orElse(null);
        if (player == null) return;
        for (String name : playerPrefs.changed(change)) {
            notifyPref(player, name, playerPrefs.read(id, name));
        }
    }

    @EventListener
    public void on(SettingsChanged.Global<?> change) {
        for (String name : serverPrefs.changed(change)) {
            notifyPref(null, name, serverPrefs.read(name));
        }
    }

    private void notifyPref(Player player, String name, Optional<Object> value) {
        Object v = value.orElse(null);
        if (v instanceof Collection<?> || v instanceof Map<?, ?>) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_namespace", NAMESPACE);
        params.put("_prefname", name);
        params.put("_newvalue", v);
        notifier.notify(player,Operation.of("prefset", false), params);
    }
}
