package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServerQueryRequestsTest {

    private static Player player(String mac) {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        when(player.id()).thenReturn(PlayerId.of(mac));
        return player;
    }

    /** The players are read once: a player forgotten while the answer is made changes neither the count nor the loop */
    @Test
    void theCountAndTheLoopOfThePlayersAreTheSameList() {
        Player first = player("00:04:20:00:00:01");
        Player second = player("00:04:20:00:00:02");
        Players players = mock(Players.class);
        when(players.all()).thenReturn(List.of(first, second), List.of(first));
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        PlayerSettings named = mock(PlayerSettings.class, RETURNS_DEEP_STUBS);
        when(settings.get(eq(PlayerSettings.AREA), any(PlayerId.class))).thenReturn(named);
        ServerQueryRequests requests = new ServerQueryRequests(null, null, null, null, null, null, players, settings,
                null, mock(PlayerQueries.class), null);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", 0);
        params.put("_quantity", 10);
        Request request = new Request(null, Operation.of("players", true), params);

        requests.players(request);

        assertThat(request.getResult("count")).isEqualTo(2);
        assertThat(request.getResults().get("players_loop")).asList().hasSize(2);
    }
}
