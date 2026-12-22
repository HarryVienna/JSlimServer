package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

/**
 * Gives the device the volume it has now (the stored one, or the temporary one of a fade); core.slimproto
 * DeviceSettings implements it with the gain frame.
 */
public interface DeviceVolume {

    /** Perl: $client->volume — the gain frame for the current volume; in the player's mailbox */
    void sendVolume(PlayerId player);
}
