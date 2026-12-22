package net.haraldkreuzer.jslimserver.core.input;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Transporter's digital inputs at the seam to the volume: VolumeFades and DeviceSettings are the real ones, the
 * frames are what the device gets.
 */
class DigitalInputTest {

    private static final PlayerId TRANSPORTER_ID = PlayerId.of("00:04:20:10:00:01");
    private static final DeviceProfile TRANSPORTER = DeviceProfiles.of(5, 87, TRANSPORTER_ID, "");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final DeviceSettings deviceSettings = new DeviceSettings(players, settings, mock(SettingsStore.class),
            mailboxes);
    private final VolumeFades fades = new VolumeFades(players, mailboxes, settings, deviceSettings);
    private final DigitalInput digitalInput = new DigitalInput(players, fades, mock(PlayerControl.class),
            mock(Translations.class));
    private final List<DeviceFrame> frames = new ArrayList<>();
    private final Player player;

    DigitalInputTest() {
        PlayerSettings stored = PlayerSettings.defaults(TRANSPORTER);
        when(settings.get(PlayerSettings.AREA, TRANSPORTER_ID))
                .thenReturn(stored.withAudio(stored.audio().withVolume(40)));
        player = players.connect(TRANSPORTER_ID, TestDevice.to(frames::add), TRANSPORTER, "87");
    }

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    @Test
    void afterAPauseFadeTheDigitalInputGetsTheStoredVolume() throws Exception {
        deviceSettings.sendVolume(TRANSPORTER_ID);
        byte[] storedGain = frames.getLast().payload();

        // Perl: _Pause — the volume fades down to 0 and stays there (tempVolume 0)
        CountDownLatch paused = new CountDownLatch(1);
        mailboxes.of(TRANSPORTER_ID).run(() -> fades.fade(player, -0.1, paused::countDown));
        assertThat(paused.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(player.tempVolume()).hasValue(0.0);

        // play source:toslink → overridePlayback → Transporter::setDigitalInput
        int toslink = DigitalInput.Input.TOSLINK.value();
        frames.clear();
        mailboxes.of(TRANSPORTER_ID).run(() -> digitalInput.switchTo(TRANSPORTER_ID,toslink));

        assertThat(frames).extracting(DeviceFrame::op).containsExactly("audg", "audp");
        assertThat(frames.getFirst().payload()).isEqualTo(storedGain);
        assertThat(frames.getLast().payload()).containsExactly(toslink);
        assertThat(player.tempVolume()).isEmpty();
    }
}
