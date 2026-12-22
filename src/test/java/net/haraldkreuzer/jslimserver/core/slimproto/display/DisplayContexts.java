package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.font.Fonts;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** A display context for tests: a player on a test device, its default settings, a mailbox, no events, the fonts */
final class DisplayContexts {

    static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");
    static final DeviceProfile SQUEEZEBOX2 = DeviceProfiles.of(4, 137, ID, "");
    private static final Fonts FONTS = Fonts.fromClasspath();

    private DisplayContexts() {
    }

    static DisplayContext of(DeviceProfile profile) {
        return of(profile, frame -> { });
    }

    /** ... whose frames to the device go to {@code out} */
    static DisplayContext of(DeviceProfile profile, Consumer<DeviceFrame> out) {
        return of(profile, out, () -> PlayerSettings.defaults(profile));
    }

    /** ... with the settings the test gives (power, visualizer) */
    static DisplayContext of(DeviceProfile profile, Consumer<DeviceFrame> out,
                             Supplier<PlayerSettings> settings) {
        return of(profile, out, settings, event -> { });
    }

    /** ... whose events (the displaystatus notifications) go to {@code events} */
    static DisplayContext of(DeviceProfile profile, Consumer<DeviceFrame> out,
                             Supplier<PlayerSettings> settings, Consumer<DisplayNotified> events) {
        return of(profile, TestDevice.to(out), settings, events);
    }

    /** ... on this device: the player is connected while it is open */
    static DisplayContext of(DeviceProfile profile, TestDevice device) {
        return of(profile, device, () -> PlayerSettings.defaults(profile), event -> { });
    }

    private static DisplayContext of(DeviceProfile profile, TestDevice device, Supplier<PlayerSettings> settings,
                                     Consumer<DisplayNotified> events) {
        Player player = new Players().connect(ID, device, profile, "0");
        return new DisplayContext(player, settings, new PlayerMailboxes().of(ID), events, FONTS,
                TestTexts.TRANSLATIONS);
    }
}
