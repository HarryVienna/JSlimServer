package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.library.entity.ArtworkCache;
import net.haraldkreuzer.jslimserver.web.ImageSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * An external image through the server (Perl: Slim::Web::ImageProxy getImage): fetched (https too, which the old
 * controllers cannot), resized to the spec of the request and kept in the artwork cache. The address the clients get
 * is {@code control.dispatch.ImageProxy.proxiedImage}. Blocking: it runs on the threads of
 * the synchronous controllers (HttpBoundaryConfig).
 */
@Component
class ProxiedImages {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProxiedImages.class);

    private static final Pattern EXTERNAL = Pattern.compile("(?i)^https?:.*");
    /** Perl: "no need to resize data if … original size requested" — the spec is only a png/jpg extension */
    private static final Pattern ORIGINAL_SIZE = Pattern.compile("(?i)^\\.(?:png|jpe?g).*");
    /** No spec: the image as it is, if it is one */
    private static final ImageSpec AS_IT_IS = ImageSpec.parse("image");

    static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_CACHE_ENTRIES = 2000;

    private final ArtworkCacheService cache;
    private final ServerImages serverImages;
    private final boolean allowLoopback;
    private final int maxBytes;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Autowired
    ProxiedImages(ArtworkCacheService cache, ServerImages serverImages) {
        this(cache, serverImages, false, MAX_BYTES);
    }

    ProxiedImages(ArtworkCacheService cache, ServerImages serverImages, boolean allowLoopback, int maxBytes) {
        this.cache = cache;
        this.serverImages = serverImages;
        this.allowLoopback = allowLoopback;
        this.maxBytes = maxBytes;
    }

    /**
     * Perl: getImage — from the cache, else fetched, resized and kept; an image that cannot be had is the radio
     * icon in the size of the request, not kept (Perl: _artworkError; the station may get its logo back)
     *
     * @param url  the external URL; anything but http(s) is refused
     * @param file the file name with the spec (image_41x41_m.png, cover.jpg)
     */
    ResponseEntity<byte[]> image(String url, String file) {
        if (!EXTERNAL.matcher(url).matches()) return ResponseEntity.notFound().build();
        String key = "imageproxy/" + url + "/" + file;
        Optional<ArtworkCache> kept = cache.get(key);
        if (kept.isPresent()) {
            return ImageResponses.image(kept.get().getData(), kept.get().getContentType(), ImageResponses.ONE_YEAR);
        }
        ImageSpec spec = ImageSpec.parse(file);
        Optional<ImageResize.Resized> image = fetch(url)
                .flatMap(data -> resize(data, ORIGINAL_SIZE.matcher(spec.text()).matches() ? AS_IT_IS : spec));
        if (image.isEmpty()) return ImageResponses.generic(serverImages.generic("radio", spec));
        try {
            cache.set(key, image.get().contentType(), System.currentTimeMillis() / 1000L, url, image.get().data());
            cache.trimProxied(MAX_CACHE_ENTRIES);
        } catch (RuntimeException e) {
            LOGGER.warn("imageproxy: cannot cache {}: {}", url, e.getMessage());
        }
        return ImageResponses.image(image.get().data(), image.get().contentType(), ImageResponses.ONE_YEAR);
    }

    private Optional<byte[]> fetch(String url) {
        try {
            URI current = URI.create(url);
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (!isAllowedTarget(current)) {
                    LOGGER.debug("imageproxy: refusing target {}", current);
                    return Optional.empty();
                }
                HttpRequest request = HttpRequest.newBuilder(current)
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", "JSlimServer/1.0")
                        .GET().build();
                HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = response.body()) {
                    int status = response.statusCode();
                    if (isRedirect(status)) {
                        Optional<String> location = response.headers().firstValue("Location");
                        if (location.isEmpty() || hop == MAX_REDIRECTS) return Optional.empty();
                        current = current.resolve(location.get());
                        continue;
                    }
                    if (status != 200) {
                        LOGGER.debug("imageproxy: {} answered {}", current, status);
                        return Optional.empty();
                    }
                    if (!isAllowedContentType(response)) {
                        LOGGER.debug("imageproxy: refusing content type for {}", current);
                        return Optional.empty();
                    }
                    long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
                    if (declared > maxBytes) {
                        LOGGER.debug("imageproxy: {} exceeds size limit ({} bytes)", current, declared);
                        return Optional.empty();
                    }
                    byte[] data = body.readNBytes(maxBytes + 1);
                    if (data.length == 0 || data.length > maxBytes) {
                        LOGGER.debug("imageproxy: {} body empty or exceeds {} bytes", current, maxBytes);
                        return Optional.empty();
                    }
                    return Optional.of(data);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.debug("imageproxy: cannot fetch {}: {}", url, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }

    private boolean isAllowedTarget(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) return false;
        String host = uri.getHost();
        if (host == null || host.isBlank()) return false;
        if (allowLoopback) return true;
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                        || address.isAnyLocalAddress() || address.isMulticastAddress()) {
                    return false;
                }
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static boolean isAllowedContentType(HttpResponse<?> response) {
        Optional<String> header = response.headers().firstValue("Content-Type");
        if (header.isEmpty()) return true;
        String type = header.get().toLowerCase(Locale.ROOT).split(";")[0].trim();
        return type.isEmpty() || type.startsWith("image/")
                || type.equals("application/octet-stream") || type.equals("binary/octet-stream");
    }

    /** Empty if it is no image the server can read (SVG, a page instead of an image, webp) */
    private static Optional<ImageResize.Resized> resize(byte[] data, ImageSpec spec) {
        try {
            return Optional.ofNullable(ImageResize.resize(data, spec));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
