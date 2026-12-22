package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Display;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Display.Brightness;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Display.Fonts;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Display.Modes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Display.Scrolling;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The defaults of a player's display, screensavers, remote and home menu by its device, as Perl's initPrefs of the
 * display classes, Graphics.pm, Display.pm, the player classes and Client.pm set them.
 */
class PlayerSettingsDisplayTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    private static final PlayerId ID = PlayerId.of("00:04:20:12:34:56");

    private static PlayerSettings of(int deviceId, boolean bitmapped) {
        return PlayerSettings.defaults(DeviceProfiles.of(deviceId, 100, ID, "", bitmapped));
    }

    @Test
    void theDefaultsAreValidForEveryDisplay() {
        for (int deviceId : new int[]{2, 3, 4, 5, 8, 10, 12})
            for (boolean bitmapped : new boolean[]{false, true})
                assertThat(VALIDATOR.validate(of(deviceId, bitmapped))).as("device %d", deviceId).isEmpty();
    }

    @Test
    void theBoom() {
        PlayerSettings boom = of(10, false);
        Display display = boom.display();
        assertThat(display.brightness()).isEqualTo(new Brightness(6, 6, 6, 2, 10));
        assertThat(display.fonts()).isEqualTo(new Fonts(
                List.of("light_n", "standard_n", "full_n"), 1, List.of("light_n", "standard_n", "full_n"), 2));
        assertThat(display.playing().current()).isEqualTo(1);
        assertThat(display.playing().available()).hasSize(11);
        assertThat(display.scrolling().pause()).isEqualTo(1.5);
        assertThat(display.scrolling().rate()).isEqualTo(0.033);
        assertThat(display.alwaysShowCount()).isFalse();
        assertThat(boom.homeMenu()).contains("PLUGIN_LINE_IN", "ALARM");
    }

    @Test
    void theSqueezebox2AndTheTransporter() {
        Display sb2 = of(4, false).display();
        assertThat(sb2.brightness()).isEqualTo(new Brightness(4, 1, 2, 2, 10));
        assertThat(sb2.fonts().active()).containsExactly("light", "standard", "full");
        assertThat(sb2.playing()).isEqualTo(new Modes(5, List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)));
        assertThat(sb2.scrolling()).isEqualTo(new Scrolling(0, 3.6, 3.6, 0.033, 0.033, 2, 3));
        assertThat(sb2.alwaysShowCount()).isTrue();

        PlayerSettings transporter = of(5, false);
        assertThat(transporter.display().visualizer()).isEqualTo(new Modes(2, List.of(0, 1, 2, 3, 4, 5)));
        assertThat(transporter.homeMenu()).contains("PLUGIN_DIGITAL_INPUT");
    }

    @Test
    void theSqueezebox1ItsGraphicAndItsTextDisplay() {
        Display graphic = of(2, true).display();
        assertThat(graphic.fonts().active()).containsExactly("small", "medium", "large", "huge");
        assertThat(graphic.scrolling()).isEqualTo(new Scrolling(0, 3.6, 3.6, 0.15, 0.1, 7, 7));

        Display text = of(2, false).display();
        assertThat(text.fonts()).isEqualTo(Fonts.NONE);
        assertThat(text.scrolling().rate()).isEqualTo(0.15);
        assertThat(text.text()).isEqualTo(new Display.Text(false, false, true));
    }

    @Test
    void theLevelOfTheState() {
        Brightness brightness = new Brightness(4, 1, 2, 2, 10);
        assertThat(brightness.level(true, false)).isEqualTo(4);
        assertThat(brightness.level(true, true)).isEqualTo(2);
        // idle dims only a player that is on
        assertThat(brightness.level(false, false)).isEqualTo(1);
        assertThat(brightness.level(false, true)).isEqualTo(1);
        assertThat(brightness.withLevel(true, false, 3)).isEqualTo(new Brightness(3, 1, 2, 2, 10));
        assertThat(brightness.withLevel(true, true, 0)).isEqualTo(new Brightness(4, 1, 0, 2, 10));
        assertThat(brightness.withLevel(false, true, 0)).isEqualTo(new Brightness(4, 0, 2, 2, 10));
        // Perl: Player::power — turning on restores the level, unless it is completely dark
        assertThat(brightness.poweredOn()).isSameAs(brightness);
        assertThat(brightness.withPowerOn(0).poweredOn()).isEqualTo(new Brightness(1, 1, 2, 2, 10));
    }

    @Test
    void whatEveryPlayerHas() {
        PlayerSettings radio = of(12, false);
        assertThat(radio.screenSavers()).isEqualTo(new PlayerSettings.ScreenSavers("screensaver", "nosaver",
                "SCREENSAVER.datetime", "SCREENSAVER.datetime", Duration.ofSeconds(30),
                new PlayerSettings.ScreenSavers.Clock(Optional.empty(), Optional.empty())));
        assertThat(radio.remote()).isEqualTo(new PlayerSettings.Remote("ir/Default.map", List.of()));
        assertThat(radio.display().titleFormats()).isEqualTo(new Display.TitleFormats(List.of(5, 1, 3, 6, 0), 4));
        assertThat(radio.homeMenu()).last().isEqualTo("SQUEEZENETWORK_CONNECT");
        assertThat(DeviceProfiles.of(12, 100, ID, "").display()).isEqualTo(DeviceProfile.Display.NONE);
    }
}
