package net.haraldkreuzer.jslimserver.web.controller;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The files under /html/ and /plugins/ (Perl: Slim::Web::HTTP, Slim::Web::Graphics artworkRequest) */
class WebFilesControllerTest {

    private final WebFilesController controller = new WebFilesController(new ServerImages());

    private static BufferedImage image(ResponseEntity<Resource> response) throws IOException {
        try (InputStream in = response.getBody().getInputStream()) {
            return ImageIO.read(in);
        }
    }

    @Test
    void anIconInItsOwnSize() throws IOException {
        ResponseEntity<Resource> response = controller.html("/images/artists.png");
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(image(response).getWidth()).isEqualTo(512);
    }

    @Test
    void anIconInTheSizeThePlayerAsks_transparentAsAPng() throws IOException {
        // the radio asks html/images/artists_41x41_m.png (capture); the LMS answers a 41x41 png with alpha
        ResponseEntity<Resource> response = controller.html("/images/artists_41x41_m.png");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        BufferedImage image = image(response);
        assertThat(image.getWidth()).isEqualTo(41);
        assertThat(image.getHeight()).isEqualTo(41);
        assertThat(image.getColorModel().hasAlpha()).isTrue();

        // without a mode, with p, and an icon of a plugin
        assertThat(image(controller.html("/images/radio_41x41.png")).getWidth()).isEqualTo(41);
        assertThat(image(controller.html("/images/radio_50x50_p.png")).getHeight()).isEqualTo(50);
        assertThat(image(controller.plugins("/RadioBrowser/html/images/radio_41x41_m.png")).getWidth()).isEqualTo(41);
    }

    @Test
    void notLargerThanTheOriginal() throws IOException {
        // Perl: GDResizer — requested size is larger than original - don't upscale
        assertThat(image(controller.html("/images/albums_1000x1000_m.png")).getWidth()).isEqualTo(512);
    }

    @Test
    void whatIsNotThereOrOutsideIsNotFound() {
        assertThat(controller.html("/nothing.png").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.html("/images/nothing_41x41_m.png").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // the LMS: no jpg of a png
        assertThat(controller.html("/images/radio_41x41_m.jpg").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.html("/../application.yml").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.html("/").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.plugins("/../web/html/images/radio.png").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    /** Guard for A22: every icon path in the server's code is a file the players can fetch */
    @Test
    void everyIconTheServerSendsIsThere() throws IOException {
        Pattern icon = Pattern.compile("\"/?((?:html|plugins/\\w+/html)/images/[\\w.-]+\\.png)\"");
        Set<String> paths = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = icon.matcher(Files.readString(file));
                while (m.find()) paths.add(m.group(1));
            }
        }
        assertThat(paths).contains("html/images/radio.png", "html/images/sounds.png", "html/images/digitalinput.png");
        assertThat(paths).allSatisfy(path ->
                assertThat(new ClassPathResource(ServerImages.ROOT + path).isReadable()).as(path).isTrue());
    }
}
