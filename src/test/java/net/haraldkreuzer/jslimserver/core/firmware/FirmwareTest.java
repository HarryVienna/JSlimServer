package net.haraldkreuzer.jslimserver.core.firmware;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestFirmware;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a player needs another firmware (Perl: Squeezebox::needsUpgrade with the .version files of the LMS 8.3.0,
 * Slim::Utils::Firmware need_upgrade)
 */
class FirmwareTest {

    @TempDir
    Path folder;
    private Firmware firmware;

    @BeforeEach
    void setUp() throws IOException {
        for (String model : List.of("boom", "receiver", "squeezebox", "squeezebox2", "transporter")) {
            try (InputStream in = getClass().getResourceAsStream("/firmware/" + model + ".version")) {
                Files.copy(in, folder.resolve(model + ".version"));
            }
        }
        firmware = new Firmware(TestFirmware.in(folder));
    }

    private static void assertUpgrade(Firmware.Decision decision, int to, String file) {
        assertThat(decision).isInstanceOfSatisfying(Firmware.Decision.Upgrade.class, upgrade -> {
            assertThat(upgrade.to()).isEqualTo(to);
            assertThat(upgrade.file().getFilename()).isEqualTo(file);
        });
    }

    private void image(String name) throws IOException {
        Files.write(folder.resolve(name), new byte[]{1, 2, 3});
    }

    @Test
    void theBoomGoesThrough30_thenTo57() throws IOException {
        image("boom_30.bin");
        image("boom_57.bin");
        assertUpgrade(firmware.decision("boom", 12), 30, "boom_30.bin");
        assertUpgrade(firmware.decision("boom", 30), 57, "boom_57.bin");
        assertThat(firmware.decision("boom", 57)).isEqualTo(new Firmware.Decision.None());
    }

    @Test
    void aFirmwareFromTheFutureGoesBackToTheDefault() throws IOException {
        image("transporter_87.bin");
        assertUpgrade(firmware.decision("transporter", 90), 87, "transporter_87.bin");
    }

    @Test
    void withoutTheImageTheFirmwareIsMissing_upToDateNeedsNone() {
        assertThat(firmware.decision("receiver", 60)).isEqualTo(new Firmware.Decision.Missing(77));
        assertThat(firmware.decision("receiver", 77)).isEqualTo(new Firmware.Decision.None());
    }

    @Test
    void theFirstSqueezeboxTo10_then40() throws IOException {
        image("squeezebox_10.bin");
        image("squeezebox_40.bin");
        assertThat(firmware.decision("squeezebox", 5)).isInstanceOf(Firmware.Decision.Upgrade.class)
                .extracting(d -> ((Firmware.Decision.Upgrade) d).to()).isEqualTo(10);
        assertThat(firmware.decision("squeezebox", 39)).extracting(d -> ((Firmware.Decision.Upgrade) d).to())
                .isEqualTo(40);
        assertThat(firmware.decision("squeezebox", 40)).isEqualTo(new Firmware.Decision.None());
    }

    @Test
    void anEmptyImageIsMissing_anUnknownModelOrRevisionNeedsNone() throws IOException {
        Files.write(folder.resolve("squeezebox2_137.bin"), new byte[0]);
        assertThat(firmware.decision("squeezebox2", 100)).isEqualTo(new Firmware.Decision.Missing(137));
        assertThat(firmware.decision("unknown", 1)).isEqualTo(new Firmware.Decision.None());
        assertThat(firmware.decision("boom", 0)).isEqualTo(new Firmware.Decision.None());
    }

