package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/**
 * Resolves and opens remote sources like the LMS (as recorded against the LMS 8.3.0):
 * redirects are followed, playlist files (M3U, PLS) are read and their first entry that plays is taken
 * (Perl: Slim::Utils::Scanner::Remote, Song::getNextSong); the audio stream is opened with ICY metadata
 * (Perl: Slim::Player::Protocols::HTTP(S) new). Blocking network I/O.
 */
@Component
public class SourceResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(SourceResolver.class);

    /**
     * Perl: Slim::Utils::Misc::userAgentString — what the LMS 8.3.0 sends (some stations check it), up to its version
     * and revision; the system part as the LMS 8.3.0 on Windows sent it
     */
    private static final String USER_AGENT_PREFIX = "iTunes/4.7.1 (Windows; N; Windows 10; 8664; EN; cp1252) "
            + "SqueezeCenter, Squeezebox Server, Logitech Media Server/";

    private static final int MAX_DEPTH = 3;
    private static final int MAX_PLAYLIST_BYTES = 128 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.ALWAYS)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final String userAgent;

    public SourceResolver(ServerHost serverHost) {
        this.userAgent = USER_AGENT_PREFIX + serverHost.version() + "/" + serverHost.revision();
    }

    /**
     * Resolves redirects and playlist files (M3U, PLS) and opens the final audio stream in a single HTTP request
     * (Perl: Slim::Utils::Scanner::Remote + Protocols::HTTP new with Icy-MetaData: 1); ICY titles go to the listener
     * on the thread that reads the stream.
     *
     * @throws SourceException with a Perl string token (PROBLEM_CONNECTING, PLAYLIST_NO_ITEMS_FOUND)
     */
    public RemoteStream open(String url, Consumer<String> titleListener) throws SourceException {
        return open(url, titleListener, 0);
    }

    private RemoteStream open(String url, Consumer<String> titleListener, int depth) throws SourceException {
        if (depth > MAX_DEPTH) throw new SourceException("PROBLEM_CONNECTING", "playlists nested too deep: " + url);

        HttpResponse<InputStream> response = get(url);
        String finalUrl = response.uri().toString();
        var headers = response.headers();
        String contentType = headers.firstValue("Content-Type").orElse(null);

        if (PlaylistFormats.isPlaylist(contentType, finalUrl)) {
            List<String> entries;
            try (InputStream body = response.body()) {
                String text = new String(body.readNBytes(MAX_PLAYLIST_BYTES), StandardCharsets.UTF_8);
                entries = PlaylistFormats.entries(text, finalUrl);
            } catch (IOException e) {
                throw new SourceException("PROBLEM_CONNECTING", url + ": " + e.getMessage());
            }
            LOGGER.info("Playlist {}: {} entries", finalUrl, entries.size());

            SourceException last = new SourceException("PLAYLIST_NO_ITEMS_FOUND", "no entry in " + finalUrl);
            for (String entry : entries) {
                try {
                    return open(entry, titleListener, depth + 1);
                } catch (SourceException e) {
                    LOGGER.info("Playlist entry {} failed: {}", entry, e.getMessage());
                    last = e;
                }
            }
            throw last;
        }

        int bitrate = headers.firstValue("icy-br").map(SourceResolver::firstNumber).orElse(0);
        String name = headers.firstValue("icy-name").filter(n -> !n.isBlank()).orElse(null);
        InputStream audio = response.body();
        int metaint = headers.firstValue("icy-metaint").map(SourceResolver::firstNumber).orElse(0);
        if (metaint > 0) audio = new IcyInputStream(audio, metaint, titleListener);

        LOGGER.info("Opened {} -> {} ({}, {} kbit/s, metaint {}, {})", url, finalUrl, contentType, bitrate, metaint, name);
        return new RemoteStream(finalUrl, contentType, bitrate, name, audio);
    }

    private HttpResponse<InputStream> get(String url) throws SourceException {
        HttpRequest.Builder request;
        try {
            request = HttpRequest.newBuilder(URI.create(url)).GET().timeout(TIMEOUT)
                    .header("User-Agent", userAgent)
                    .header("Accept", "*/*")
                    .header("Cache-Control", "no-cache")
                    .header("Icy-MetaData", "1")
                    .header("Range", "bytes=0-");
        } catch (IllegalArgumentException e) {
            throw new SourceException("PROBLEM_CONNECTING", "bad URL " + url);
        }

        try {
            HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() >= 400) {
                response.body().close();
                throw new SourceException("PROBLEM_CONNECTING", url + ": HTTP " + response.statusCode());
            }
            return response;
        } catch (IOException e) {
            throw new SourceException("PROBLEM_CONNECTING", url + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SourceException("PROBLEM_CONNECTING", url + ": interrupted");
        }
    }

    private static int firstNumber(String value) {
        String digits = value.replaceAll("^\\D*(\\d+).*$", "$1");
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
