package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMessages.Show;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * A message of a client on the display of a player (Perl: Slim::Control::Commands showCommand, displayCommand): the
 * fonts, the defaults and leaving the screensaver.
 */
class DisplayMessagesTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final DisplayActivity activity = mock(DisplayActivity.class);
    private final DisplayMessages messages = new DisplayMessages(activity);
    private final Display display = mock(Display.class);
    // a Squeezebox 2: maxBrightness 4
    private final Player player = new Players().connect(ID, TestDevice.silent(), DeviceProfiles.of(4, 137, ID, ""),
            "137");

    DisplayMessagesTest() {
        TestDisplays.attach(player, display);
    }

    private static Show show(String line1, String line2) {
        return new Show(Optional.ofNullable(line1), Optional.ofNullable(line2), false, false, Optional.empty(),
                Optional.empty(), false);
    }

    /** Perl: the defaults — 3 s, maxBrightness, blocking, running to the end; done when the message ends */
    @Test
    void show_twoLinesInTheStandardFont_doneWhenTheMessageEnds() {
        AtomicBoolean done = new AtomicBoolean();
        assertThat(messages.show(player, show("Hallo", "Welt"), () -> done.set(true))).isTrue();
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());

        assertThat(lines.getValue().line0).isEqualTo("Hallo");
        assertThat(lines.getValue().line1).isEqualTo("Welt");
        assertThat(lines.getValue().fonts).containsEntry("graphic-320x32", new ScreenFonts.Family("standard"));
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(3));
        assertThat(brief.getValue().blockUpdate()).isTrue();
        assertThat(brief.getValue().scrollToEnd()).isTrue();
        assertThat(brief.getValue().brightness()).isEqualTo(4);
        assertThat(brief.getValue().screen2()).isFalse();

        assertThat(done).isFalse();
        brief.getValue().done().run();
        assertThat(done).isTrue();
    }

    @Test
    void show_centeredHugeOnScreen2_withItsDurationAndBrightness() {
        messages.show(player, new Show(Optional.empty(), Optional.of("Groß"), true, true,
                Optional.of(Duration.ofMillis(1500)), Optional.of(1), true), () -> { });
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());

        assertThat(lines.getValue().center1).isEqualTo("Groß");
        assertThat(lines.getValue().line1).isNull();
        assertThat(lines.getValue().fonts).containsEntry("graphic-160x32", new ScreenFonts.Family("full_n"));
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofMillis(1500));
        assertThat(brief.getValue().brightness()).isEqualTo(1);
        assertThat(brief.getValue().screen2()).isTrue();
    }

    /** Perl: get out of the screensaver if one is active — before the message */
    @Test
    void show_leavesTheScreensaverFirst() {
        messages.show(player, show("Hallo", null), () -> { });
        InOrder order = inOrder(activity, display);
        order.verify(activity).leaveForMessage(player);
        order.verify(display).showBriefly(any(Lines.class), any(Brief.class));
    }

    @Test
    void show_withoutADisplay_nothing() {
        Player without = new Players().connect(PlayerId.of("00:04:20:05:00:02"), TestDevice.silent(),
                DeviceProfiles.of(4, 137, ID, ""), "137");
        assertThat(messages.show(without, show("Hallo", null), () -> { })).isFalse();
        verify(activity, never()).leaveForMessage(any());
    }

    @Test
    void show_needsALine() {
        assertThatThrownBy(() -> show(null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Perl: displayCommand — the lines briefly for the duration, waking the display first */
    @Test
    void display_wakesAndShowsTheLines() {
        messages.display(player, "Hallo", "Welt", Optional.of(Duration.ofSeconds(2)));
        InOrder order = inOrder(activity, display);
        order.verify(activity).wakeup(player);
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        order.verify(display).showBriefly(parts.capture(), eq(2000));
        assertThat(parts.getValue().line).containsExactly("Hallo", "Welt");
    }

    /** Perl: a second unless a duration is given — also for 0 */
    @Test
    void display_aSecondWithoutDuration_orWithZero() {
        messages.display(player, "Hallo", null, Optional.empty());
        messages.display(player, "Hallo", null, Optional.of(Duration.ZERO));
        verify(display, times(2)).showBriefly(any(DisplayParts.class), eq(1000));
    }
}
