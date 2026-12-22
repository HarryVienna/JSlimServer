package net.haraldkreuzer.jslimserver.core.player;

import java.util.Optional;

/**
 * A part of the core that follows the commands a player executes (Perl: Slim::Control::Request::subscribe on commands
 * — the notification of a request that is done). {@link PlayerControl} calls every listener in the player's mailbox:
 * when a command starts, and after it, {@link #executed} if it was done or {@link #skipped} if it had nothing to do
 * (Perl: it returns before setStatusDone, and is not notified). The listeners are Spring beans (the alarm clock,
 * Random Mix, the notifications of control).
 * <p>
 * The parameters are the same in all three calls: the command as executed, without the wrapper of a controller (its
 * sequence numbers) or of a source, and who in the server gave it (Perl: $request->source); an empty source is the
 * user — a controller, a button, the CLI or a timer the user set (sleep).
 */
public interface CommandListener {

    /**
     * The command is about to run; what it causes follows (Perl: execute queues the notification of a command before
     * its function runs, so it comes before those of what the command causes).
     */
    default void starting(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source) {
    }

    /**
     * Same as {@link #starting(Player, PlayerCommand, Optional)}, additionally indicating whether the caller already
     * announces the command externally (e.g. an incoming protocol request that sends its own notification).
     */
    default void starting(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source,
                          boolean announcedExternally) {
        starting(player, command, source);
    }

    /** The command was done */
    void executed(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source);

    /** The command had nothing to do (power to the state the player is in, a jump in an empty queue …) */
    default void skipped(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source) {
    }
}
