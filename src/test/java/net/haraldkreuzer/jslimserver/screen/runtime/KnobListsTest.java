package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The lists the knob of a Transporter turns through (Perl: Slim::Player::Transporter::updateKnob) */
class KnobListsTest {

    private final List<DeviceFrame> sent = new ArrayList<>();
    private final Player player = new Players().connect(PlayerId.of("00:04:20:10:00:01"), TestDevice.to(sent::add),
            DeviceProfile.CLIENT, "0");

    @Test
    void aNewList_atItsTop_withTheNextSync() {
        IrState.of(player).setKnobSync(255);
        IrState.of(player).setKnobPosition(9);

        KnobLists.newList(player);

        // Perl: pack "NNCcncc", listIndex, listLen, knobSync, flags, width, height, backForce
        assertThat(sent).singleElement().satisfies(frame -> {
            assertThat(frame.op()).isEqualTo("knob");
            assertThat(HexFormat.of().formatHex(frame.payload())).isEqualTo("0000000000000000" + "00" + "00" + "0000"
                    + "00" + "00");
        });
        assertThat(IrState.of(player).getKnobSync()).isZero();
        assertThat(IrState.of(player).getKnobPosition()).isZero();

        KnobLists.newList(player);
        assertThat(HexFormat.of().formatHex(sent.getLast().payload())).startsWith("000000000000000001");
    }
}
