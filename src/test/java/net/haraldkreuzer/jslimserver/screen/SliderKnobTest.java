package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.Slider;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Perl: Input::Bar changePos with a knob event — the step follows the knob's velocity (knobaccelup .05) */
class SliderKnobTest {

    @Test
    void theKnobStepsByItsVelocity() {
        Player player = new Players().connect(PlayerId.of("00:04:20:05:00:01"), TestDevice.silent(),
                DeviceProfile.CLIENT, "0");
        Slider slider = new Widgets(mock(Buttons.class), mock(PlayerSettingsService.class), new PlayerMailboxes(), null, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS)
                .slider(player, "INPUT.Volume").range(() -> 0, () -> 100, () -> 0, 1).value(40);
        ScreenStack.of(player).push(slider);
        IrState.of(player).setKnob(new IrState.Knob(true, 60, 0, 1, 1, 0.05));
        slider.button("up");
        assertThat(slider.value()).isEqualTo(43);   // 60 × 0.05 steps
    }
}
