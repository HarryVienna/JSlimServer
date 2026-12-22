package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.control.dispatch.MenuStatusSink;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Perl: Jive.pm menuQuery and the menustatus notifications — the home menu as answer or push; the power entry of the
 * controllers follows the player (playerPower from powerCommand, playmode)
 */
class JiveHomeMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    private final Players players = new Players();
    private final MenuStatusSink pushes = mock(MenuStatusSink.class);
    private final JiveHomeRenderer home = mock(JiveHomeRenderer.class);
    private final Player player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
    private final JiveHomeMenu homeMenu = new JiveHomeMenu(pushes, home, null, players, TestTexts.TRANSLATIONS);
    private final Map<String, Object> myMusic = Map.of("id", "myMusic", "text", "My Music");

    private Request menu(Player client, Object... params) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        Request request = new Request(client, Operation.of("menu", true), map);
        homeMenu.menuQuery(request);
        return request;
    }

    /** Perl: menu … direct:1 — the entries as they come from the renderer, as answer and not pushed */
    @Test
    void direct_answersWithTheEntries() {
        when(home.mainMenu(player)).thenReturn(List.of(myMusic));

        Request request = menu(player, "direct", 1);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(request.getResult("count")).isEqualTo(1);
        assertThat(request.getResult("item_loop")).isEqualTo(List.of(myMusic));
        verify(pushes, never()).pushMenuStatus(any(), any());
    }

    /** Perl: menu without direct — the entries go to the menustatus subscription, the answer is empty */
    @Test
    @SuppressWarnings("unchecked")
    void withoutDirect_pushesTheEntries() {
        when(home.mainMenu(player)).thenReturn(List.of(myMusic));

        Request request = menu(player);

        assertThat(request.getResult("item_loop")).isNull();
        ArgumentCaptor<List<Object>> data = ArgumentCaptor.forClass(List.class);
        verify(pushes).pushMenuStatus(eq(ID), data.capture());
        assertThat(data.getValue()).containsExactly("menustatus", List.of(myMusic), "add", ID.value());
    }

    /** Perl: a disconnected player — an empty menu as answer (Slim::Player::Disconnected is not ported) */
    @Test
    void withoutPlayer_anEmptyMenu() {
        Request request = menu(null);

        assertThat(request.getResult("count")).isEqualTo(0);
        assertThat(request.getResult("item_loop")).isEqualTo(List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPowerChangeSendsThePowerEntryToTheControllers() {
        Map<String, Object> entry = Map.of("id", "playerpower", "text", "Turn Off");
        when(home.playerPower(player)).thenReturn(List.of(entry));

        homeMenu.onPower(new PlayerEvent.PowerChanged(ID, true));

        ArgumentCaptor<List<Object>> data = ArgumentCaptor.forClass(List.class);
        verify(pushes).pushMenuStatus(eq(ID), data.capture());
        assertThat(data.getValue()).containsExactly("menustatus", List.of(entry), "add", ID.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPlayerNameChangePushesPlayerSettingsAndPower() {
        Map<String, Object> settingsEntry = Map.of("id", "settingsPlayerNameChange");
        Map<String, Object> powerEntry = Map.of("id", "playerpower");
        when(home.playerSettingsMenu(player)).thenReturn(List.of(settingsEntry));
        when(home.playerPower(player)).thenReturn(List.of(powerEntry));
        PlayerSettings before = PlayerSettings.defaults(player.profile()).withName("Old");
        PlayerSettings after = before.withName("Living Room");

        homeMenu.onPlayerSettings(new SettingsChanged.PerPlayer<>(ID, PlayerSettings.AREA, before, after));

        ArgumentCaptor<List<Object>> data = ArgumentCaptor.forClass(List.class);
        verify(pushes, org.mockito.Mockito.times(2)).pushMenuStatus(eq(ID), data.capture());
        assertThat(data.getAllValues()).containsExactly(
                List.of("menustatus", List.of(settingsEntry), "add", ID.value()),
                List.of("menustatus", List.of(powerEntry), "add", ID.value()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aLineInPlugChangeAddsOrRemovesTheLineInMenuItem() {
        PlayerId boomId = PlayerId.of("00:04:20:12:34:56");
        Player boom = players.connect(boomId, TestDevice.silent(), DeviceProfiles.of(10, 60, boomId, ""), "60");
        Map<String, Object> lineInEntry = Map.of("id", "linein");
        when(home.lineInItem(boom)).thenReturn(lineInEntry);

        boom.lineInOut(0x01);
        homeMenu.onLineInOut(new PlayerEvent.LineInOutChanged(boomId, 1, true, false));
        boom.lineInOut(0x02);
        homeMenu.onLineInOut(new PlayerEvent.LineInOutChanged(boomId, 2, true, true));

        ArgumentCaptor<List<Object>> data = ArgumentCaptor.forClass(List.class);
        verify(pushes, org.mockito.Mockito.times(2)).pushMenuStatus(eq(boomId), data.capture());
        assertThat(data.getAllValues()).containsExactly(
                List.of("menustatus", List.of(lineInEntry), "add", boomId.value()),
                List.of("menustatus", List.of(lineInEntry), "remove", boomId.value()));
    }
}
