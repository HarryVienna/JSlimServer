package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Each player gets the display of its device at the HELO (Perl: the display class of the player class). */
class DisplaysTest {

    private final Players players = new Players();
    private final Displays displays = new Displays(players, mock(PlayerSettingsService.class), new PlayerMailboxes(), event -> { }, TestTexts.TRANSLATIONS);

    private Player connect(int deviceId, boolean bitmapped) {
        return players.connect(DisplayContexts.ID, TestDevice.silent(),
                DeviceProfiles.of(deviceId, 0, DisplayContexts.ID, "", bitmapped), "0");
    }

    @Test
    void theDisplayOfEachDevice() {
        assertThat(displays.attach(connect(4, false))).isInstanceOf(Squeezebox2Display.class);
        assertThat(displays.attach(connect(10, false))).isInstanceOf(BoomDisplay.class);
        assertThat(displays.attach(connect(5, false))).isInstanceOf(TransporterDisplay.class);
        assertThat(displays.attach(connect(2, true))).isInstanceOf(SqueezeboxGDisplay.class);
        assertThat(displays.attach(connect(2, false))).isInstanceOf(TextDisplay.class);
        assertThat(displays.attach(connect(7, false))).isInstanceOf(NoDisplay.class);
    }

    @Test
    void theDisplayIsKeptOverAReconnect_andReplacedWhenTheDeviceChanges() {
        Display first = displays.attach(connect(4, false));
        assertThat(displays.attach(connect(4, false))).isSameAs(first);
        assertThat(displays.attach(connect(10, false))).isNotSameAs(first).isInstanceOf(BoomDisplay.class);
        assertThat(players.of(DisplayContexts.ID).flatMap(Display::of)).containsInstanceOf(BoomDisplay.class);
    }
}
