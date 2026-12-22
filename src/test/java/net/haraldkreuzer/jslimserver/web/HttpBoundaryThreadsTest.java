package net.haraldkreuzer.jslimserver.web;

import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.streaming.CurrentStreams;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * Where the HTTP handlers run: blocking work never on the Netty event loop (reactor-http-nio-*), but on the
 * virtual threads http-blocking-* — a synchronous controller (ArtworkController) and the blocking start of a Mono
 * controller (StreamController.streamAudio). A request whose client goes away is never interrupted.
 * The thread is seen through the first bean each handler calls.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:httpboundarythreadstest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class HttpBoundaryThreadsTest {

    @LocalServerPort
    int port;

    @MockitoSpyBean
    ArtworkCacheService artworkCache;

    @MockitoSpyBean
    CurrentStreams currentStreams;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void resetSpies() {
        reset(artworkCache, currentStreams);
    }

    @Test
    void synchronousControllerRunsOnBlockingThread() throws Exception {
        AtomicReference<String> thread = new AtomicReference<>();
        doAnswer(call -> {
            thread.set(Thread.currentThread().getName());
            return call.callRealMethod();
        }).when(artworkCache).get(any());

        int status = get("/music/unknown/cover_100x100.jpg");

        assertThat(status).isEqualTo(200);                  // the generic cover (Perl: no cover available)
        assertThat(thread.get()).startsWith("http-blocking-");
    }

    @Test
    void blockingStartOfStreamRunsOnBlockingThread() throws Exception {
        AtomicReference<String> thread = new AtomicReference<>();
        doAnswer(call -> {
            thread.set(Thread.currentThread().getName());
            return call.callRealMethod();
        }).when(currentStreams).get(any());

        int status = get("/stream?player=00:04:20:00:00:01");

        assertThat(status).isEqualTo(404);
        assertThat(thread.get()).startsWith("http-blocking-");
    }

    /** An interrupt while H2 reads closes the database for everyone; a client going away must not cause one */
    @Test
    void requestOfVanishedClientIsNotInterrupted() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        doAnswer(call -> {
            entered.countDown();
            try {
                release.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted.set(true);
            } finally {
                done.countDown();
            }
            return call.callRealMethod();
        }).when(artworkCache).get(any());

        try (Socket socket = new Socket("localhost", port)) {
            OutputStream out = socket.getOutputStream();
            out.write("GET /music/unknown/cover HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        }   // the client goes away while the handler works

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted).isFalse();
    }

    private int get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
