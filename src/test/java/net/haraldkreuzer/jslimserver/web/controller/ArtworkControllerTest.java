package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.library.artwork.Artwork;
import net.haraldkreuzer.jslimserver.core.library.entity.ArtworkCache;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.player.CurrentImage;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.web.ImageSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The covers of the library (Perl: Slim::Web::Graphics artworkRequest). The expected formats and sizes are those the
 * LMS 8.3.0 answered for the same specs (measured).
 */
class ArtworkControllerTest {

    private static final String COVER_ID = "0123abcd";

    @TempDir
    Path folder;

    private final TrackRepository tracks = mock(TrackRepository.class);
    private final ArtworkCacheService cache = mock(ArtworkCacheService.class);
    private final Map<String, ArtworkCache> kept = new HashMap<>();
    private final ProxiedImages proxiedImages = mock(ProxiedImages.class);
    private final PlayerQueries playerQueries = mock(PlayerQueries.class);
    private final ServerImages serverImages = new ServerImages();
    private final ArtworkController controller = new ArtworkController(
            new Artwork(tracks), cache, serverImages,
            proxiedImages, playerQueries);

    @BeforeEach
    void cacheInMemory() {
        when(cache.get(anyString())).thenAnswer(call -> Optional.ofNullable(kept.get(call.<String>getArgument(0))));
        doAnswer(call -> kept.put(call.getArgument(0), new ArtworkCache(1L, call.getArgument(1), null,
                call.getArgument(3), call.getArgument(4)))).when(cache).set(anyString(), anyString(), any(), any(), any());
    }

    /** A track of the folder whose cover the scanner chose (tracks.cover = the path of the image file) */
    private void track(Path cover) throws IOException {
        Path audio = Files.createFile(folder.resolve("01.flac"));
        Track track = new Track();
        track.setId(1L);
        track.setUrl(audio.toUri().toString());
        track.setCover(cover.toString());
        track.setCoverid(COVER_ID);
        when(tracks.findFirstByCoverid(COVER_ID)).thenReturn(Optional.of(track));
    }

    private Path image(String name, int width, int height, Color color, String format) throws IOException {
        BufferedImage image = new BufferedImage(width, height,
                format.equals("png") ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) for (int y = 0; y < height; y++) image.setRGB(x, y, color.getRGB());
        Path file = folder.resolve(name);
        ImageIO.write(image, format, file.toFile());
        return file;
    }

    private ResponseEntity<byte[]> get(String coverId, String suffix) {
        return suffix.isEmpty() ? controller.cover(coverId, null, null) : controller.cover(coverId, suffix, null, null);
    }

