package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.Optional;

/**
 * Port for placing a player's display into a blocking modal screen (e.g. during firmware updates).
 */
public interface DisplayBlocker {

    /** Pushes a blocking screen with {@code parts} (or keeps the current lines if null). */
    void block(Player player, Lines parts, String name, boolean fixed);

    /** Leaves the blocking screen if currently active and wakes the display. */
    void unblock(Player player);

    /** Returns the active block name if a block screen is currently shown. */
    Optional<String> blockName(Player player);
}
