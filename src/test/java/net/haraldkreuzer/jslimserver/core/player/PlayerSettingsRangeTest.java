package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.TestDevice;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The tone controls stay within the range of the device's mixer. */
class PlayerSettingsRangeTest {

    static final PlayerId PLAYER = PlayerId.of("00:04:20:12:34:56");
    static final DeviceProfile BOOM = new DeviceProfile("boom", "boom", "Squeezebox Boom",
            DeviceProfile.CLIENT.formats(),
            DeviceProfile.CLIENT.maxSampleRate(), DeviceProfile.CLIENT.maxSampleSize(), DeviceProfile.CLIENT.features(),
            DeviceProfile.CLIENT.mixer().withBass(new DeviceProfile.Range(-23, 23))
                    .withTreble(new DeviceProfile.Range(-23, 23)).withXl(new DeviceProfile.Range(0, 3)),
            DeviceProfile.CLIENT.volumeCurve(), DeviceProfile.Display.BOOM, DeviceProfile.Home.BOOM);

    @TempDir
    Path prefs;

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private SettingsStore store;

    @AfterEach
    void tearDown() {
        if (store != null) store.close();
        mailboxes.shutdown();
    }

    private final Players players = new Players();

    /** The HELO: the player with its device (core.player.Players), then its settings */
    private void open(PlayerSettingsService service, PlayerId id, DeviceProfile device) {
        players.connect(id, TestDevice.silent(), device, "0");
        service.open(id);
    }

    @SuppressWarnings("unchecked")
    private PlayerSettingsService service() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("players", PlayerSettings.AREA);
        ObjectProvider<SettingsArea.PerPlayer<?>> areas = (ObjectProvider<SettingsArea.PerPlayer<?>>)
                (ObjectProvider<?>) beans.getBeanProvider(SettingsArea.PerPlayer.class);
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
        return new PlayerSettingsService(store, mailboxes, areas, players);
    }

    @Test
    void aStoredValueBeyondTheRangeGetsTheDevicesDefault() throws IOException {
        // a Boom with bass and treble 50 from the old defaults
        Files.createDirectories(prefs.resolve("players/" + PLAYER.fileName()));
        Files.writeString(prefs.resolve("players/" + PLAYER.fileName() + "/player.yaml"), """
                id: 00:04:20:12:34:56
                audio:
                  bass: 50
                  treble: -40
                """);
        PlayerSettingsService service = service();

        open(service, PLAYER, BOOM);

        PlayerSettings.Audio audio = service.get(PlayerSettings.AREA, PLAYER).audio();
        assertThat(audio.bass()).isZero();
        assertThat(audio.treble()).isZero();
        assertThat(service.device(PLAYER)).isEqualTo(BOOM);
    }

    @Test
    void aChangeBeyondTheRangeIsRefused() {
        PlayerSettingsService service = service();
        open(service, PLAYER, BOOM);

        SettingsValues.Outcome<PlayerSettings> refused = service.tryUpdate(PlayerSettings.AREA, PLAYER,
                s -> new SettingsValues.Outcome.Valid<>(s.withAudio(s.audio().withBass(50))));
        assertThat(refused.errors()).containsOnlyKeys("audio.bass");
        assertThatThrownBy(() -> service.update(PlayerSettings.AREA, PLAYER, s -> s.withAudio(s.audio().withBass(50))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.get(PlayerSettings.AREA, PLAYER).audio().bass()).isZero();

        service.update(PlayerSettings.AREA, PLAYER, s -> s.withAudio(s.audio().withBass(-5).withVolume(30)));
        assertThat(service.get(PlayerSettings.AREA, PLAYER).audio().bass()).isEqualTo(-5);
    }
}
