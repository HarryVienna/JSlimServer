package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How a device switches its input (Perl: Boom::setLineIn, Transporter::setDigitalInput). Which input the current
 * entry is: PlaybackTest.
 */
class AudioInputsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:ff:00:01");

    private final List<DeviceFrame> frames = new ArrayList<>();
    private final Player boom = new Players().connect(ID, TestDevice.to(frames::add), DeviceProfiles.of(10, 57, ID, ""),
            "57");
    private final PlayerSettings settings = PlayerSettings.defaults(boom.profile());

    private static List<String> audp(List<DeviceFrame> frames) {
        return frames.stream().filter(f -> f.op().equals("audp")).map(f -> HexFormat.of().formatHex(f.payload()))
                .toList();
    }

    @Test
    void withoutACableAlwaysTheNetwork() {
        AudioInputs.setLineIn(boom, settings, 1);
        assertThat(audp(frames)).containsExactly("00");
    }

    @Test
    void withACableTheInputAsked_alwaysOnTheLineIn() {
        boom.lineInOut(1);
        AudioInputs.setLineIn(boom, settings, 1);
        AudioInputs.setLineIn(boom, settings, 0);
        AudioInputs.setLineIn(boom, settings.withHardware(settings.hardware().withLineInAlwaysOn(true)), 0);
        assertThat(audp(frames)).containsExactly("01", "00", "01");
    }

    @Test
    void theTransportersDigitalInputs_withoutConditions() {
        List<DeviceFrame> sent = new ArrayList<>();
        PlayerId id = PlayerId.of("00:04:20:ff:00:05");
        Player transporter = new Players().connect(id, TestDevice.to(sent::add), DeviceProfiles.of(5, 87, id, ""), "87");
        AudioInputs.switchInput(transporter, PlayerSettings.defaults(transporter.profile()), 4);   // toslink
        assertThat(audp(sent)).containsExactly("04");
    }

    @Test
    void theCableBits() {
        boom.lineInOut(2);
        assertThat(boom.lineInConnected()).isFalse();
        assertThat(boom.lineOutConnected()).isTrue();
    }
}
