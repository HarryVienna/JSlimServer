package net.haraldkreuzer.jslimserver.core.slimproto.ir;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The files of resources/ir and how a player sees them (Perl: Slim::Hardware::IR loadIRFile, loadMapFile, initClient) */
class RemoteFilesTest {

    private static final RemoteFiles FILES = new RemoteFiles(TestTexts.TRANSLATIONS);

    private static RemoteSetup setup(String irMap, List<String> disabled) {
        return FILES.of(new PlayerSettings.Remote(irMap, disabled));
    }

    @Test
    void theCodesOfTheRemoteAndTheFrontPanel() {
        RemoteSetup remote = setup(PlayerSettings.Remote.DEFAULT_IR_MAP, List.of());
        assertThat(remote.button("768910ef")).contains("play");
        assertThat(remote.button("7689807F")).contains("volup");
        // Front_Panel.ir: "knob_left = 0001005a	# Boom: Knob left" — the comment after the code is dropped
        assertThat(remote.button("0001005A")).contains("knob_left");
        assertThat(remote.button("12345678")).isEmpty();
    }

    @Test
    void aDisabledCodeSetIsNotListenedTo() {
        assertThat(setup(PlayerSettings.Remote.DEFAULT_IR_MAP, List.of("ir/Slim_Devices_Remote.ir")).button("768910ef"))
                .isEmpty();
    }

    @Test
    void theFunctionsOfTheDefaultMap() {
        RemoteSetup remote = setup(PlayerSettings.Remote.DEFAULT_IR_MAP, List.of());
        assertThat(remote.function("common", "play.single")).contains("play");
        assertThat(remote.function("common", "power")).contains("power_toggle");
        // [off] arrow_up.* = dead — the star stands for each press style
        assertThat(remote.function("off", "arrow_up")).contains("dead");
        assertThat(remote.function("off", "arrow_up.hold_release")).contains("dead");
        assertThat(remote.function("home", "play.single")).isEmpty();
    }

    @Test
    void aPluginsModeGetsItsButtons_anExistingButtonOnlyWithForce() {
        RemoteFiles files = new RemoteFiles(TestTexts.TRANSLATIONS);
        files.addModeDefaultMapping("Plugin::Mode", Map.of("fwd.repeat", "scan_fwd"), false);
        files.addModeDefaultMapping("Plugin::Mode", Map.of("fwd.repeat", "other", "rew.repeat", "scan_rew"), false);
        files.addModeDefaultMapping("off", Map.of("arrow_up", "up"), true);
        RemoteSetup remote = files.of(new PlayerSettings.Remote(PlayerSettings.Remote.DEFAULT_IR_MAP, List.of()));
        assertThat(remote.function("Plugin::Mode", "fwd.repeat")).contains("scan_fwd");
        assertThat(remote.function("Plugin::Mode", "rew.repeat")).contains("scan_rew");
        assertThat(remote.function("off", "arrow_up")).contains("up");
        assertThat(remote.function("off", "arrow_down")).contains("dead");
    }

    @Test
    void anUnknownMapOfThePlayerLeavesTheDefault() {
        assertThat(setup("ir/Missing.map", List.of()).maps()).extracting(ButtonMap::name)
                .containsExactly(PlayerSettings.Remote.DEFAULT_IR_MAP);
    }

    @Test
    void theOwnMapComesBeforeTheDefault() {
        ButtonMap own = ButtonMap.parse("own", List.of("[common]", "play.single = stop  # mine"));
        ButtonMap fallback = ButtonMap.parse("default", List.of("[common]", "play.single = play", "pause = pause"));
        RemoteSetup remote = new RemoteSetup(List.of(), List.of(own, fallback));
        assertThat(remote.function("common", "play.single")).contains("stop");
        assertThat(remote.function("common", "pause")).contains("pause");
    }

    @Test
    void parseDropsCommentsAndInvalidLines() {
        IrCodes codes = IrCodes.parse("test", List.of("# a remote", "", "  play = 768910ef  # play", "garbage"));
        assertThat(codes.buttonByCode()).isEqualTo(Map.of("768910EF", "play"));
    }
}
