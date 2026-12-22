package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** The functions of named modes (Perl: Slim::Buttons::Common 'modefunction') */
class ModeFunctionsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final DigitalInput digitalInput = mock(DigitalInput.class);
    private final LineIn lineIn = mock(LineIn.class);
    private final ModeFunctions functions = new ModeFunctions(digitalInput, lineIn);
    private final Player player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
    private final List<String> executed = new ArrayList<>();

    private Screen recording(String name) {
        return new Screen() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean button(String function) {
                executed.add(name + ":" + function);
                return true;
            }
        };
    }

    @Test
    void aScreenOnTheStackRunsItsFunction_alsoWhenItIsNotShown() {
        ScreenStack.of(player).set(recording("off"));
        ScreenStack.of(player).push(recording("other"));
        functions.run(player, "off->play");
        assertThat(executed).containsExactly("off:play");
    }

    /** Default.map digital_input_toslink = modefunction_Slim::Plugin::DigitalInput::Plugin->toslink */
    @Test
    void theInputButtonsOfTheTransporterPlayTheInput() {
        functions.run(player, ModeFunctions.DIGITAL_INPUT + "->toslink");
        verify(digitalInput).play(player, DigitalInput.Input.TOSLINK);
        functions.run(player, ModeFunctions.LINE_IN + "->linein");
        verify(lineIn).play(player);
    }

    @Test
    void anUnknownModeOrFunctionDoesNothing() {
        ScreenStack.of(player).set(recording("home"));
        functions.run(player, "nomode->play");
        functions.run(player, ModeFunctions.DIGITAL_INPUT + "->nothing");
        functions.run(player, ModeFunctions.LINE_IN + "->nothing");
        functions.run(player, "noarrow");
        functions.run(player, null);
        assertThat(executed).isEmpty();
        verifyNoInteractions(digitalInput, lineIn);
    }
}
