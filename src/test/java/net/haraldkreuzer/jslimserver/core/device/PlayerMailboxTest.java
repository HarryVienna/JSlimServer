package net.haraldkreuzer.jslimserver.core.device;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayerMailboxTest {

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerMailbox mailbox = mailboxes.of(PlayerId.of("00:04:20:2b:05:91"));

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    @Test
    void sameIdSameMailbox() {
        assertThat(mailboxes.of(PlayerId.of("00:04:20:2b:05:91"))).isSameAs(mailbox);
        assertThat(mailboxes.of(PlayerId.of("00:04:20:00:00:01"))).isNotSameAs(mailbox);
    }

    @Test
    void everySpellingOfTheMacIsOneMailbox() {
        assertThat(mailboxes.of(PlayerId.of("00:04:20:2B:05:91"))).isSameAs(mailbox);
        assertThat(mailboxes.of(PlayerId.of("00-04-20-2B-05-91"))).isSameAs(mailbox);
    }

    @Test
    void tasksRunOneAfterTheOtherInPostOrder() throws Exception {
        List<Integer> order = Collections.synchronizedList(new ArrayList<>());
        List<String> threads = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 100; i++) {
            int n = i;
            mailbox.post(() -> {
                order.add(n);
                threads.add(Thread.currentThread().getName());
            });
        }
        mailbox.run(() -> { });   // waits for everything posted before

        assertThat(order).containsExactlyElementsOf(IntStream.range(0, 100).boxed().toList());
        assertThat(threads).containsOnly("player-00:04:20:2b:05:91");
    }

    @Test
    void neverTwoTasksAtOnce() throws Exception {
        AtomicBoolean inside = new AtomicBoolean();
        AtomicBoolean overlap = new AtomicBoolean();
        try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 200; i++) {
                callers.submit(() -> mailbox.run(() -> {
                    if (!inside.compareAndSet(false, true)) overlap.set(true);
                    Thread.onSpinWait();
                    inside.set(false);
                }));
            }
        }
        assertThat(overlap).isFalse();
    }

    @Test
    void callReturnsTheResultAndKnowsItsMailbox() {
        assertThat(mailbox.isCurrent()).isFalse();
        assertThat(mailbox.call(() -> mailbox.isCurrent())).isTrue();
        assertThat(mailbox.call(() -> 42)).isEqualTo(42);
    }

    @Test
    void callFromInsideTheMailboxRunsDirectly() {
        // without reentrance the inner call would wait for the outer task: deadlock, then timeout
        String result = mailbox.call(() -> mailbox.call(() -> "inner"));
        assertThat(result).isEqualTo("inner");
    }

    @Test
    void postFromInsideTheMailboxIsQueued() {
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        mailbox.run(() -> {
            mailbox.post(() -> order.add("posted"));
            order.add("outer");
        });
        mailbox.run(() -> { });
        assertThat(order).containsExactly("outer", "posted");
    }

    @Test
    void failedTaskDoesNotStopTheMailbox() {
        mailbox.post(() -> { throw new IllegalStateException("boom"); });
        assertThat(mailbox.call(() -> "still alive")).isEqualTo("still alive");
    }

    @Test
    void exceptionsReachTheCaller() {
        assertThatThrownBy(() -> mailbox.run(() -> { throw new IllegalArgumentException("bad"); }))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("bad");
        assertThatThrownBy(() -> mailbox.call(() -> { throw new IOException("io"); }))
                .isInstanceOf(CompletionException.class).hasCauseInstanceOf(IOException.class);
        assertThat(mailbox.call(() -> "still alive")).isEqualTo("still alive");
    }

    /** A mailbox of its own whose calls wait half a second (the server's wait 30 s) */
    @Test
    void callTimesOutWhenTheMailboxIsBusy() throws Exception {
        ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor();
        PlayerMailbox busy = new PlayerMailbox(PlayerId.of("00:04:20:00:00:09"), timers, Duration.ofMillis(500));
        try {
            CountDownLatch release = new CountDownLatch(1);
            busy.post(() -> await(release));

            assertThatThrownBy(() -> busy.call(() -> "late")).isInstanceOf(PlayerMailboxTimeoutException.class);

            release.countDown();
            assertThat(busy.call(() -> "free again")).isEqualTo("free again");
        } finally {
            busy.close();
            timers.shutdownNow();
        }
    }

    @Test
    void timerFiresIntoTheMailbox() throws Exception {
        CompletableFuture<Boolean> ranInside = new CompletableFuture<>();
        mailbox.schedule(() -> ranInside.complete(mailbox.isCurrent()), Duration.ofMillis(20));
        assertThat(ranInside.get(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void cancelledTimerDoesNotRunEvenIfAlreadyFired() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean ran = new AtomicBoolean();
        mailbox.post(() -> await(release));                   // keep the mailbox busy
        ScheduledFuture<?> timer = mailbox.schedule(() -> ran.set(true), Duration.ZERO);

        Thread.sleep(100);                                     // the timer fires and waits in the mailbox
        assertThat(timer.cancel(false)).isTrue();
        release.countDown();
        mailbox.run(() -> { });

        assertThat(ran).isFalse();
        assertThat(timer.isCancelled()).isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
