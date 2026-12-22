package net.haraldkreuzer.jslimserver.web.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The image proxy (Perl: Slim::Web::ImageProxy): an external image of a menu, the queue or the status — e.g. the logo
 * of a radio station — is given to the clients as {@code /imageproxy/<url>/image.png}
 * ({@code control.dispatch.ImageProxy.proxiedImage}); this route delivers it, see
 * {@link ProxiedImages}.
 */
@RestController
public class ImageProxyController {

    private final ProxiedImages images;

    ImageProxyController(ProxiedImages images) {
        this.images = images;
    }

    /** Perl: getImage */
    @GetMapping("/imageproxy/{url}/{file}")
    public ResponseEntity<byte[]> image(@PathVariable String url, @PathVariable String file) {
        return images.image(url, file);
    }
}
