package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.NoDisplay;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * The screens follow the power of the player (Perl: Slim::Player::Player::power — setMode 'off' or 'home'; the 'off'
 * mode of Slim::Buttons::Power). Also at the HELO, before the player has a screen.
 */
@Component
public class PowerScreens {

    /** The name the button maps know the off screen by */
    public static final String OFF = "off";

    private final Players players;
    private final PlayerControl control;
    private final ScreenSavers screenSavers;
    private final HomeScreens homeScreens;
    private final Translations translations;

    public PowerScreens(Players players, PlayerControl control, ScreenSavers screenSavers,
                        HomeScreens homeScreens, Translations translations) {
        this.translations = translations;
        this.players = players;
        this.control = control;
        this.screenSavers = screenSavers;
        this.homeScreens = homeScreens;
    }

    /** In the player's mailbox, where PlayerControl publishes; turning on also greets (not at the HELO) */
    @EventListener
    public void on(PlayerEvent.PowerChanged change) {
        players.of(change.playerId()).ifPresent(player -> {
            show(player, change.on());
            if (change.on()) welcome(player);
        });
    }

    /**
     * Perl: Player::welcomeScreen, Boom::welcomeScreen — briefly the welcome, holding back all updates (blockUpdate):
     * the Boom its logo (the character 0 of the font logoSB2.2), the others "Welcome to …" and "Free your music";
     * nothing to SqueezePlay ('jive' => undef), nothing without a display
     */
    private void welcome(Player player) {
        Display display = Display.of(player).orElse(null);
        if (display == null || display instanceof NoDisplay) return;
        display.showBriefly(welcomeLines(player), Brief.of(Duration.ZERO).withBlockUpdate(true)
                .withPopup(Popup.NONE));
    }

    Lines welcomeLines(Player player) {
        if (player.profile().has(DeviceProfile.Feature.WELCOME_LOGO)) {
            return Lines.builder().center0("").center1("0")
                    .fonts(Map.of("graphic-160x32", ScreenFonts.Parts.center("standard_n.1", "logoSB2.2")))
                    .build();
        }
        return Lines.builder()
                .center0(translations.text(player.profile(), "WELCOME_TO_"
                        + player.profile().model().toUpperCase(Locale.ROOT)))
                .center1(translations.text(player.profile(), "FREE_YOUR_MUSIC"))
                .fonts(Map.of("graphic-320x32", new ScreenFonts.Family("standard"),
                        "graphic-160x32", new ScreenFonts.Family("standard_n"),
                        "graphic-280x16", new ScreenFonts.Family("medium")))
                .screen2(Lines.empty())
                .build();
    }

    /**
     * On: home, alone on the stack. Off: the off screen alone, and the screensaver at once (Perl: Power setMode resets
     * the timer of ScreenSaver::screenSaver)
     */
    public void show(Player player, boolean on) {
        ScreenStack screens = ScreenStack.of(player);
        if (on) {
            homeScreens.show(player, null);
            return;
        }
        Display.of(player).ifPresent(Display::killAnimation);
        screens.set(offScreen(player));
        screenSavers.check(player);
    }

    /** The off screen, also the screensaver's default for off */
    Screen offScreen(Player player) {
        return new OffScreen(player, control);
    }
}
