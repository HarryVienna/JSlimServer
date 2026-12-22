package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.core.firmware.Firmware;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The firmware a SqueezePlay device (Radio, Touch, Controller) loads after firmwareupgrade told it the URL (Perl:
 * Slim::Utils::Firmware, Slim::Web::Pages addRawDownload 'binary'): /firmware/&lt;model&gt;_&lt;version&gt;_r&lt;rev&gt;.bin
 * from the server's firmware (resources/firmware).
 */
@RestController
public class FirmwareController {

    private final Firmware firmware;

    public FirmwareController(Firmware firmware) {
        this.firmware = firmware;
    }

    @GetMapping("/firmware/{name}")
    public ResponseEntity<Resource> firmware(@PathVariable String name) {
        return firmware.squeezePlayFile(name)
                .map(file -> ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .body(file))
                .orElse(ResponseEntity.notFound().build());
    }
}
