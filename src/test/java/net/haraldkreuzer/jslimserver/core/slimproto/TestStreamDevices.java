package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.Player;

/** Gives a player of a test its stream device (in the running server: StreamDevices at the HELO) */
public final class TestStreamDevices {

    private TestStreamDevices() {
    }

    public static void attach(Player player, StreamDevice device) {
        StreamDevice.attach(player, device);
    }
}
