package net.haraldkreuzer.jslimserver.core.player;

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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Opening at the HELO, changing in the mailbox. */
class PlayerSettingsServiceTest {

    record Tone(int bass) {
        static Tone defaults(DeviceProfile device) {
            return new Tone("boom".equals(device.model()) ? 0 : 50);
        }
    }

    record Wake(boolean enabled) { }

    static final SettingsArea.PerPlayer<Tone> TONE = new SettingsArea.PerPlayer<>("player", Tone.class, Tone::defaults);
    static final SettingsArea.PerPlayer<Wake> WAKE =
            new SettingsArea.PerPlayer<>("alarms", Wake.class, device -> new Wake(true));

    static final PlayerId RADIO = PlayerId.of("00:04:20:2B:05:91");
    static final DeviceProfile BOOM = new DeviceProfile("boom", "boom", "Squeezebox Boom",
            DeviceProfile.CLIENT.formats(),
            DeviceProfile.CLIENT.maxSampleRate(), DeviceProfile.CLIENT.maxSampleSize(), DeviceProfile.CLIENT.features(),
            DeviceProfile.CLIENT.mixer(), DeviceProfile.CLIENT.volumeCurve(), DeviceProfile.Display.BOOM, DeviceProfile.Home.BOOM);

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
        beans.addBean("tone", TONE);
        beans.addBean("wake", WAKE);
        ObjectProvider<SettingsArea.PerPlayer<?>> areas = (ObjectProvider<SettingsArea.PerPlayer<?>>)
                (ObjectProvider<?>) beans.getBeanProvider(SettingsArea.PerPlayer.class);
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
        return new PlayerSettingsService(store, mailboxes, areas, players);
    }

    @Test
    void theHelloOpensEveryAreaOverTheDevicesDefaults() {
        PlayerSettingsService service = service();

        open(service, RADIO, BOOM);

        assertThat(service.get(TONE, RADIO)).isEqualTo(new Tone(0));
        assertThat(service.get(WAKE, RADIO)).isEqualTo(new Wake(true));
        assertThat(prefs.resolve("players/00-04-20-2b-05-91/player.yaml")).exists();
        assertThat(prefs.resolve("players/00-04-20-2b-05-91/alarms.yaml")).exists();
    }

    @Test
    void aSecondHelloKeepsWhatIsLoaded() {
        PlayerSettingsService service = service();
        open(service, RADIO, BOOM);
        service.update(TONE, RADIO, t -> new Tone(5));

        open(service, RADIO, DeviceProfile.CLIENT);

        assertThat(service.get(TONE, RADIO)).isEqualTo(new Tone(5));
    }

    @Test
    void aChangeRunsInThePlayersMailbox() {
        PlayerSettingsService service = service();
        open(service, RADIO, DeviceProfile.CLIENT);
        AtomicReference<Boolean> inMailbox = new AtomicReference<>();

        Tone after = service.update(TONE, RADIO, t -> {
            inMailbox.set(mailboxes.of(RADIO).isCurrent());
            return new Tone(10);
        });

        assertThat(after).isEqualTo(new Tone(10));
        assertThat(inMailbox.get()).isTrue();
    }

    @Test
    void forgetDropsThePlayersSettings() {
        PlayerSettingsService service = service();
        open(service, RADIO, DeviceProfile.CLIENT);

        service.forget(RADIO);

        assertThat(Files.exists(prefs.resolve("players/00-04-20-2b-05-91/player.yaml"))).isFalse();
        assertThat(Files.exists(prefs.resolve("players/00-04-20-2b-05-91/alarms.yaml"))).isFalse();
        assertThatThrownBy(() -> service.get(TONE, RADIO)).isInstanceOf(IllegalStateException.class);
    }
}