    private static BufferedImage read(ResponseEntity<byte[]> answer) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(answer.getBody()));
    }

    private static String type(ResponseEntity<byte[]> answer) {
        return answer.getHeaders().getContentType().toString();
    }

    @Test
    void theImageTheScannerChose_notASearchInTheFolder() throws IOException {
        // Z1: the old controller took front.jpg (its own list of names); the scanner chose the other image
        image("front.jpg", 10, 10, Color.RED, "jpg");
        track(image("a.png", 20, 30, Color.BLUE, "png"));

        ResponseEntity<byte[]> answer = get(COVER_ID, "");

        assertThat(type(answer)).isEqualTo("image/png");
        assertThat(read(answer).getWidth()).isEqualTo(20);
        assertThat(read(answer).getHeight()).isEqualTo(30);
    }

    @Test
    void theOriginalAsItIs_notKept() throws IOException {
        Path cover = image("cover.jpg", 300, 200, Color.GREEN, "jpg");
        track(cover);

        ResponseEntity<byte[]> answer = get(COVER_ID, ".jpg");

        assertThat(answer.getBody()).isEqualTo(Files.readAllBytes(cover));
        assertThat(type(answer)).isEqualTo("image/jpeg");
        assertThat(answer.getHeaders().getCacheControl()).isEqualTo("max-age=86400");    // Perl: pre-cached file
        verify(cache, never()).set(anyString(), anyString(), any(), any(), any());
    }

    @Test
    void xModeAndExtension_likeTheLms() throws IOException {
        track(image("cover.jpg", 300, 200, Color.GREEN, "jpg"));

        // X: the other side from the aspect, truncated; a jpg in mode m with another aspect becomes png (bug 17140)
        ResponseEntity<byte[]> x = get(COVER_ID, "_100xX.jpg");
        assertThat(type(x)).isEqualTo("image/png");
        assertThat(read(x).getWidth()).isEqualTo(100);
        assertThat(read(x).getHeight()).isEqualTo(66);
        assertThat(read(get(COVER_ID, "_Xx100.png")).getWidth()).isEqualTo(150);

        // m: fitted into the box, the rest transparent
        BufferedImage box = read(get(COVER_ID, "_100x100_m.jpg"));
        assertThat(box.getWidth()).isEqualTo(100);
        assertThat(box.getHeight()).isEqualTo(100);
        assertThat(box.getRGB(50, 0) >>> 24).isZero();
        assertThat(box.getRGB(50, 50) >>> 24).isEqualTo(255);

        // o: by the width only, never larger than the original; a jpg stays a jpg
        ResponseEntity<byte[]> o = get(COVER_ID, "_600x600_o.jpg");
        assertThat(type(o)).isEqualTo("image/jpeg");
        assertThat(read(o).getWidth()).isEqualTo(300);
        assertThat(read(o).getHeight()).isEqualTo(200);

        // the same aspect: a jpg stays a jpg
        ResponseEntity<byte[]> same = get(COVER_ID, "_150x100.jpg");
        assertThat(type(same)).isEqualTo("image/jpeg");
        assertThat(read(same).getWidth()).isEqualTo(150);
    }

    @Test
    void aPngKeepsItsTransparency() throws IOException {
        Path cover = folder.resolve("cover.png");
        BufferedImage half = new BufferedImage(100, 100, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 100; x++) for (int y = 0; y < 50; y++) half.setRGB(x, y, Color.YELLOW.getRGB());
        ImageIO.write(half, "png", cover.toFile());
        track(cover);

        ResponseEntity<byte[]> answer = get(COVER_ID, "_41x41_m.png");

        assertThat(type(answer)).isEqualTo("image/png");
        BufferedImage image = read(answer);
        assertThat(image.getWidth()).isEqualTo(41);
        assertThat(image.getRGB(20, 5) >>> 24).isEqualTo(255);
        assertThat(image.getRGB(20, 35) >>> 24).isZero();         // not black: transparent as in the original
    }

    @Test
    void aRenderedSizeIsKeptAndServedFromTheCache() throws IOException {
        track(image("cover.jpg", 300, 300, Color.GREEN, "jpg"));

        ResponseEntity<byte[]> first = get(COVER_ID, "_41x41_m.png");
        ResponseEntity<byte[]> second = get(COVER_ID, "_41x41_m.png");

        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(second.getHeaders().getCacheControl()).isEqualTo("max-age=31536000");
        verify(cache, times(1)).set(anyString(), anyString(), any(), any(), any());
        verify(tracks, times(1)).findFirstByCoverid(COVER_ID);
    }

    @Test
    void withoutImageTheGenericOneInTheSizeAsked_notKept() throws IOException {
        ResponseEntity<byte[]> unknown = get("deadbeef", "_41x41_m.jpg");
        assertThat(unknown.getStatusCode().value()).isEqualTo(200);
        assertThat(type(unknown)).isEqualTo("image/png");                          // Perl: our default artwork is png
        assertThat(unknown.getHeaders().getCacheControl()).isEqualTo("no-cache");
        assertThat(read(unknown).getWidth()).isEqualTo(41);
        assertThat(unknown.getBody())
                .isEqualTo(serverImages.generic("cover", ImageSpec.parse("cover_41x41_m.png")).orElseThrow().data());

        // a remote entry (Line-In, a stream): the radio
        assertThat(get("-3", "_41x41_m.png").getBody())
                .isEqualTo(serverImages.generic("radio", ImageSpec.parse("cover_41x41_m.png")).orElseThrow().data());
        // without spec the image in its own size, also never kept by the client
        ResponseEntity<byte[]> plain = get("not-a-cover-id", "");
        assertThat(read(plain).getWidth()).isEqualTo(512);
        assertThat(plain.getHeaders().getCacheControl()).isEqualTo("no-cache");
        verify(cache, never()).set(anyString(), anyString(), any(), any(), any());
    }

    @Test
    void theCurrentImageOfAPlayer_neverKeptByTheClient() throws IOException {
        track(image("cover.jpg", 300, 300, Color.GREEN, "jpg"));
        String mac = "00:04:20:2b:05:91";
        PlayerId player = PlayerId.of(mac);

        when(playerQueries.currentImage(player)).thenReturn(new CurrentImage.Cover(COVER_ID));
        ResponseEntity<byte[]> album = controller.cover("current", "_41x41_m.png", mac, null);
        assertThat(read(album).getWidth()).isEqualTo(41);
        assertThat(album.getHeaders().getCacheControl()).isEqualTo("no-cache");

        // the player from the cookie of the web pages when the request names none
        when(playerQueries.currentImage(player)).thenReturn(new CurrentImage.None(true));
        ResponseEntity<byte[]> radio = controller.cover("current", ".jpg", null, "00%3A04%3A20%3A2b%3A05%3A91");
        assertThat(radio.getBody()).isEqualTo(serverImages.generic("radio", ImageSpec.parse("cover.png")).orElseThrow().data());

        // the handler's image: one of the server's files resized, an external one through the proxy
        when(playerQueries.currentImage(player)).thenReturn(new CurrentImage.Remote("html/images/radio.png"));
        ResponseEntity<byte[]> icon = controller.cover("current", "_41x41_m.png", mac, null);
        assertThat(read(icon).getWidth()).isEqualTo(41);
        assertThat(icon.getHeaders().getCacheControl()).isEqualTo("no-cache");

        when(playerQueries.currentImage(player)).thenReturn(new CurrentImage.Remote("https://x.org/logo.png"));
        when(proxiedImages.image("https://x.org/logo.png", "cover_41x41_m.png"))
                .thenReturn(ImageResponses.image(new byte[] {1}, "image/png", ImageResponses.ONE_YEAR));
        ResponseEntity<byte[]> logo = controller.cover("current", "_41x41_m.png", mac, null);
        assertThat(logo.getBody()).containsExactly(1);
        assertThat(logo.getHeaders().getCacheControl()).isEqualTo("no-cache");
    }

    /** The boundary of the player's id: none named is any player; a name that is no player id has no image */
    @Test
    void theCurrentImageWithoutAPlayerOrWithANameThatIsNoPlayerId() {
        when(playerQueries.currentImageOfAnyPlayer()).thenReturn(new CurrentImage.None(true));
        ResponseEntity<byte[]> any = controller.cover("current", ".jpg", null, null);
        assertThat(any.getBody()).isEqualTo(serverImages.generic("radio", ImageSpec.parse("cover.png")).orElseThrow().data());

        ResponseEntity<byte[]> noId = controller.cover("current", ".jpg", "not a mac", null);
        assertThat(noId.getBody()).isEqualTo(serverImages.generic("cover", ImageSpec.parse("cover.png")).orElseThrow().data());
        verify(playerQueries, never()).currentImage(any(PlayerId.class));
    }
}
