package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.TestFirmware;
import net.haraldkreuzer.jslimserver.core.firmware.Firmware;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** /firmware/&lt;name&gt;.bin for a SqueezePlay device (Perl: Slim::Web::Pages addRawDownload 'binary') */
class FirmwareControllerTest {

    @TempDir
    Path folder;

    @Test
    void theFirmwareOfTheModelAsBinary_otherNamesAreNotFound() throws IOException {
        Files.writeString(folder.resolve("baby.version"), "7.7.3 r16676\n");
        Files.write(folder.resolve("baby_7.7.3_r16676.bin"), new byte[]{1, 2, 3});
        FirmwareController controller = new FirmwareController(new Firmware(TestFirmware.in(folder)));

        ResponseEntity<Resource> found = controller.firmware("baby_7.7.3_r16676.bin");
        assertThat(found.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(found.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_OCTET_STREAM);
        assertThat(found.getBody().getContentAsByteArray()).containsExactly(1, 2, 3);

        assertThat(controller.firmware("fab4_7.7.3_r16676.bin").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.firmware("baby.version").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
