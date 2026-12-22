package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.web.ImageSpec;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The files of the LMS the players fetch from the server (Perl: Slim::Web::HTTP with the HTML folders of the server
 * and the plugins laid over each other): from the resources folder web/ — the sound of the backup alarm and the icons
 * whose paths the server sends (html/images/…; under plugins/ only the images of the plugins, e.g. RadioBrowser).
 * <p>
 * An image name with a size that is no file of its own (e.g. artists_41x41_m.png) is the original resized
 * (Perl: Slim::Web::Graphics artworkRequest), see {@link ServerImages}.
 */
@RestController
public class WebFilesController {

    private final ServerImages images;

    public WebFilesController(ServerImages images) {
        this.images = images;
    }

    @GetMapping("/html/{*path}")
    public ResponseEntity<Resource> html(@PathVariable String path) {
        return file("html" + path);
    }

    @GetMapping("/plugins/{*path}")
    public ResponseEntity<Resource> plugins(@PathVariable String path) {
        return file("plugins" + path);
    }

    ResponseEntity<Resource> file(String path) {
        if (!ServerImages.valid(path)) return ResponseEntity.notFound().build();
        Resource resource = new ClassPathResource(ServerImages.ROOT + path);
        if (resource.isReadable()) {
            return ResponseEntity.ok().contentType(MediaTypeFactory.getMediaType(path)
                    .orElse(MediaType.APPLICATION_OCTET_STREAM)).body(resource);
        }
        // Perl: the spec off the path, keeping the file extension, and the original resized by it
        ImageSpec spec = ImageSpec.parse(path);
        if (!spec.sized()) return ResponseEntity.notFound().build();
        return images.image(spec.originalPath(path), spec)
                .<ResponseEntity<Resource>>map(image -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(image.contentType()))
                        .body(new ByteArrayResource(image.data())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
