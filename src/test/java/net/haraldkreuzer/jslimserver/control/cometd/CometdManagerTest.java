package net.haraldkreuzer.jslimserver.control.cometd;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The streaming connection of a Cometd client: every event reaches it once, in a chunk of its own sink */
class CometdManagerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CLIENT = "c1";

    private final CometdManager manager = new CometdManager();

    @AfterEach
    void stop() {
        manager.shutdown();
    }

    private static ObjectNode event(int n) {
        return MAPPER.createObjectNode().put("n", n);
    }

    /** the numbers of the events in the chunks a sink got */
    private static List<Integer> numbers(List<byte[]> chunks) {
        List<Integer> numbers = new ArrayList<>();
        for (byte[] chunk : chunks) for (JsonNode event : MAPPER.readTree(chunk)) numbers.add(event.get("n").asInt());
        return numbers;
    }

    private static List<byte[]> collected(Sinks.Many<byte[]> sink) {
        List<byte[]> chunks = new CopyOnWriteArrayList<>();
        sink.asFlux().subscribe(chunks::add);
        return chunks;
    }

    /** pushes of many threads at once (status pushes, mailboxes): none is lost */
    @Test
    void pushesAtTheSameTimeAreAllDelivered() throws Exception {
        manager.addClient(CLIENT);
        Sinks.Many<byte[]> sink = Sinks.many().unicast().onBackpressureBuffer();
        List<byte[]> chunks = collected(sink);
        manager.registerStreamingSink(CLIENT, sink);

        int threads = 16;
        int each = 200;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pushers = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                int base = t * each;
                pushers.submit(() -> {
                    start.await();
                    for (int i = 0; i < each; i++) manager.queueEvents(CLIENT, List.of(event(base + i)));
                    return null;
                });
            }
            start.countDown();
        }

        assertThat(numbers(chunks)).hasSize(threads * each).doesNotHaveDuplicates();
    }

    /** a sink that ended (its connection went, a new one comes): the events wait for the next connection */
    @Test
    void eventsForAnEndedSinkWaitForTheNextOne() {
        manager.addClient(CLIENT);
        Sinks.Many<byte[]> old = Sinks.many().unicast().onBackpressureBuffer();
        collected(old);
        manager.registerStreamingSink(CLIENT, old);
        old.tryEmitComplete();

        manager.queueEvents(CLIENT, List.of(event(1), event(2)));

        Sinks.Many<byte[]> next = Sinks.many().unicast().onBackpressureBuffer();
        List<byte[]> chunks = collected(next);
        manager.registerStreamingSink(CLIENT, next);
        assertThat(numbers(chunks)).containsExactly(1, 2);
    }

    /** an event arriving between prepareConnect and awaitLongPoll wakes the long-poll immediately */
    @Test
    void eventArrivingBetweenPrepareAndAwaitWakesLongPollImmediately() {
        manager.addClient(CLIENT);
        ObjectNode connectResp = MAPPER.createObjectNode().put("channel", "/meta/connect");
        ObjectNode metaSubResp = MAPPER.createObjectNode().put("channel", "/meta/subscribe");

        long version = manager.prepareConnect(CLIENT, connectResp, List.of(metaSubResp));
        assertThat(version).isGreaterThanOrEqualTo(0);

        // event arrives before awaitLongPoll registers its listener
        manager.queueEvents(CLIENT, List.of(event(42)));

        AtomicInteger woken = new AtomicInteger();
        manager.awaitLongPoll(CLIENT, version, Duration.ofSeconds(60), woken::incrementAndGet);

        assertThat(woken.get()).isEqualTo(1);
        assertThat(manager.removeFirstEvent(CLIENT)).isEqualTo(connectResp);
        assertThat(manager.drainPendingEvents(CLIENT)).containsExactly(metaSubResp, event(42));
    }

    /** queueing events for a removed client is ignored and leaves no state behind */
    @Test
    void queueEventsAfterRemoveClientLeavesNoState() {
        manager.addClient(CLIENT);
        manager.removeClient(CLIENT);

        manager.queueEvents(CLIENT, List.of(event(1), event(2)));

        assertThat(manager.isValidClientId(CLIENT)).isFalse();
        assertThat(manager.hasPendingEvents(CLIENT)).isFalse();
        assertThat(manager.drainPendingEvents(CLIENT)).isEmpty();
    }
}