    @Test
    void onlyThePlayersTheServerUpdates() throws IOException {
        image("boom_57.bin");
        Players players = new Players();
        PlayerId boomId = PlayerId.of("00:04:20:ff:00:10");
        Player boom = players.connect(boomId, TestDevice.silent(), DeviceProfiles.of(10, 40, boomId, ""), "40");
        PlayerId softId = PlayerId.of("00:04:20:ff:00:11");
        Player soft = players.connect(softId, TestDevice.silent(), DeviceProfiles.of(6, 1, softId, ""), "1");
        PlayerId radioId = PlayerId.of("00:04:20:ff:00:12");
        Player radio = players.connect(radioId, TestDevice.silent(), DeviceProfiles.of(12, 0, radioId,
                "Model=baby,ModelName=Squeezebox Radio,Firmware=7.7.3-r16676"), "7.7.3-r16676");
        assertThat(firmware.decision(boom)).isInstanceOf(Firmware.Decision.Upgrade.class);
        assertThat(firmware.decision(soft)).isInstanceOf(Firmware.Decision.None.class);
        assertThat(firmware.decision(radio)).isInstanceOf(Firmware.Decision.None.class);
    }

    @Test
    void squeezePlay_anotherVersionOrAnOlderRevision() throws IOException {
        Files.writeString(folder.resolve("baby.version"), "7.7.3 r16676\nsdi@padbuild #24\n");
        assertThat(firmware.squeezePlay("baby")).isEmpty();
        assertThat(firmware.squeezePlayNeedsUpgrade("7.7.2 r9663", "baby")).isFalse();
        image("baby_7.7.3_r16676.bin");
        assertThat(firmware.squeezePlay("baby")).hasValueSatisfying(fw ->
                assertThat(fw.path()).isEqualTo("/firmware/baby_7.7.3_r16676.bin"));
        assertThat(firmware.squeezePlayNeedsUpgrade("7.7.2 r9663", "baby")).isTrue();
        assertThat(firmware.squeezePlayNeedsUpgrade("7.7.3 r16000", "baby")).isTrue();
        assertThat(firmware.squeezePlayNeedsUpgrade("7.7.3 r16676", "baby")).isFalse();
        assertThat(firmware.squeezePlayNeedsUpgrade("7.7.3 r17000", "baby")).isFalse();
        assertThat(firmware.squeezePlayNeedsUpgrade("garbage", "baby")).isFalse();
        assertThat(firmware.squeezePlay("squeezeplay")).isEmpty();
    }

    @Test
    void squeezePlay_aCustomFirmwareFirst() throws IOException {
        Files.writeString(folder.resolve("fab4.version"), "7.7.3 r16676\n");
        image("fab4_7.7.3_r16676.bin");
        Files.writeString(folder.resolve("custom.fab4.version"), "8.0.1 r1234\n");
        image("custom.fab4.bin");
        assertThat(firmware.squeezePlay("fab4")).hasValueSatisfying(fw -> {
            assertThat(fw.version()).isEqualTo("8.0.1");
            assertThat(fw.path()).isEqualTo("/firmware/custom.fab4.bin");
        });
    }

    /** The firmware that comes with the server (resources/firmware), read from the class path */
    @Test
    void theServersOwnFirmware_fromTheClassPath() {
        Firmware own = new Firmware(new FirmwareFiles(new DefaultResourceLoader()));
        assertUpgrade(own.decision("boom", 12), 30, "boom_30.bin");
        assertUpgrade(own.decision("boom", 30), 57, "boom_57.bin");
        assertUpgrade(own.decision("squeezebox2", 100), 137, "squeezebox2_137.bin");
        assertUpgrade(own.decision("transporter", 80), 87, "transporter_87.bin");
        assertUpgrade(own.decision("receiver", 70), 77, "receiver_77.bin");
        assertUpgrade(own.decision("squeezebox", 5), 10, "squeezebox_10.bin");
        assertUpgrade(own.decision("squeezebox", 10), 40, "squeezebox_40.bin");
        assertThat(own.decision("squeezebox2", 137)).isEqualTo(new Firmware.Decision.None());
        assertThat(own.file("boom", 57)).hasValueSatisfying(file -> {
            try {
                assertThat(file.contentLength()).isEqualTo(655360);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void namesOutsideTheFolderAreNoFiles() {
        FirmwareFiles files = TestFirmware.in(folder);
        assertThat(files.file("../boom.version")).isEmpty();
        assertThat(files.file("boom.version")).isPresent();
    }
}
