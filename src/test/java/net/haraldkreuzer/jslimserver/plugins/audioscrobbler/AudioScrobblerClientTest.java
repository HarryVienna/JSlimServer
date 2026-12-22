package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.PlayerScrobblerSettings.QueuedTrack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The Audioscrobbler protocol 1.2.1 against a stand-in for Last.fm: handshake answers, the submission of a loved track */
class AudioScrobblerClientTest {

    private HttpServer lastFm;
    private volatile String handshakeAnswer;
    private final List<String> submissions = new CopyOnWriteArrayList<>();
    private final AudioScrobblerClient client = new AudioScrobblerClient();

    @BeforeEach
    void setUp() throws IOException {
        lastFm = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + lastFm.getAddress().getPort();
        handshakeAnswer = "OK\nsession42\n" + base + "/np\n" + base + "/submit\n";
        lastFm.createContext("/handshake", exchange -> answer(exchange, handshakeAnswer));
        lastFm.createContext("/submit", exchange -> {
            submissions.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            answer(exchange, "OK\n");
        });
        lastFm.start();
    }

    @AfterEach
    void tearDown() {
        lastFm.stop(0);
    }

    private static void answer(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private Account account() {
        return new Account("harald", Account.hashCleartextPassword("pw"),
                Optional.of("http://127.0.0.1:" + lastFm.getAddress().getPort() + "/handshake"));
    }

    @Test
    void theHandshakeAnswersAreTheStatesOfAnAccount() throws Exception {
        assertThat(client.verify(account()).get(5, TimeUnit.SECONDS).status())
                .isEqualTo(AudioScrobblerClient.HandshakeStatus.OK);
        handshakeAnswer = "BADAUTH\n";
        assertThat(client.verify(account()).get(5, TimeUnit.SECONDS).status())
                .isEqualTo(AudioScrobblerClient.HandshakeStatus.BADAUTH);
        handshakeAnswer = "FAILED Plugin bug\n";
        AudioScrobblerClient.Verification failed = client.verify(account()).get(5, TimeUnit.SECONDS);
        assertThat(failed.status()).isEqualTo(AudioScrobblerClient.HandshakeStatus.FAILED);
        assertThat(failed.detail()).isEqualTo("Plugin bug");
    }

    @Test
    void aLovedTrackIsSubmittedWithTheRatingL() throws Exception {
        QueuedTrack plain = new QueuedTrack("A", "One", Optional.of("Album"),1, 200, 1_700_000_000L, "P", false);
        QueuedTrack loved = new QueuedTrack("A", "Two", Optional.of("Album"),2, 200, 1_700_000_300L, "P", true);

        assertThat(client.submitTracks(account(), List.of(plain, loved)).get(5, TimeUnit.SECONDS)).isTrue();

        String form = URLDecoder.decode(submissions.getFirst(), StandardCharsets.UTF_8);
        assertThat(form).contains("s=session42").contains("t[0]=One").contains("r[0]=&")
                .contains("t[1]=Two").contains("r[1]=L");
    }

    /**
     * The session belongs to the whole account: the same name with a new password gets a session of its own, and
     * when the stored accounts change, the sessions of the ones that went are dropped
     */
    @Test
    void theSessionBelongsToTheAccount_notToItsName() throws Exception {
        QueuedTrack track = new QueuedTrack("A", "One", Optional.of("Album"),1, 200, 1_700_000_000L, "P", false);
        Account old = account();
        Account changed = old.withPasswordMd5(Account.hashCleartextPassword("new"));

        client.submitTracks(old, List.of(track)).get(5, TimeUnit.SECONDS);
        handshakeAnswer = handshakeAnswer.replace("session42", "session43");
        client.submitTracks(changed, List.of(track)).get(5, TimeUnit.SECONDS);
        client.submitTracks(old, List.of(track)).get(5, TimeUnit.SECONDS);
        assertThat(submissions).extracting(form -> form.substring(0, form.indexOf('&')))
                .containsExactly("s=session42", "s=session43", "s=session42");

        // the old account is no longer stored: its next submission needs a new handshake
        handshakeAnswer = handshakeAnswer.replace("session43", "session44");
        client.onSettings(new SettingsChanged.Global<>(AudioScrobblerSettings.AREA,
                AudioScrobblerSettings.DEFAULTS.withAccounts(List.of(old, changed)),
                AudioScrobblerSettings.DEFAULTS.withAccounts(List.of(changed))));
        client.submitTracks(old, List.of(track)).get(5, TimeUnit.SECONDS);
        client.submitTracks(changed, List.of(track)).get(5, TimeUnit.SECONDS);
        assertThat(submissions).extracting(form -> form.substring(0, form.indexOf('&')))
                .endsWith("s=session44", "s=session43");
    }

    /**
     * A URL that is no URL — of the account (no scheme, a space, another scheme) or in the handshake's answer — is a
     * failed handshake or submission, not an exception in the caller's thread (the player's mailbox, the action)
     */
    @Test
    void aBrokenUrlIsAFailure_notAnException() throws Exception {
        QueuedTrack track = new QueuedTrack("A", "One", Optional.of("Album"), 1, 200, 1_700_000_000L, "P", false);
        for (String apiUrl : List.of("turtle.libre.fm", "http://turtle libre.fm/", "ftp://turtle.libre.fm/")) {
            Account account = new Account("harald", Account.hashCleartextPassword("pw"), Optional.of(apiUrl));
            AudioScrobblerClient.Verification verification = client.verify(account).get(5, TimeUnit.SECONDS);
            assertThat(verification.status()).as(apiUrl).isEqualTo(AudioScrobblerClient.HandshakeStatus.FAILED);
            assertThat(verification.detail()).as(apiUrl).isEqualTo("not an http URL");
            assertThat(client.submitTracks(account, List.of(track)).get(5, TimeUnit.SECONDS)).as(apiUrl).isFalse();
        }

        handshakeAnswer = "OK\nsession42\nftp://np\nftp://submit\n";
        assertThat(client.submitTracks(account(), List.of(track)).get(5, TimeUnit.SECONDS)).isFalse();
    }
}
