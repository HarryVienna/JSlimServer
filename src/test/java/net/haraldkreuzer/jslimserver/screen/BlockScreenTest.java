package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The block mode (Perl: Slim::Buttons::Block) */
class BlockScreenTest {

    private final Display display = mock(Display.class);
    private final List<String> calls = new ArrayList<>();
    private final ScreenSavers screenSavers = mock(ScreenSavers.class);
    private final BlockScreen block = new BlockScreen(screenSavers);
    private Player player;

    @BeforeEach
    void setUp() {
        player = new Players().connect(PlayerId.of("00:04:20:05:00:01"), TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.vfdmodel()).thenReturn("none");   // Perl: NoDisplay — no animation font
        ScreenStack.of(player).push(Screen.NONE);
    }

    private Lines lastDrawn() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue();
    }

    @Test
    void itShowsTheMessage_thenTheTurningSign() {
        block.block(player, lines("Loading", "Radio"), "feed", false);
        assertThat(ScreenStack.of(player).mode()).isEqualTo(BlockScreen.NAME);
        assertThat(lastDrawn().line0).isEqualTo("Loading");
        assertThat(lastDrawn().overlay0).isNull();
        assertThat(block.blockName(player)).contains("feed");

        ScreenStack.of(player).refresh();
        assertThat(lastDrawn().overlay0).isIn("|", "/", "-", "\\");
        assertThat(lastDrawn().line1).isEqualTo("Radio");
        assertThat(ScreenStack.of(player).top().orElseThrow().updateInterval()).isEqualTo(Duration.ofMillis(200));
    }

    @Test
    void aStaticBlockDoesNotTurn() {
        block.block(player, lines("Updating", null), "upgrade", true);
        ScreenStack.of(player).refresh();
        assertThat(lastDrawn().overlay0).isNull();
        assertThat(ScreenStack.of(player).top().orElseThrow().updateInterval()).isZero();
    }

    @Test
    void withoutALineTheCurrentLinesStay() {
        Lines current = new Lines("Now Playing", null, "Song", null, null);
        when(display.curLines()).thenReturn(current);
        block.block(player, null, null, false);
        assertThat(lastDrawn()).isSameAs(current);
    }

    @Test
    void unblockWakesTheScreensaverAndGoesBack() {
        block.block(player, lines("Loading", null), null, false);
        block.unblock(player);
        verify(screenSavers).wakeup(player, null);
        assertThat(ScreenStack.of(player).mode()).isEqualTo(Screen.NONE.name());
        assertThat(block.blockName(player)).isEmpty();
    }

    @Test
    void theCommonFunctionsStillAnswer() {
        block.block(player, lines("Loading", null), null, false);
        assertThat(ScreenStack.of(player).top().orElseThrow().button("volume")).isFalse();
    }

    /** Perl: the characters 1 … fontchars − 1 of blockanimateSB2.1 one after the other, then again from 1 */
    @Test
    void aGraphicDisplayTurnsThroughTheAnimationFont() {
        graphic("graphic-320x32", "blockanimateSB2.1", 2);
        block.block(player, lines("Loading", "Radio"), "feed", false);
        assertThat(lastDrawn().overlay0).isNull();

        List<String> signs = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            ScreenStack.of(player).refresh();
            signs.add(lastDrawn().overlay0);
        }
        assertThat(signs).containsExactly("\u0001", "\u0002", "\u0003", "\u0004", "\u0005", "\u0006", "\u0007",
                "\u0008", "\u0001");
        assertThat(lastDrawn().fonts).containsEntry("graphic-320x32", ScreenFonts.Parts.overlay("blockanimateSB2.1"));
        assertThat(lastDrawn().line1).isEqualTo("Radio");
    }

    @Test
    void theLowDisplayTurnsThroughItsOwnFont() {
        graphic("graphic-280x16", "blockanimateSBG.1", 2);
        block.block(player, lines("Loading", null), null, false);
        ScreenStack.of(player).refresh();
        assertThat(lastDrawn().fonts).containsEntry("graphic-280x16", ScreenFonts.Parts.overlay("blockanimateSBG.1"));
    }

    /** Perl: a family of the parts becomes the fonts of its parts, only the overlay of line 1 changes */
    @Test
    void aFamilyOfThePartsKeepsItsOtherFonts() {
        graphic("graphic-160x32", "blockanimateSB2.1", 2);
        Lines upgrade = Lines.builder().line0("Player needs upgrade").line1("")
                .fonts(Map.of("graphic-160x32", new ScreenFonts.Family("light_n"),
                        "graphic-320x32", new ScreenFonts.Family("light")))
                .build();
        block.block(player, upgrade, "upgrade", false);
        ScreenStack.of(player).refresh();
        assertThat(lastDrawn().fonts).containsEntry("graphic-160x32",
                new ScreenFonts.Family("light_n").parts(3).withOverlay(0, "blockanimateSB2.1"));
        assertThat(lastDrawn().fonts).containsEntry("graphic-320x32", new ScreenFonts.Family("light"));
    }

    /** Perl: clear overlay so animation is seen */
    @Test
    void withOneLinePerScreenTheSecondOverlayGoes() {
        graphic("graphic-320x32", "blockanimateSB2.1", 1);
        block.block(player, Lines.builder().line0("Loading").overlay1("3").build(), null, false);
        assertThat(lastDrawn().overlay1).isEqualTo("3");
        ScreenStack.of(player).refresh();
        assertThat(lastDrawn().overlay1).isNull();
        assertThat(lastDrawn().overlay0).isEqualTo("\u0001");
    }

    private void graphic(String model, String font, int linesPerScreen) {
        when(display.vfdmodel()).thenReturn(model);
        when(display.displayHeight()).thenReturn(Integer.parseInt(model.substring(model.indexOf('x') + 1)));
        when(display.fontChars(font)).thenReturn(9);
        when(display.linesPerScreen()).thenReturn(linesPerScreen);
    }

    private static Lines lines(String line0, String line1) {
        return Lines.builder().line0(line0).line1(line1).build();
    }
}
