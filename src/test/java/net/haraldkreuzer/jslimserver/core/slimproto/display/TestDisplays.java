package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.player.Player;

/** Gives a player of a test its display (in the running server: Displays at the HELO) */
public final class TestDisplays {

    private TestDisplays() {
    }

    public static void attach(Player player, Display display) {
        Display.attach(player, display);
    }
}
