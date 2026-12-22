package net.haraldkreuzer.jslimserver.web;

import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpHeaders;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Header names on the wire in LMS case (Squeezer needs "Transfer-Encoding: chunked"). */
class HttpBoundaryConfigTest {

    @Test
    void nettyLowerCaseNamesBecomeTrainCase() {
        HttpHeaders headers = new DefaultHttpHeaders();
        headers.add(HttpHeaderNames.TRANSFER_ENCODING, HttpHeaderValues.CHUNKED);
        headers.add("Content-Type", "application/json");
        headers.add("X-Time-To-Serve", "0.01");
        headers.add(HttpHeaderNames.CONTENT_LENGTH, "12");

        HttpBoundaryConfig.LmsHeaderCase.canonicalize(headers);

        assertEquals(List.of("Transfer-Encoding", "Content-Type", "X-Time-To-Serve", "Content-Length"),
                headers.entries().stream().map(Map.Entry::getKey).toList());
        assertEquals("chunked", headers.get("transfer-encoding"));
    }

    @Test
    void trainCase() {
        assertEquals("Transfer-Encoding", HttpBoundaryConfig.LmsHeaderCase.trainCase("transfer-encoding"));
        assertEquals("Connection", HttpBoundaryConfig.LmsHeaderCase.trainCase("connection"));
    }

    /**
     * A client that goes away cancels its subscription: the blocking work runs on to its end and is not interrupted
     * (an interrupt during a read of H2 closed the database for everyone)
     */
    @Test
    void aCancelledRequest_doesNotInterruptItsWork() throws InterruptedException {
        HttpBoundaryConfig config = new HttpBoundaryConfig();
        Scheduler scheduler = config.blockingScheduler();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        try {
            Disposable request = Mono.just("titles 0 10 search:so")
                    .publishOn(scheduler)
                    .map(query -> {
                        started.countDown();
                        long end = System.nanoTime() + Duration.ofMillis(300).toNanos();
                        while (System.nanoTime() < end) {
                            if (Thread.currentThread().isInterrupted()) interrupted.set(true);
                            Thread.onSpinWait();
                        }
                        finished.countDown();
                        return query;
                    })
                    .subscribe();
            assertTrue(started.await(5, TimeUnit.SECONDS));

            request.dispose();

            assertTrue(finished.await(5, TimeUnit.SECONDS));
            assertFalse(interrupted.get());
        } finally {
            scheduler.dispose();
            config.closeBlockingThreads();
        }
    }
}
