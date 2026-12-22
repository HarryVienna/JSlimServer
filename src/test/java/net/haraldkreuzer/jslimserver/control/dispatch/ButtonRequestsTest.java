package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.ButtonInput;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** The LMS commands ir and button on the core's buttons (Perl: Slim::Control::Commands irCommand, buttonCommand) */
class ButtonRequestsTest {

    private final ButtonInput buttons = mock(ButtonInput.class);
    private final ButtonRequests requests = new ButtonRequests(buttons, null, null);
    private final Player player = new Players().connect(PlayerId.of("00:04:20:05:00:01"), TestDevice.silent(),
            DeviceProfile.CLIENT, "0");

    private Request request(String command, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(player, Operation.of(command, false), map);
    }

    @Test
    void irIsTheCodeAsIfThePlayerHadSentIt() {
        Request request = request("ir", "_ircode", "7689807f", "_time", "12.5");
        requests.ir(request);
        verify(buttons).processIr(player, "7689807f", 12.5);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }

    @Test
    void irWithoutTimeIsBadParams() {
        Request request = request("ir", "_ircode", "7689807f");
        requests.ir(request);
        verifyNoInteractions(buttons);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void buttonIsAFunctionOrAButtonByDefault() {
        requests.button(request("button", "_buttoncode", "arrow_down"));
        verify(buttons).pressButton(player, "arrow_down", null, true, false);
    }

    @Test
    void buttonWithOrFunctionZeroIsAButtonOnly() {
        requests.button(request("button", "_buttoncode", "play", "_time", 3, "_orFunction", "0"));
        verify(buttons).pressButton(player, "play", 3.0, false, false);
    }

    @Test
    void aButtonFromOutsideIsTheLastButton() {
        Request request = request("button", "_buttoncode", "arrow_down");
        request.setSource("/slim/request|abc");
        requests.button(request);
        verify(buttons).pressButton(player, "arrow_down", null, true, true);
    }
}
