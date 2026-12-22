package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;

/**
 * How a device switches its input: the network or one of its own (Perl: Boom::setLineIn, Transporter::setDigitalInput
 * and their play, pause, stop, resume) — the audp frame by the device's rules. Whether the current entry is an input
 * and which one, the playback knows (core.player Playback playsInput, currentInput); core.input decides when to
 * switch.
 */
public final class AudioInputs {

    private AudioInputs() {
    }

    /**
     * Perl: Boom::setLineIn — 0 the network, 1 the line in: nothing in the line in is always 0, lineInAlwaysOn always 1
     * (Perl stores the result as the pref lineIn, which nothing reads)
     */
    public static void setLineIn(Player player, PlayerSettings settings, int input) {
        int value = !player.lineInConnected() ? 0 : settings.hardware().lineInAlwaysOn() ? 1 : input;
        player.send(DeviceFrames.audioInput(value));
    }

    /** Perl: Transporter::setDigitalInput — no conditions: the input asked (0 the network, 1–4 the digital inputs) */
    public static void setDigitalInput(Player player, int input) {
        player.send(DeviceFrames.audioInput(input));
    }

    /** Perl: Boom::setLineIn, Transporter::setDigitalInput — the device's kind of input switching */
    public static void switchInput(Player player, PlayerSettings settings, int input) {
        if (player.profile().has(DeviceProfile.Feature.DIGITAL_IN)) setDigitalInput(player, input);
        else setLineIn(player, settings, input);
    }
}
