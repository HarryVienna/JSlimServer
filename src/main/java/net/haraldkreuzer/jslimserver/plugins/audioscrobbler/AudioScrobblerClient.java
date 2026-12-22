package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.PlayerScrobblerSettings.QueuedTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Implements the Audioscrobbler Submissions Protocol v1.2.1 (Perl: Slim::Plugin::AudioScrobbler::Plugin).
 * Uses the stored 32-char MD5 password hash directly — no API key or OAuth required.
 */
@ConditionalOnPlugin(value = AudioScrobblerPlugin.ID,
        enabledByDefault = AudioScrobblerPlugin.ENABLED_BY_DEFAULT)
@Component
public class AudioScrobblerClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(AudioScrobblerClient.class);
    private static final String DEFAULT_HANDSHAKE_URL = "http://post.audioscrobbler.com/";
    /** Official Squeezebox Server client ID and version in Audioscrobbler 1.2.1 */
    private static final String CLIENT_ID = "ss7";
    private static final String CLIENT_VERSION = "1.0";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private record HandshakeSession(String sessionId, URI nowPlayingUrl, URI submissionUrl) {}

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * The session of each account, by the whole account (name, password hash, URL): a handshake with old data that
     * ends after a change of the account cannot take the place of the new one
     */
    private final Map<Account, HandshakeSession> sessions = new ConcurrentHashMap<>();

    /** The sessions of accounts that are no longer stored (removed, or changed with a new password or URL) go */
    @EventListener
    public void onSettings(SettingsChanged.Global<AudioScrobblerSettings> change) {
        sessions.keySet().retainAll(change.after().accounts());
    }

    /** Reports Now Playing asynchronously (fire-and-forget; re-handshakes once on BADSESSION). */
    public void reportNowPlaying(Account account, QueuedTrack track) {
        if (!track.isEligible()) return;
        ensureSession(account, false).thenCompose(session -> {
            if (session == null) return CompletableFuture.completedFuture(false);
            Map<String, String> form = new LinkedHashMap<>();
            form.put("s", session.sessionId());
            form.put("a", track.artist());
            form.put("t", track.title());
            form.put("b", track.album().orElse(""));
            form.put("l", track.length());
            form.put("n", track.trackNumber() > 0 ? String.valueOf(track.trackNumber()) : "");
            form.put("m", "");

            return postForm(session.nowPlayingUrl(), form).thenCompose(body -> {
                if (body != null && body.startsWith("OK")) {
                    LOGGER.debug("Last.fm NowPlaying OK for {}: {} - {}", account.username(), track.artist(), track.title());
                    return CompletableFuture.completedFuture(true);
                }
                if (body != null && body.startsWith("BADSESSION")) {
                    LOGGER.info("Last.fm session expired for {}, re-handshaking...", account.username());
                    return ensureSession(account, true).thenCompose(newSession -> {
                        if (newSession == null) return CompletableFuture.completedFuture(false);
                        form.put("s", newSession.sessionId());
                        return postForm(newSession.nowPlayingUrl(), form)
                                .thenApply(retryBody -> retryBody != null && retryBody.startsWith("OK"));
                    });
                }
                LOGGER.warn("Last.fm NowPlaying failed for {}: {}", account.username(), body);
                return CompletableFuture.completedFuture(false);
            });
        });
    }

    /**
     * Submits a batch of scrobbled tracks (up to 50 at once per protocol spec).
     *
     * @return CompletableFuture resolving to {@code true} if Last.fm answered {@code OK}, else {@code false}
     */
    public CompletableFuture<Boolean> submitTracks(Account account, List<QueuedTrack> tracks) {
        if (tracks.isEmpty()) return CompletableFuture.completedFuture(true);
        return ensureSession(account, false).thenCompose(session -> {
            if (session == null) return CompletableFuture.completedFuture(false);
            Map<String, String> form = buildSubmissionForm(session.sessionId(), tracks);
            return postForm(session.submissionUrl(), form).thenCompose(body -> {
                if (body != null && body.startsWith("OK")) {
                    LOGGER.info("Last.fm Scrobble OK for {} ({} track(s))", account.username(), tracks.size());
                    return CompletableFuture.completedFuture(true);
                }
                if (body != null && body.startsWith("BADSESSION")) {
                    LOGGER.info("Last.fm session expired during submit for {}, re-handshaking...", account.username());
                    return ensureSession(account, true).thenCompose(newSession -> {
                        if (newSession == null) return CompletableFuture.completedFuture(false);
                        Map<String, String> retryForm = buildSubmissionForm(newSession.sessionId(), tracks);
                        return postForm(newSession.submissionUrl(), retryForm)
                                .thenApply(retryBody -> retryBody != null && retryBody.startsWith("OK"));
                    });
                }
                LOGGER.warn("Last.fm Scrobble failed for {}: {}", account.username(), body);
                return CompletableFuture.completedFuture(false);
            });
        });
    }

    private static Map<String, String> buildSubmissionForm(String sessionId, List<QueuedTrack> tracks) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("s", sessionId);
        int limit = Math.min(tracks.size(), 50);
        for (int i = 0; i < limit; i++) {
            QueuedTrack t = tracks.get(i);
            String idx = "[" + i + "]";
            form.put("a" + idx, t.artist());
            form.put("t" + idx, t.title());
            form.put("i" + idx, String.valueOf(t.startedAtEpochSeconds()));
            form.put("o" + idx, t.source());
            form.put("r" + idx, t.loved() ? "L" : "");      // Perl: r => $rating || '' (L: loved)
            form.put("l" + idx, t.length());
            form.put("b" + idx, t.album().orElse(""));
            form.put("n" + idx, t.trackNumber() > 0 ? String.valueOf(t.trackNumber()) : "");
            form.put("m" + idx, "");
        }
        return form;
    }

    /** What a handshake answered (Perl: Slim::Plugin::AudioScrobbler::Plugin handshake — the first line) */
    public enum HandshakeStatus { OK, BANNED, BADAUTH, BADTIME, FAILED }

    /**
     * The result of checking an account.
     *
     * @param detail what went wrong for FAILED (the server's reason, an HTTP status or the network error), else empty
     */
    public record Verification(HandshakeStatus status, String detail) {
    }

    private record Handshake(Verification verification, HandshakeSession session) {
    }

    /**
     * Checks an account with a handshake before it is stored (Perl: Settings.pm handler — changeAccount, the
     * handshake with the new password); a session it opens is kept.
     */
    public CompletableFuture<Verification> verify(Account account) {
        return handshake(account).thenApply(Handshake::verification);
    }

    private CompletableFuture<HandshakeSession> ensureSession(Account account, boolean forceRefresh) {
        if (!forceRefresh) {
            HandshakeSession cached = sessions.get(account);
            if (cached != null) return CompletableFuture.completedFuture(cached);
        } else {
            sessions.remove(account);
        }
        return handshake(account).thenApply(Handshake::session);
    }

    private CompletableFuture<Handshake> handshake(Account account) {
        long timestamp = System.currentTimeMillis() / 1000L;
        String auth = Account.md5Hex(account.passwordMd5() + timestamp);
        String baseUrl = account.apiUrl().filter(u -> !u.isBlank()).orElse(DEFAULT_HANDSHAKE_URL);
        String separator = baseUrl.contains("?") ? "&" : "?";
        String url = baseUrl + separator
                + "hs=true&p=1.2.1"
                + "&c=" + CLIENT_ID
                + "&v=" + CLIENT_VERSION
                + "&u=" + URLEncoder.encode(account.username(), StandardCharsets.UTF_8)
                + "&t=" + timestamp
                + "&a=" + auth;

        return send(() -> HttpRequest.newBuilder(URI.create(url))
                        .timeout(REQUEST_TIMEOUT)
                        .header("User-Agent", "JSlimServer/1.0")
                        .GET()
                        .build())
                .thenApply(res -> {
                    if (res.statusCode() != 200) {
                        LOGGER.warn("Last.fm handshake HTTP {} for {}", res.statusCode(), account.username());
                        return failed("HTTP " + res.statusCode());
                    }
                    String[] lines = res.body().split("\\R");
                    String first = lines.length > 0 ? lines[0].trim() : "";
                    if (lines.length >= 4 && "OK".equals(first)) {
                        HandshakeSession s = new HandshakeSession(
                                lines[1].trim(),
                                URI.create(lines[2].trim()),
                                URI.create(lines[3].trim())
                        );
                        sessions.put(account, s);
                        LOGGER.info("Last.fm handshake succeeded for {}", account.username());
                        return new Handshake(new Verification(HandshakeStatus.OK, ""), s);
                    }
                    LOGGER.warn("Last.fm handshake rejected for {}: {}", account.username(), first);
                    return switch (first) {
                        case "BANNED" -> new Handshake(new Verification(HandshakeStatus.BANNED, ""), null);
                        case "BADAUTH" -> new Handshake(new Verification(HandshakeStatus.BADAUTH, ""), null);
                        case "BADTIME" -> new Handshake(new Verification(HandshakeStatus.BADTIME, ""), null);
                        // Perl: FAILED <reason>
                        default -> failed(first.startsWith("FAILED") ? first.substring("FAILED".length()).trim() : first);
                    };
                })
                .exceptionally(ex -> {
                    String reason = reason(ex);
                    LOGGER.warn("Last.fm handshake failed for {}: {}", account.username(), reason);
                    return failed(reason);
                });
    }

    private static Handshake failed(String detail) {
        return new Handshake(new Verification(HandshakeStatus.FAILED, detail), null);
    }

    private CompletableFuture<String> postForm(URI uri, Map<String, String> form) {
        String encoded = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));

        return send(() -> HttpRequest.newBuilder(uri)
                        .timeout(REQUEST_TIMEOUT)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("User-Agent", "JSlimServer/1.0")
                        .POST(HttpRequest.BodyPublishers.ofString(encoded))
                        .build())
                .thenApply(HttpResponse::body)
                .exceptionally(ex -> {
                    LOGGER.warn("Last.fm POST error ({}): {}", uri, reason(ex));
                    return null;
                });
    }

    /**
     * Sends the request; a URL that cannot be one (no scheme, a space, not http: of the account or of a handshake's
     * answer) fails the answer like a network error instead of throwing on the caller's thread. The reason does not
     * repeat the URL: the one of a handshake carries the authentication.
     */
    private CompletableFuture<HttpResponse<String>> send(Supplier<HttpRequest> request) {
        try {
            return httpClient.sendAsync(request.get(), HttpResponse.BodyHandlers.ofString());
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("not an http URL"));
        }
    }

    /** what went wrong, without the wrapper of the future */
    private static String reason(Throwable failure) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause()
                : failure;
        return String.valueOf(cause.getMessage());
    }
}
