package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.screen.widget.Slider;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;

/**
 * The volume screen of a player with a display (Perl: Slim::Buttons::Volume): a slider "INPUT.Volume" that changes
 * the volume at once and closes itself after a moment without a button. Opened by the common function 'volume'.
 * <p>
 * Perl puts a mode 'volume' without functions below the slider; here the slider's passback goes to "volume", which no
 * screen answers, so the common functions get it like in Perl.
 */
@Component
public class VolumeScreen {

    /** The name the button maps know the slider by */
    public static final String NAME = "INPUT.Volume";
    /** Perl: the mode below INPUT.Volume, the passback target */
    private static final String PARENT = "volume";
    /** Perl: _volumeIdleChecker — every half second */
    private static final Duration CHECK = Duration.ofMillis(500);

    private final Widgets widgets;
    private final PlayerControl control;
    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final Buttons buttons;
    private final Translations translations;

    public VolumeScreen(Widgets widgets, PlayerControl control, PlayerSettingsService settings,
                        PlayerMailboxes mailboxes, Buttons buttons, Translations translations) {
        this.translations = translations;
        this.widgets = widgets;
        this.control = control;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.buttons = buttons;
    }

    /**
     * Perl: Volume setMode — push the slider, run the button that opened it again in the slider (passthrough: volup
     * becomes up), and close it after the timeout without a button
     */
    public void open(Player player, Duration timeout) {
        open(player, timeout, true);
    }

    /** Perl: Volume setMode with passthrough 0 (the volumemode button) — the button is not run again */
    public void open(Player player, Duration timeout, boolean passthrough) {
        Slider slider = widgets.slider(player, NAME)
                .range(() -> 0, () -> 100, () -> 0, 1)
                .value(volume(player))
                .parentMode(PARENT)
                .header(value -> translations.text(player.profile(), "VOLUME") + volumeText(player, value,
                        translations))
                .onChange(change -> control.execute(player.id(),
                        new PlayerCommand.SetVolume(change.up() ? (int) change.amount() : -(int) change.amount(), true)));
        slider.onExit((value, exitType) -> exit(player, slider, exitType));
        // Perl: 'screen2' => 'inherit'
        slider.screen2(Screen.Screen2.INHERIT);
        // TODO Perl: 'lines' => $client->customVolumeLines(), 'visu' => [0]
        ScreenStack.of(player).push(slider);
        // Perl: executeButton($client, $client->lastirbutton, $client->lastirtime) — without orFunction
        if (passthrough && IrState.of(player).getLastButton() != null) {
            buttons.press(player, IrState.of(player).getLastButton(), IrState.of(player).getLastTime(), null, false);
        }
        checkIdle(player, slider, timeout);
    }

    /** The volume in the settings: negative while muted */
    private int volume(Player player) {
        return settings.get(PlayerSettings.AREA, player.id()).audio().volume();
    }

    /**
     * Perl: volumeString — the volume after the header: the value (Squeezebox), dB on a Transporter with its display
     * (Transporter::volumeString: $client->display->isa('Slim::Display::Transporter'), also the SoftSqueeze in the
     * Transporter skin), MUTED at 0 or below
     */
    static String volumeText(Player player, double volume, Translations translations) {
        if (volume <= 0) return " (" + translations.text(player.profile(), "MUTED") + ")";
        if (player.profile().display() == DeviceProfile.Display.TRANSPORTER) {
            return String.format(Locale.ROOT, " (%.2f dB)", -Math.abs(volume / 2 - 50));
        }
        return " (" + (int) volume + ")";
    }

    /** Perl: _volumeIdleChecker — while the slider is shown, close it when no button came for the timeout */
    private void checkIdle(Player player, Slider slider, Duration timeout) {
        mailboxes.of(player.id()).schedule(() -> {
            if (ScreenStack.of(player).top().orElse(null) != slider) return;
            double idle = System.currentTimeMillis() / 1000.0 - IrState.of(player).getLastActivity();
            if (idle < timeout.toMillis() / 1000.0) checkIdle(player, slider, timeout);
            else exit(player, slider, null);
        }, CHECK);
    }

    /**
     * Perl: volumeExitHandler — left, passback, exit and the timeout go back (and close a screensaver below on left or
     * exit), right bumps
     */
    private void exit(Player player, Slider slider, String exitType) {
        String type = exitType != null ? exitType.toUpperCase(Locale.ROOT) : "";
        if (type.isEmpty() || type.matches(".*(LEFT|PASSBACK|EXIT).*")) {
            if (ScreenStack.of(player).top().orElse(null) != slider) return;
            ScreenStack screens = ScreenStack.of(player);
            screens.goBack();
            String mode = screens.mode();
            if (type.matches(".*(LEFT|EXIT).*") && mode != null && mode.toLowerCase(Locale.ROOT).startsWith("screensaver")) {
                screens.goBack();
            }
            screens.refresh();
        } else if (type.equals("RIGHT")) {
            Display.of(player).ifPresent(display -> display.bumpRight());
        }
    }
}
