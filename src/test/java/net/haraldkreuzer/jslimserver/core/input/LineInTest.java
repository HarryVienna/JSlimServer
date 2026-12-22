package net.haraldkreuzer.jslimserver.core.input;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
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
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The Boom's line in at the seam to the volume: VolumeFades and DeviceSettings are the real ones, the frames are
 * what the device gets.
 */
class LineInTest {

    private static final PlayerId BOOM_ID = PlayerId.of("00:04:20:12:34:56");
    private static final DeviceProfile BOOM = DeviceProfiles.of(10, 60, BOOM_ID, "");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final DeviceSettings deviceSettings = new DeviceSettings(players, settings, mock(SettingsStore.class),
            mailboxes);
    private final VolumeFades fades = new VolumeFades(players, mailboxes, settings, deviceSettings);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final LineIn lineIn = new LineIn(players, settings, fades, control, events, mock(Translations.class));
    private final List<DeviceFrame> frames = new ArrayList<>();
    private final Player player;

    LineInTest() {
        PlayerSettings stored = PlayerSettings.defaults(BOOM);
        when(settings.get(PlayerSettings.AREA, BOOM_ID))
                .thenReturn(stored.withAudio(stored.audio().withVolume(40)));
        player = players.connect(BOOM_ID, TestDevice.to(frames::add), BOOM, "60");
        player.lineInOut(1);   // a cable in the line in
    }

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    @Test
    void afterAPauseFadeTheLineInGetsTheStoredVolume() throws Exception {
        deviceSettings.sendVolume(BOOM_ID);
        byte[] storedGain = frames.getLast().payload();

        // Perl: _Pause — the volume fades down to 0 and stays there (tempVolume 0)
        CountDownLatch paused = new CountDownLatch(1);
        mailboxes.of(BOOM_ID).run(() -> fades.fade(player, -0.1, paused::countDown));
        assertThat(paused.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(player.tempVolume()).hasValue(0.0);

        // play linein:1 → overridePlayback → Boom::setLineIn
        frames.clear();
        mailboxes.of(BOOM_ID).run(() -> lineIn.switchTo(BOOM_ID,1));

        assertThat(frames).extracting(DeviceFrame::op).containsExactly("audg", "audp");
        assertThat(frames.getFirst().payload()).isEqualTo(storedGain);
        assertThat(frames.getLast().payload()).containsExactly(1);
        assertThat(player.tempVolume()).isEmpty();
    }

    /**
     * Perl: Boom::lineInOutStatus notifies the cable (and puts the line in on SqueezePlay's menu with its popup)
     * before the lios callback plays it; the display's menu follows after it played (updateMenu)
     */
    @Test
    void theCableIsToldBeforeTheLineInPlays_theMenusAfter() {
        player.lineInOut(0);

        mailboxes.of(BOOM_ID).run(() -> lineIn.lios(player, 1));

        InOrder order = inOrder(events, control);
        order.verify(events).publishEvent(new PlayerEvent.LineInOutChanged(BOOM_ID, 1, true, false));
        order.verify(control, atLeastOnce()).execute(eq(BOOM_ID), any(PlayerCommand.class));
        order.verify(events).publishEvent(new PlayerEvent.LineInPlugged(BOOM_ID, true));
    }

    @Test
    void theFirstCableInTheLineOutAsksForItsMode() {
        assertThat(PlayerSettings.defaults(BOOM).hardware().analogOut()).isEmpty();

        lineIn.lios(player, 3);   // the line in as before, a cable in the line out

        verify(events).publishEvent(new PlayerEvent.LineOutFirstPlugged(BOOM_ID));
    }
}
