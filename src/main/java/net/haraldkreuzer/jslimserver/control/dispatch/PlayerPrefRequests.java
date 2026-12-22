package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.control.settings.PlayerPrefs;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * {@code playerpref <name> ?} and {@code playerpref <name> <value>} (Perl: Slim::Control::Queries prefQuery,
 * Slim::Control::Commands prefCommand with a client). The names are the LMS names of {@link PlayerPrefs}; a name with
 * the namespace of a plugin ({@code plugin.x:name}) has no value for now.
 */
@Component
public class PlayerPrefRequests implements CommandRegistrar {

    private final PlayerPrefs playerPrefs;

    public PlayerPrefRequests(PlayerPrefs playerPrefs) {
        this.playerPrefs = playerPrefs;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("playerpref", "_prefname", "?"), 1, 1, 0, this::query);
        registry.addDispatch(List.of("playerpref", "_prefname", "_newvalue"), 1, 0, 1, this::command);
    }

    /** Perl: prefQuery — the value in the LMS form, an empty one for a pref without value */
    public void query(Request request) {
        Player client = request.getPlayer();
        String name = request.getParam("_prefname");
        if (client == null) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        if (name == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String playerName = ServerPrefRequests.serverName(name);
        request.addResult("_p2", playerName != null
                ? playerPrefs.read(client.id(), playerName).orElse(null) : null);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: prefCommand — a value the setting does not take changes nothing; the command is done anyway */
    public void command(Request request) {
        Player client = request.getPlayer();
        if (client == null) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        String name = request.getParam("_prefname");
        Object value = ServerPrefRequests.newValue(request);
        if (name == null || value == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String playerName = ServerPrefRequests.serverName(name);
        if (playerName != null) playerPrefs.write(client.id(), playerName, value);
        request.setStatus(RequestStatus.DONE);
    }
}
