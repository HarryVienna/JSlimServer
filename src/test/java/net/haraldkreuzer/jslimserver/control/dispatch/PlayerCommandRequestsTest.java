package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** The commands of a player (Perl: Slim::Control::Commands playlistJumpCommand, mixerCommand) */
class PlayerCommandRequestsTest {

    private final RequestCommands commands = mock(RequestCommands.class);
    private final PlayerCommandRequests requests = new PlayerCommandRequests(commands, TestTexts.TRANSLATIONS);

    private final Player player = new Players().connect(PlayerId.of("00:04:20:05:00:02"), TestDevice.silent(),
            DeviceProfile.CLIENT, "0");

    private Request request(String name, Map<String, Object> params) {
        return new Request(player, Operation.of(name, false), new HashMap<>(params));
    }

    /** Perl: $index =~ /[+-]/ — a sign makes the jump relative, also in a number of JSON-RPC */
    @Test
    void minusOneAsANumberIsTheTrackBefore() {
        requests.playlistJump(request("playlist", Map.of("_index", -1)));
        verify(commands).execute(any(), eq(new PlayerCommand.Jump(-1, true, false, null)));
    }

    @Test
    void aPositionIsAbsolute_aSignedTextRelative() {
        requests.playlistJump(request("playlist", Map.of("_index", 3)));
        verify(commands).execute(any(), eq(new PlayerCommand.Jump(3, false, false, null)));
        requests.playlistJump(request("playlist", Map.of("_index", "+1")));
        verify(commands).execute(any(), eq(new PlayerCommand.Jump(1, true, false, null)));
    }

    /** Perl: the volume is a number, also with a fraction; the core has whole steps */
    @Test
    void aVolumeWithAFractionIsRounded() {
        Request request = request("mixer", Map.of("_newvalue", "33.6"));
        requests.mixerVolume(request);
        verify(commands).execute(any(), eq(new PlayerCommand.FromController(new PlayerCommand.SetVolume(34, false),
                null, null, null)));
        assertThat(request.isStatusError()).isFalse();

        requests.mixerVolume(request("mixer", Map.of("_newvalue", "-2.5")));
        verify(commands).execute(any(), eq(new PlayerCommand.FromController(new PlayerCommand.SetVolume(-3, true),
                null, null, null)));
    }

    @Test
    void aVolumeThatIsNoNumberIsABadParameter() {
        Request request = request("mixer", Map.of("_newvalue", "loud"));
        requests.mixerVolume(request);
        assertThat(request.isStatusError()).isTrue();
        verify(commands, never()).execute(any(), any());
    }
}
