package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The choice of a plugin's setting as SqueezePlay asks for it (Perl: AudioScrobbler::Plugin jiveSettingsMenu) */
class JiveSettingsRendererTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    /** @param user the account, 0: none; skip an optional parameter that is not given */
    private record ChooseAccount(String user, Optional<String> note) {
    }

    private final Players players = new Players();
    private final Player radio = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(4, 137, ID, ""), "137");
    private final PlayerSettingsMenu settingsMenu = mock(PlayerSettingsMenu.class);
    private final JiveSettingsRenderer renderer = new JiveSettingsRenderer(settingsMenu, TestTexts.TRANSLATIONS,
            TestTexts.MENU_TEXTS, null, null, null);
    private final MenuFeed feed = MenuFeed.playerSetting("audioscrobbler", "audioscrobbler",
            "PLUGIN_AUDIOSCROBBLER_MODULE_NAME", 100, context -> List.of());

    @Test
    @SuppressWarnings("unchecked")
    void theOptionsAsRadioItems_eachChoosingWithThePluginsCommand() {
        HomeEntry.Option harald = new HomeEntry.Option(MenuText.text("harald"), true, "audioscrobbler", "account",
                new ChooseAccount("harald", Optional.empty()));
        HomeEntry.Option none = new HomeEntry.Option(MenuText.text("Do not scrobble"), false, "audioscrobbler", "account",
                new ChooseAccount("0", Optional.empty()));
        when(settingsMenu.pluginSettings(any())).thenReturn(List.of(new PlayerSettingsMenu.PluginSetting(feed,
                new HomeEntry.Choice(MenuText.token("PLUGIN_AUDIOSCROBBLER_MODULE_NAME"), List.of(harald, none)))));

        Request request = new Request(radio, Operation.of("audioscrobbler", "settings", true), new HashMap<>());
        renderer.pluginSetting(feed, request);

        assertThat(request.getResults()).containsEntry("count", 2).containsEntry("offset", 0);
        List<Map<String, Object>> items = (List<Map<String, Object>>) request.getResults().get("item_loop");
        // in Perl's key order: text, radio, actions
        assertThat(items.getFirst().keySet()).containsExactly("text", "radio", "actions");
        assertThat(items.getFirst()).containsEntry("text", "harald").containsEntry("radio", 1)
                .containsEntry("actions", Map.of("do", Map.of("player", 0,
                        "cmd", List.of("audioscrobbler", "account"), "params", Map.of("user", "harald"))));
        assertThat(items.getLast()).containsEntry("text", "Do not scrobble").containsEntry("radio", 0);
        assertThat(((Map<String, Map<String, Object>>) items.getLast().get("actions")).get("do").get("params"))
                .isEqualTo(Map.of("user", "0"));
    }

    @Test
    void withoutOptions_anEmptyList() {
        Request request = new Request(radio, Operation.of("audioscrobbler", "settings", true), new HashMap<>());
        renderer.pluginSetting(feed, request);
        assertThat(request.getResults()).containsEntry("count", 0).doesNotContainKey("item_loop");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theToneSlider_setsTheToneItWasAskedFor() {
        Request request = toneRequest("treble");
        renderer.toneSettingsQuery(request);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        List<Map<String, Object>> items = (List<Map<String, Object>>) request.getResults().get("item_loop");
        assertThat(((Map<String, Map<String, Object>>) items.getFirst().get("actions")).get("do").get("cmd"))
                .isEqualTo(List.of("playerpref", "treble"));
    }

    /** Perl: $client->$tone() dies without a tone or with another name, execute makes that a bad dispatch */
    @Test
    void withoutBassOrTreble_aBadDispatch() {
        Request missing = toneRequest(null);
        renderer.toneSettingsQuery(missing);
        assertThat(missing.getStatus()).isEqualTo(RequestStatus.BAD_DISPATCH);
        assertThat(missing.getResults()).isEmpty();

        Request other = toneRequest("power");
        renderer.toneSettingsQuery(other);
        assertThat(other.getStatus()).isEqualTo(RequestStatus.BAD_DISPATCH);
        assertThat(other.getResults()).isEmpty();
    }

    private Request toneRequest(String tone) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", "0");
        params.put("_quantity", "100");
        if (tone != null) params.put("cmd", tone);
        return new Request(radio, Operation.of("jivetonesettings", null, null, true), params);
    }
}
