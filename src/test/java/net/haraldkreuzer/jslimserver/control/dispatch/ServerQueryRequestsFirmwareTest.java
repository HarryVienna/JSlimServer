package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestFirmware;
import net.haraldkreuzer.jslimserver.core.firmware.Firmware;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** firmwareupgrade of a SqueezePlay device (Perl: Jive.pm firmwareUpgradeQuery, Slim::Utils::Firmware) */
class ServerQueryRequestsFirmwareTest {

    @TempDir
    Path folder;
    private ServerQueryRequests requests;

    @BeforeEach
    void setUp() {
        ServerHost host = new ServerHost(mock(SettingsStore.class), "192.168.1.5", 9000, Optional.empty());
        requests = new ServerQueryRequests(null, null, null, host, null, null, null, null, null, null,
                new Firmware(TestFirmware.in(folder)));
    }

    private Map<String, Object> ask(String version, String machine) {
        Map<String, Object> params = new HashMap<>();
        params.put("firmwareVersion", version);
        params.put("machine", machine);
        Request request = new Request(null, Operation.of("firmwareupgrade", true), params);
        requests.firmwareUpgradeQuery(request);
        return request.getResults();
    }

    @Test
    void withoutAFirmwareNoUrlAndNoUpgrade() {
        assertThat(ask("7.7.3 r16676", "baby")).containsExactlyEntriesOf(Map.of("firmwareUpgrade", 0));
    }

    @Test
    void theRelativeUrlFromR1659_theUpgradeForAnOlderRevision() throws IOException {
        Files.writeString(folder.resolve("baby.version"), "7.7.3 r16676\n");
        Files.write(folder.resolve("baby_7.7.3_r16676.bin"), new byte[]{1});
        assertThat(ask("7.7.2 r9663", "baby")).containsEntry("relativeFirmwareUrl", "/firmware/baby_7.7.3_r16676.bin")
                .containsEntry("firmwareUpgrade", 1);
        assertThat(ask("7.7.3 r16676", "baby")).containsEntry("firmwareUpgrade", 0);
        // Bug 6828: an old firmware gets the whole URL
        assertThat(ask("7.0 r1500", "baby")).containsEntry("firmwareUrl",
                "http://192.168.1.5:9000/firmware/baby_7.7.3_r16676.bin").doesNotContainKey("relativeFirmwareUrl");
    }

    @Test
    void theFileUnderItsNames() throws IOException {
        Files.writeString(folder.resolve("fab4.version"), "7.7.3 r16676\n");
        Files.write(folder.resolve("fab4_7.7.3_r16676.bin"), new byte[]{1});
        Firmware firmware = new Firmware(TestFirmware.in(folder));
        assertThat(firmware.squeezePlayFile("fab4_7.7.3_r16676.bin").map(Resource::getFilename)).contains("fab4_7.7.3_r16676.bin");
        // Perl: ^firmware/fab4.*\.bin — any name of the model is its file
        assertThat(firmware.squeezePlayFile("fab4_7.7.2_r9663.bin").map(Resource::getFilename)).contains("fab4_7.7.3_r16676.bin");
        assertThat(firmware.squeezePlayFile("baby_7.7.3_r16676.bin")).isEmpty();
        assertThat(firmware.squeezePlayFile("fab4.version")).isEmpty();
    }
}
