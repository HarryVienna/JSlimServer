package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.ModeFunctions;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** The screens follow the power (Perl: Player::power, Slim::Buttons::Power) */
class PowerScreensTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Players players = new Players();
    private final PlayerControl control = mock(PlayerControl.class);
    private final Display display = mock(Display.class);
    private final List<String> calls = new ArrayList<>();
    private final ScreenSavers screenSavers = mock(ScreenSavers.class);
    private final PowerScreens power = new PowerScreens(players, control, screenSavers, TestHome.of(calls), TestTexts.TRANSLATIONS);
    private Player player;

    @BeforeEach
    void setUp() {
        player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
    }

    @Test
    void offShowsTheEmptyOffScreenAlone_andTheScreensaverAtOnce() {
        ScreenStack.of(player).push(Screen.NONE);
        power.on(new PlayerEvent.PowerChanged(ID,false));
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).containsExactly(PowerScreens.OFF);
        verify(display, atLeastOnce()).killAnimation();
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display).update(lines.capture());
        assertThat(lines.getValue().line0).isEmpty();
        verify(screenSavers).check(player);
    }

    @Test
    void onShowsHome() {
        power.on(new PlayerEvent.PowerChanged(ID,true));
        assertThat(calls).containsExactly("home");
    }

    /** Perl: Player::welcomeScreen — briefly, holding back all updates; not at the HELO */
    @Test
    void turningOnGreets_theHeloDoesNot() {
        power.show(player, true);
        verify(display, never()).showBriefly(any(Lines.class), any(Brief.class));

        power.on(new PlayerEvent.PowerChanged(ID,true));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief =
                ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(brief.getValue().blockUpdate()).isTrue();
        assertThat(lines.getValue().center1).isEqualTo(TEXTS.text("FREE_YOUR_MUSIC"));
        assertThat(lines.getValue().fonts.get("graphic-320x32")).isEqualTo(new ScreenFonts.Family("standard"));
        assertThat(lines.getValue().fonts.get("graphic-160x32")).isEqualTo(new ScreenFonts.Family("standard_n"));
    }

    /** Perl: Boom::welcomeScreen — the logo, the character 0 of logoSB2.2 */
    @Test
    void theBoomGreetsWithItsLogo() {
        PlayerId boomId = PlayerId.of("00:04:20:05:00:02");
        Player boom = players.connect(boomId, TestDevice.silent(), DeviceProfiles.of(10, 60, boomId, ""), "60");
        Lines lines = power.welcomeLines(boom);
        assertThat(lines.center1).isEqualTo("0");
        assertThat(lines.fonts.get("graphic-160x32"))
                .isEqualTo(ScreenFonts.Parts.center("standard_n.1", "logoSB2.2"));
    }

    @Test
    void playOnTheOffScreenPowersOnAndPlays() {
        power.show(player, false);
        assertThat(ScreenStack.of(player).execute(PowerScreens.OFF, "play")).isTrue();
        InOrder order = inOrder(control);
        order.verify(control).execute(ID,new PlayerCommand.SetPower(true, false));
        order.verify(control).execute(ID,new PlayerCommand.Play());
        assertThat(ScreenStack.of(player).execute(PowerScreens.OFF, "stop")).isFalse();
    }

    /** The play button while off: the map gives modefunction_off->play, the off screen leaves it to the common functions */
    @Test
    void thePlayButtonWhileOffPowersOnAndPlays() {
        power.show(player, false);
        assertThat(ScreenStack.of(player).execute(PowerScreens.OFF, "modefunction_off->play")).isFalse();
        new ModeFunctions(mock(DigitalInput.class), mock(LineIn.class)).run(player, "off->play");
        InOrder order = inOrder(control);
        order.verify(control).execute(ID,new PlayerCommand.SetPower(true, false));
        order.verify(control).execute(ID,new PlayerCommand.Play());
    }
}
