package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * What the server knows of the settings a connected device keeps itself (Perl: $client->pendingPrefChanges with
 * SETD_PENDING and SETD_WAITING), and the last value the device had, so that a value taken from the device is not
 * sent back. Used only in the player's mailbox; it goes with the connection (an attachment of the player, anew at
 * each HELO).
 */
public final class FirmwareState {

    private static final Player.Key<FirmwareState> KEY =
            Player.Key.perConnection("firmware settings", player -> new FirmwareState());

    /** The state of the player's current connection */
    static FirmwareState of(Player player) {
        return player.get(KEY);
    }

    /** Perl: SETD_WAITING — a setd was sent, the answer has not come */
    final Set<FirmwareSetting> waiting = EnumSet.noneOf(FirmwareSetting.class);
    /** Perl: SETD_PENDING — to be sent when the player has stopped */
    final Set<FirmwareSetting> pending = EnumSet.noneOf(FirmwareSetting.class);
    /** the value the device has, as it last answered or was sent */
    final Map<FirmwareSetting, Object> inDevice = new EnumMap<>(FirmwareSetting.class);
}
