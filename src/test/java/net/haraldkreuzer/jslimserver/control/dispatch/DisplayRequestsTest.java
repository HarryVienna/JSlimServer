package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMessages;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMessages.Show;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The LMS commands show and display (Perl: Slim::Control::Commands showCommand, displayCommand): their parameters and
 * their answer. What the display shows is the core's (DisplayMessagesTest).
 */
class DisplayRequestsTest {

    private final DisplayMessages messages = mock(DisplayMessages.class);
    private final DisplayRequests requests = new DisplayRequests(messages);
    private final Player player = mock(Player.class);

    private static Request request(Player player, String command, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(player, Operation.of(command, false), map);
    }

    private Request show(Object... params) {
        Request request = request(player, "show", params);
        requests.show(request);
        return request;
    }

    /** the request answers when the message has ended (Perl: setStatusProcessing, _showCommand_done) */
    @Test
    void show_theParametersAndTheAnswerAtTheEnd() {
        ArgumentCaptor<Runnable> done = ArgumentCaptor.forClass(Runnable.class);
        when(messages.show(eq(player), any(), done.capture())).thenReturn(true);

        Request request = show("line2", "Groß", "centered", "1", "font", "huge", "screen", "2", "duration", "1.5",
                "brightness", "1");
        verify(messages).show(eq(player), eq(new Show(Optional.empty(), Optional.of("Groß"), true, true,
                Optional.of(Duration.ofMillis(1500)), Optional.of(1), true)), any());
        assertThat(request.isStatusProcessing()).isTrue();
        assertThat(request.whenDone()).isNotDone();

        done.getValue().run();
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(request.whenDone()).isDone();
    }

    @Test
    void show_withoutTheOptions_theDefaultsOfTheCore() {
        when(messages.show(eq(player), any(), any())).thenReturn(true);
        show("line1", "Hallo", "font", "standard", "centered", "0");
        verify(messages).show(eq(player), eq(new Show(Optional.of("Hallo"), Optional.empty(), false, false,
                Optional.empty(), Optional.empty(), false)), any());
    }

    @Test
    void show_withoutALine_badParams() {
        Request request = show("duration", "2");
        verify(messages, never()).show(any(), any(), any());
        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(request.whenDone()).isDone();
    }

    @Test
    void show_withoutADisplay_badParams() {
        when(messages.show(eq(player), any(), any())).thenReturn(false);
        assertThat(show("line1", "Hallo").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void display_theLinesAndTheDuration() {
        Request request = request(player, "display", "_line1", "Hallo", "_line2", "Welt", "_duration", "2");
        requests.display(request);
        verify(messages).display(player, "Hallo", "Welt", Optional.of(Duration.ofSeconds(2)));
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
    }

    @Test
    void display_withoutALine_badParams() {
        Request request = request(player, "display", "_duration", "2");
        requests.display(request);
        verify(messages, never()).display(any(), any(), any(), any());
        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }
}
