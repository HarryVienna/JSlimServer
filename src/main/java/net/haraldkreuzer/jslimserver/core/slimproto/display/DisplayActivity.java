package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.player.Player;

/**
 * Port for notifying the screen layer when a temporary display message should leave or wake a screensaver.
 */
public interface DisplayActivity {

    /** Leaves a playing/stopped screensaver before showing a blocking message. */
    void leaveForMessage(Player player);

    /** Wakes the display/screensaver on user-visible activity. */
    void wakeup(Player player);
}
