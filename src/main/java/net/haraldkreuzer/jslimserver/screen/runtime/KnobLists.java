package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;


/**
 * The lists the knob of a Transporter turns through (Perl: Slim::Player::Transporter::updateKnob): the player is told
 * the list of the screen shown, a new list with {@link DeviceFrames#knob}.
 * <p>
 * TODO the position of the shown list: the core's lists do not report it yet; until
 * then the knob starts at the top of an empty list, as it did for every screen of the core.
 */
public final class KnobLists {

    private KnobLists() {
    }

    /** Perl: updateKnob(1) at the reconnect of a Transporter — a new list at its top */
    public static void newList(Player player) {
        IrState ir = IrState.of(player);
        int listIndex = 0;
        int listLen = 0;
        int knobSync = (ir.getKnobSync() + 1) & 0xFF;
        ir.setKnobSync(knobSync);
        player.send(DeviceFrames.knob(listIndex, listLen, knobSync));
        ir.setKnobPosition(listIndex);
    }
}
