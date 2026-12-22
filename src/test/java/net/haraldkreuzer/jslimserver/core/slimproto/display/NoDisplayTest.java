package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The messages of a display without a screen (SqueezePlay): only notified, ended by their duration or the next one */
class NoDisplayTest {

    private static final DeviceProfile SQUEEZEPLAY = DeviceProfiles.of(12, 0, DisplayContexts.ID, "");

    private final NoDisplay display = new NoDisplay(DisplayContexts.of(SQUEEZEPLAY));

    private static Lines lines(String text) {
        return new Lines(text, null, "", null, Transition.CUT);
    }

    /** Perl: a new message ends the one shown — its callback runs at once, its timer does not run it again */
    @Test
    void aNewMessageEndsTheOneBefore() throws InterruptedException {
        List<String> done = new CopyOnWriteArrayList<>();
        display.showBriefly(lines("First"), Brief.of(Duration.ofMillis(200)).withDone(() -> done.add("first")));
        CountDownLatch second = new CountDownLatch(1);
        display.showBriefly(lines("Second"), Brief.of(Duration.ofMillis(50)).withDone(() -> {
            done.add("second");
            second.countDown();
        }));
        assertThat(done).containsExactly("first");

        assertThat(second.await(2, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(300);
        assertThat(done).containsExactly("first", "second");
    }

    /** A message without a callback also ends the one shown */
    @Test
    void aMessageWithoutCallbackEndsTheOneBefore() {
        List<String> done = new CopyOnWriteArrayList<>();
        display.showBriefly(lines("First"), Brief.of(Duration.ofSeconds(3)).withDone(() -> done.add("first")));
        display.showBriefly(new DisplayParts(), 1000);
        assertThat(done).containsExactly("first");
    }

    /** The message ends after its duration */
    @Test
    void aMessageEndsAfterItsDuration() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        display.showBriefly(lines("Only"), Brief.of(Duration.ofMillis(50)).withDone(done::countDown));
        assertThat(done.await(2, TimeUnit.SECONDS)).isTrue();
    }
}
