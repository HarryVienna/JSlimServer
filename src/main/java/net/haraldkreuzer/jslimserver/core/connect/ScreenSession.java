package net.haraldkreuzer.jslimserver.core.connect;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;

/**
 * Port bridging SlimProto player lifecycle and input frames in {@code core.connect} to the {@code screen} module.
 */
public interface ScreenSession {

    /** Wires the player's screen stack to its display and mailbox when the player attaches. */
    void attach(Player player, Display display, PlayerMailbox mailbox);

    /** Initializes remote maps, initial power screen, and screensaver activity after HELO. */
    void connected(Player player, boolean poweredOn);

    /** Resets rotary-knob list state on (re)connect when supported by the device. */
    void reconnected(Player player);

    /** Dispatches an IR, front-panel button, or rotary knob frame from the player. */
    void receivedInput(Player player, ClientFrame frame);
}
