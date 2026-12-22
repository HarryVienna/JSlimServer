package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerForgetting;
import net.haraldkreuzer.jslimserver.core.slimproto.ServerSwitch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The commands client forget and connect (Perl: Slim::Control::Commands clientForgetCommand, clientConnectCommand)
 */
@Component
public class ClientRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClientRequests.class);

    private final PlayerForgetting forgetting;
    private final ServerSwitch serverSwitch;

    public ClientRequests(PlayerForgetting forgetting, ServerSwitch serverSwitch) {
        this.forgetting = forgetting;
        this.serverSwitch = serverSwitch;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("client", "forget"), 1, 0, 0, this::forget);
        registry.addDispatch(List.of("connect", "_where"), 1, 0, 0, this::connect);
    }

    /**
     * Perl: clientConnectCommand — connect &lt;where&gt;: the player goes to the server at that address; a player
     * that cannot is left (done all the same), an address that is none (or mysqueezebox.com) is a bad parameter
     */
    public void connect(Request request) {
        Player client = request.getPlayer();
        if (client == null) return;
        if (!ServerSwitch.can(client)) {
            LOGGER.warn("Cannot switch player to new server as player not capable: {}", client.id());
        } else if (!serverSwitch.connect(client, request.getParam("_where"))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: clientForgetCommand — a player that is connected (again) stays, without an answer */
    public void forget(Request request) {
        Player client = request.getPlayer();
        if (client == null) return;
        if (forgetting.forget(client.id())) request.setStatus(RequestStatus.DONE);
    }
}
