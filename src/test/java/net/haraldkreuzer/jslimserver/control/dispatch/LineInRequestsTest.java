package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The commands and notifications of the Boom's line in (Perl: Slim::Plugin::LineIn::Plugin, Slim::Player::Boom
 * lineInOutStatus)
 */
class LineInRequestsTest {

    private static final PlayerId BOOM_ID = PlayerId.of("00:04:20:12:34:56");
    private static final PlayerId CLASSIC_ID = PlayerId.of("00:04:20:06:00:01");

    private final Players players = new Players();
    private final Player boom = players.connect(BOOM_ID, TestDevice.silent(), DeviceProfiles.of(10, 60, BOOM_ID, ""),
            "60");
    private final Player classic = players.connect(CLASSIC_ID, TestDevice.silent(),
            DeviceProfiles.of(4, 137, CLASSIC_ID, ""), "137");
    private final LineIn lineIn = mock(LineIn.class);
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final RequestNotifier notifier = mock(RequestNotifier.class);
    private final LineInRequests requests = new LineInRequests(lineIn, settings, TestTexts.TRANSLATIONS, notifier,
            players);

    private static Request request(Player player, String command, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(player, Operation.of(command, false), map);
    }

    @Test
    void setlineinPlaysTheLineInOfAPlayerThatHasOne() {
        Request request = request(boom, "setlinein", "_which", "linein");
        requests.setLineIn(request);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        verify(lineIn).play(boom);

        Request withoutLineIn = request(classic, "setlinein", "_which", "linein");
        requests.setLineIn(withoutLineIn);
        assertThat(withoutLineIn.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        Request otherInput = request(boom, "setlinein", "_which", "digital");
        requests.setLineIn(otherInput);
        assertThat(otherInput.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        verify(lineIn, never()).play(classic);
    }

    @Test
    void theLevelSliderStartsAtTheStoredLevel() {
        PlayerSettings stored = PlayerSettings.defaults(boom.profile());
        when(settings.get(PlayerSettings.AREA, BOOM_ID))
                .thenReturn(stored.withHardware(stored.hardware().withLineInLevel(35)));
        Request request = request(boom, "lineinlevel");

        requests.lineInLevelMenu(request);

        @SuppressWarnings("unchecked")
        Map<String, Object> slider = ((List<Map<String, Object>>) request.getResults().get("item_loop")).getFirst();
        assertThat(slider).containsEntry("slider", 1).containsEntry("min", 1).containsEntry("max", 100)
                .containsEntry("initial", 35);
        assertThat(request.getResults()).containsEntry("count", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void levelAndAlwaysOnAreStoredForThePlayer() {
        requests.lineInLevelCommand(request(boom, "lineinlevelcommand", "value", "42"));
        requests.lineInAlwaysOnCommand(request(boom, "lineinalwaysoncommand", "value", "1"));

        ArgumentCaptor<UnaryOperator> changes = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(settings, times(2)).update(eq(PlayerSettings.AREA), eq(BOOM_ID), changes.capture());
        PlayerSettings before = PlayerSettings.defaults(boom.profile());
        PlayerSettings after = (PlayerSettings) changes.getAllValues().get(1)
                .apply(changes.getAllValues().get(0).apply(before));
        assertThat(after.hardware().lineInLevel()).isEqualTo(42);
        assertThat(after.hardware().lineInAlwaysOn()).isTrue();
    }

    @Test
    void aCableInTheLineInNotifiesLiosAndLiosLineIn() {
        boom.lineInOut(0x01);

        requests.on(new PlayerEvent.LineInOutChanged(BOOM_ID, 1, true, false));

        var order = inOrder(notifier);
        order.verify(notifier).notify(boom, Operation.of("lios", false), Map.of("_state", 1));
        order.verify(notifier).notify(boom, Operation.of("lios", "linein", false), Map.of("_state", 1));
        verify(notifier, never()).notify(eq(boom), eq(Operation.of("lios", "lineout", false)), any());
    }

    @Test
    void theCableOutOfTheLineInAndLineOutAreNotified() {
        boom.lineInOut(0x02);

        requests.on(new PlayerEvent.LineInOutChanged(BOOM_ID, 2, true, true));

        verify(notifier).notify(boom, Operation.of("lios", "linein", false), Map.of("_state", 0));
        verify(notifier).notify(boom, Operation.of("lios", "lineout", false), Map.of("_state", 1));
    }

    @Test
    void anUnknownPlayerIsIgnored() {
        requests.on(new PlayerEvent.LineInOutChanged(PlayerId.of("00:04:20:99:99:99"), 1, true, false));
        verify(notifier, never()).notify(any(), any(), any());
    }
}
