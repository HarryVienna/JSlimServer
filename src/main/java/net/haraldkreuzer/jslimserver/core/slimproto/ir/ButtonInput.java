package net.haraldkreuzer.jslimserver.core.slimproto.ir;

import net.haraldkreuzer.jslimserver.core.player.Player;

/**
 * Port for forwarding infrared codes and button presses from control protocols into a player's screen/button handler.
 */
public interface ButtonInput {

    /** Processes a raw IR hex code at the player's clock timestamp (seconds). */
    void processIr(Player player, String code, double time);

    /**
     * Dispatches a named button or function on {@code player}.
     *
     * @param recordLastButton true when called from a control protocol bypassing raw IR decoding
     */
    void pressButton(Player player, String button, Double time, boolean orFunction, boolean recordLastButton);
}
