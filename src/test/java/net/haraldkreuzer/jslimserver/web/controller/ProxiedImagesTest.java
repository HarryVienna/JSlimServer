package net.haraldkreuzer.jslimserver.web.controller;

import com.sun.net.httpserver.HttpServer;
import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.library.entity.ArtworkCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The image proxy (Perl: Slim::Web::ImageProxy getImage) */
class ProxiedImagesTest {

    private HttpServer server;
    private final AtomicInteger fetched = new AtomicInteger();
    private final ArtworkCacheService cache = mock(ArtworkCacheService.class);
    private final ProxiedImages proxy = new ProxiedImages(cache, new ServerImages(), true, 64 * 1024);

    @BeforeEach
    void start() throws Exception {
        byte[] png = bytes(new BufferedImage(512, 256, BufferedImage.TYPE_INT_RGB), "png");
        byte[] jpg = bytes(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/logo.png", exchange -> {
            fetched.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, png.length);
            exchange.getResponseBody().write(png);
            exchange.close();
        });
        server.createContext("/logo.jpg", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
            exchange.sendResponseHeaders(200, jpg.length);
            exchange.getResponseBody().write(jpg);
            exchange.close();
        });
        server.createContext("/page", exchange -> {
            byte[] html = "<html></html>".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, html.length);
            exchange.getResponseBody().write(html);
            exchange.close();
        });
        server.createContext("/html", exchange -> {
            byte[] html = "<html>not an image</html>".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, html.length);
            exchange.getResponseBody().write(html);
            exchange.close();
        });
        server.createContext("/huge.png", exchange -> {
            byte[] huge = new byte[128 * 1024];
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, huge.length);
            exchange.getResponseBody().write(huge);
            exchange.close();
        });
        server.start();
        when(cache.get(anyString())).thenReturn(Optional.empty());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static byte[] bytes(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static BufferedImage image(ResponseEntity<byte[]> answer) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(answer.getBody()));
    }

    @Test
    void theImageIsFetchedResizedToTheSpecAndKept() throws Exception {
        String url = url("/logo.png");

        ResponseEntity<byte[]> answer = proxy.image(url, "image_41x41_m.png");

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getHeaders().getCacheControl()).isEqualTo("max-age=31536000");
        BufferedImage image = image(answer);
        assertThat(image.getWidth()).isEqualTo(41);
        assertThat(image.getHeight()).isEqualTo(41);             // padded, transparent
        verify(cache).set(eq("imageproxy/" + url + "/image_41x41_m.png"), eq("image/png"), any(), eq(url), any());
        verify(cache).trimProxied(org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void withOnlyAnExtensionTheImageAsItIs() throws Exception {
        // Perl: no need to resize data if … original size requested — a jpg stays a jpg for image.png
        ResponseEntity<byte[]> answer = proxy.image(url("/logo.jpg"), "image.png");
        assertThat(answer.getHeaders().getContentType().toString()).isEqualTo("image/jpeg");
        assertThat(image(answer).getWidth()).isEqualTo(64);
    }

    @Test
    void aKeptImageIsNotFetchedAgain() {
        ArtworkCache kept = new ArtworkCache(1L, "image/png", null, "u", new byte[] {1, 2});
        when(cache.get(anyString())).thenReturn(Optional.of(kept));

        assertThat(proxy.image(url("/logo.png"), "image.png").getBody()).containsExactly(1, 2);
        assertThat(fetched).hasValue(0);
    }

    @Test
    void aMissingOrUnreadableImageIsTheRadioIcon_notKept_aFileIsRefused() throws Exception {
        ResponseEntity<byte[]> radio = proxy.image(url("/none.png"), "image_41x41_m.png");
        assertThat(radio.getStatusCode().value()).isEqualTo(200);                // Perl: _artworkError
        assertThat(radio.getHeaders().getCacheControl()).isEqualTo("no-cache");
        assertThat(image(radio).getWidth()).isEqualTo(41);

        assertThat(proxy.image(url("/page"), "image.png").getHeaders().getCacheControl()).isEqualTo("no-cache");
        verify(cache, never()).set(contains("none.png"), any(), any(), any(), any());
        verify(cache, never()).set(contains("page"), any(), any(), any(), any());

        assertThat(proxy.image("file:///etc/passwd", "image.png").getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void loopbackTargets_oversizedBodies_andNonImageContentTypesAreRefused() {
        // Default instance blocks loopback addresses (SSRF protection)
        ProxiedImages strict = new ProxiedImages(cache, new ServerImages());
        ResponseEntity<byte[]> blocked = strict.image(url("/logo.png"), "image_41x41_m.png");
        assertThat(blocked.getHeaders().getCacheControl()).isEqualTo("no-cache");
        assertThat(fetched).hasValue(0);

        // Oversized response and text/html are refused without caching
        assertThat(proxy.image(url("/huge.png"), "image.png").getHeaders().getCacheControl()).isEqualTo("no-cache");
        assertThat(proxy.image(url("/html"), "image.png").getHeaders().getCacheControl()).isEqualTo("no-cache");
        verify(cache, never()).set(contains("huge.png"), any(), any(), any(), any());
        verify(cache, never()).set(contains("html"), any(), any(), any(), any());
    }
}
