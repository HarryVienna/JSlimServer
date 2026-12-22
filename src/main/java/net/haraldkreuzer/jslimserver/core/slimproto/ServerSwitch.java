package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerForgetting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A player goes to another server (Perl: Commands clientConnectCommand, the command connect): it stops, is told the
 * server's address (serv) and is forgotten here once it has gone. Only the players that understand serv (Squeezebox2
 * and its descendants); mysqueezebox.com is not a server to go to.
 */
@Component
public class ServerSwitch {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerSwitch.class);

    /** Perl: "Give player time to disconnect" — then client forget */
    static final Duration FORGET_AFTER = Duration.ofSeconds(3);
    /** Perl: NOMYSB — the hosts of mysqueezebox.com and SqueezeNetwork are bad parameters */
    private static final Pattern MYSB = Pattern.compile("(?i).*(squeezenetwork|mysqueezebox)\\.com$");

    private final PlayerControl control;
    private final PlayerMailboxes mailboxes;
    private final PlayerForgetting forgetting;

    public ServerSwitch(PlayerControl control, PlayerMailboxes mailboxes, PlayerForgetting forgetting) {
        this.control = control;
        this.mailboxes = mailboxes;
        this.forgetting = forgetting;
    }

    /** Perl: hasServ — the player can be sent to another server */
    public static boolean can(Player player) {
        return player.profile().has(DeviceProfile.Feature.SERV);
    }

    /**
     * Perl: clientConnectCommand — sends the player to the server at that address (an IPv4 address or a host name);
     * false if the player cannot go or the address is none. In the player's mailbox.
     */
    public boolean connect(Player player, String where) {
        if (!can(player)) return false;
        Optional<Inet4Address> server = address(where);
        if (server.isEmpty()) return false;
        LOGGER.info("{}: connecting to the server at {}", player.id(), server.get().getHostAddress());
        control.execute(player.id(), new PlayerCommand.Stop());
        player.send(DeviceFrames.serv(server.get()));
        // Perl: "Give player time to disconnect" — then client forget (not while it is connected again)
        mailboxes.of(player.id()).schedule(() -> forgetting.forget(player.id()), FORGET_AFTER);
        return true;
    }

    /** Perl: Slim::Utils::Network::intip — the IPv4 address of a host; none for mysqueezebox.com */
    private static Optional<Inet4Address> address(String where) {
        if (where == null || where.isBlank() || MYSB.matcher(where).matches()) return Optional.empty();
        try {
            return InetAddress.getByName(where) instanceof Inet4Address ipv4 ? Optional.of(ipv4) : Optional.empty();
        } catch (UnknownHostException e) {
            LOGGER.warn("Cannot connect to {}: unknown host", where);
            return Optional.empty();
        }
    }
}
