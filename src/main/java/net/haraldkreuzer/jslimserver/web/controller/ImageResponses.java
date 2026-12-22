package net.haraldkreuzer.jslimserver.web.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** The answers of the image routes and how long a client may keep them (Perl: Web::Graphics ONE_YEAR, ONE_DAY) */
final class ImageResponses {

    /** Perl: ONE_YEAR — a rendered cover (it has a new cover id when the image changes), an image of the proxy */
    static final CacheControl ONE_YEAR = CacheControl.maxAge(365, TimeUnit.DAYS);
    /** Perl: ONE_DAY — the image file of a cover as it is */
    static final CacheControl ONE_DAY = CacheControl.maxAge(1, TimeUnit.DAYS);

    private ImageResponses() {
    }

    static ResponseEntity<byte[]> image(byte[] data, String contentType, CacheControl cache) {
        return ResponseEntity.ok().contentType(mediaType(contentType)).cacheControl(cache).body(data);
    }

    /**
     * Perl: "Don't allow browsers to cache this error image" — the generic image (cover, radio) in the size asked,
     * never kept: the real image may come later
     */
    static ResponseEntity<byte[]> generic(Optional<ImageResize.Resized> image) {
        return image.map(resized -> image(resized.data(), resized.contentType(), CacheControl.noCache()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** The answer, but not to be kept by the client */
    static ResponseEntity<byte[]> notKept(ResponseEntity<byte[]> answer) {
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(answer.getHeaders());
        headers.setCacheControl(CacheControl.noCache());
        return new ResponseEntity<>(answer.getBody(), headers, answer.getStatusCode());
    }

    /** Perl: resize command failed, return 500 */
    static ResponseEntity<byte[]> failed() {
        return ResponseEntity.internalServerError().cacheControl(CacheControl.noCache()).build();
    }

    private static MediaType mediaType(String contentType) {
        try {
            return MediaType.parseMediaType(contentType);
        } catch (RuntimeException e) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }
}
