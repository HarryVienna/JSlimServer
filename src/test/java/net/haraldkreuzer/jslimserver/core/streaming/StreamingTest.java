package net.haraldkreuzer.jslimserver.core.streaming;

import com.sun.net.httpserver.HttpServer;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Resolving and reading remote sources like the LMS 8.3.0 (as recorded against it). */
class StreamingTest {

    private HttpServer server;
    private String base;
    private final List<String> userAgents = new ArrayList<>();
    private final java.util.concurrent.atomic.AtomicInteger streamHits = new java.util.concurrent.atomic.AtomicInteger();

    private static SourceResolver resolver() {
        return new SourceResolver(new ServerHost(mock(SettingsStore.class), "", 9000, Optional.empty()));
    }

    /** 16 bytes of audio, then a metadata block, twice (icy-metaint 16) */
    private static byte[] icyBody(String... titles) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String title : titles) {
            out.write("0123456789abcdef".getBytes(StandardCharsets.US_ASCII));
            byte[] meta = ("StreamTitle='" + title + "';").getBytes(StandardCharsets.UTF_8);
            int blocks = (meta.length + 15) / 16;
            out.write(blocks);
            out.write(meta);
            out.write(new byte[blocks * 16 - meta.length]);
        }
        return out.toByteArray();
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/play.mp3", ex -> {
            userAgents.add(ex.getRequestHeaders().getFirst("User-Agent"));
            ex.getResponseHeaders().add("Location", base + "/stream.mp3?token=abc");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext("/stream.mp3", ex -> {
            streamHits.incrementAndGet();
            byte[] body = icyBody("Your body is a wonderland / John Mayer", "Shine / Hugel");
            ex.getResponseHeaders().add("Content-Type", "audio/mpeg");
            ex.getResponseHeaders().add("icy-metaint", "16");
            ex.getResponseHeaders().add("icy-br", "128");
            ex.getResponseHeaders().add("icy-name", "SWR3 MP3 128");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(body); }
        });
        server.createContext("/station.m3u", ex -> {
            byte[] body = ("#EXTM3U\n" + base + "/play.mp3\n" + base + "/play.mp3\n").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "audio/x-mpegurl");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(body); }
        });
        server.createContext("/gone", ex -> {
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void redirectsAreFollowedToTheStreamInASingleRequest() throws Exception {
        try (RemoteStream stream = resolver().open(base + "/play.mp3", t -> { })) {
            assertThat(stream.url()).isEqualTo(base + "/stream.mp3?token=abc");
            assertThat(stream.contentType()).isEqualTo("audio/mpeg");
            assertThat(streamHits).hasValue(1);
            // Perl: userAgentString — "…Logitech Media Server/$::VERSION/$::REVISION" (no build information: TRUNK)
            assertThat(userAgents.getFirst()).startsWith("iTunes/4.7.1 ").endsWith("Logitech Media Server/8.3.0/TRUNK");
        }
    }

    @Test
    void anM3uPlaysItsFirstEntry() throws Exception {
        try (RemoteStream stream = resolver().open(base + "/station.m3u", t -> { })) {
            assertThat(stream.url()).isEqualTo(base + "/stream.mp3?token=abc");
            assertThat(streamHits).hasValue(1);
        }
    }

    @Test
    void aMissingStationFailsWithProblemConnecting() {
        assertThatThrownBy(() -> resolver().open(base + "/gone", t -> { }))
                .isInstanceOfSatisfying(SourceException.class, e -> assertThat(e.token()).isEqualTo("PROBLEM_CONNECTING"));
    }

    @Test
    void theOpenStreamHasTheAudioWithoutMetadataAndTellsTheTitles() throws Exception {
        SourceResolver resolver = resolver();
        List<String> titles = new ArrayList<>();
        try (RemoteStream stream = resolver.open(base + "/play.mp3", titles::add)) {
            byte[] audio = stream.audio().readAllBytes();

            assertThat(new String(audio, StandardCharsets.US_ASCII)).isEqualTo("0123456789abcdef0123456789abcdef");
            assertThat(titles).containsExactly("Your body is a wonderland / John Mayer", "Shine / Hugel");
            assertThat(stream.bitrateKbps()).isEqualTo(128);
            assertThat(stream.stationName()).isEqualTo("SWR3 MP3 128");
            assertThat(stream.format()).isEqualTo("mp3");
            assertThat(streamHits).hasValue(1);
        }
    }

    @Test
    void icyTitlesAreCleanedUpLikePerl() {
        assertThat(IcyInputStream.streamTitle("StreamTitle='a band - a song';")).isEqualTo("A Band - A Song");
        assertThat(IcyInputStream.streamTitle("StreamTitle='Line\r\nBreak';")).isEqualTo("LineBreak");
        assertThat(IcyInputStream.streamTitle("StreamTitle='Artist - text=\"Song\" song_spot=\"M\"';"))
                .isEqualTo("Artist  - Song");
        assertThat(IcyInputStream.streamTitle("StreamTitle='';")).isNull();
        assertThat(IcyInputStream.decode("Café".getBytes(StandardCharsets.ISO_8859_1))).isEqualTo("Café");
    }

    @Test
    void theSameTitleIsToldOnce() throws IOException {
        List<String> titles = new ArrayList<>();
        try (IcyInputStream in = new IcyInputStream(new ByteArrayInputStream(icyBody("Same", "Same")), 16, titles::add)) {
            in.readAllBytes();
        }
        assertThat(titles).containsExactly("Same");
    }

    @Test
    void playlistFormats() {
        assertThat(PlaylistFormats.entries("#EXTM3U\n#EXTINF:-1,BR\nhttps://a/b\n\n", "https://x/y.m3u"))
                .containsExactly("https://a/b");
        assertThat(PlaylistFormats.entries("[playlist]\nFile2=http://b\nFile1=http://a\nNumberOfEntries=2", "http://x/y.pls"))
                .containsExactly("http://a", "http://b");
        assertThat(PlaylistFormats.entries("relative.mp3", "http://x/dir/list.m3u")).containsExactly("http://x/dir/relative.mp3");
        assertThat(PlaylistFormats.isPlaylist("audio/x-mpegurl", "https://x/y")).isTrue();
        assertThat(PlaylistFormats.isPlaylist("audio/mpeg", "https://x/y.m3u")).isFalse();
        assertThat(PlaylistFormats.isPlaylist(null, "https://streams.br.de/bayern1main_2.m3u")).isTrue();
    }
}
