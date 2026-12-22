package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import org.springframework.stereotype.Component;

/**
 * The one way control gives a player command: the command of a request. Every executed command is announced once
 * ({@link CommandNotifications}): a command translated from a non-query request is announced by that request via
 * {@link PlayerControl#executeAnnounced}; a query (such as {@code jiveendoftracksleep}) or an internal trigger runs
 * via {@link PlayerControl#execute} so {@link CommandNotifications} announces it.
 */
@Component
public class RequestCommands {

    private final PlayerControl control;

    public RequestCommands(PlayerControl control) {
        this.control = control;
    }

    /**
     * Runs the command for the request's player (in its mailbox, at once if called from there); false if the player
     * is unknown or has not sent its HELO yet.
     */
    public boolean execute(Request request, PlayerCommand command) {
        Player player = request.getPlayer();
        return announces(request) ? control.executeAnnounced(player.id(), command) : control.execute(player.id(), command);
    }

    /**
     * Runs the command when the caller announces it itself (e.g. a query that notifies an LMS command by hand).
     */
    public boolean executeAnnounced(Player player, PlayerCommand command) {
        return control.executeAnnounced(player.id(), command);
    }

    /** A command is announced by its notification; a query has none (Perl: notify only for commands) */
    private static boolean announces(Request request) {
        return request.getOperation() == null || !Boolean.TRUE.equals(request.getOperation().getIsQuery());
    }
}
