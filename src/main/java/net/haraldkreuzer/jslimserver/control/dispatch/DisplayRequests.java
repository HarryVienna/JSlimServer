package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMessages;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMessages.Show;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * The LMS commands and queries of the display (Perl: Slim::Control::Commands showCommand, displayCommand;
 * Slim::Control::Queries displayQuery, displaynowQuery, displaystatusQuery): the parameters and answers of show and
 * display, whose messages are the core's DisplayMessages; the queries read the lines of the core's display.
 */
@Component
public class DisplayRequests implements CommandRegistrar {

    private final DisplayMessages messages;

    public DisplayRequests(DisplayMessages messages) {
        this.messages = messages;
    }

    @Override
    public void register(CommandRegistry registry) {
        // Perl: ['displaystatus'] [1, 1, 1] displaystatusQuery — the subscription itself is set up in CometdHandler
        registry.addDispatch(List.of("display", "?", "?"), 1, 1, 0, this::displayQuery);
        registry.addDispatch(List.of("display", "_line1", "_line2", "_duration"), 1, 0, 0, this::display);
        registry.addDispatch(List.of("displaynow", "?", "?"), 1, 1, 0, this::displaynowQuery);
        registry.addDispatch(List.of("displaystatus"), 1, 1, 1, this::displaystatusQuery);
        registry.addDispatch(List.of("show"), 1, 0, 1, this::show);
    }

    /**
     * Perl: showCommand — show line1:… line2:… duration:… brightness:… font:huge centered:1 screen:2. At least one
     * line; the request answers when the message has ended (setStatusProcessing, _showCommand_done).
     */
    public void show(Request request) {
        Player player = request.getPlayer();
        Optional<String> line1 = Optional.ofNullable(request.getParam("line1"));
        Optional<String> line2 = Optional.ofNullable(request.getParam("line2"));
        if ((line1.isEmpty() && line2.isEmpty()) || player == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Show show = new Show(line1, line2, PerlUtils.isTrue(request.getParam("centered")),
                "huge".equals(request.getParam("font")), seconds(request.getParam("duration")),
                number(request.getParam("brightness")).map(Double::intValue), "2".equals(request.getParam("screen")));

        // we're not done yet
        request.setStatus(RequestStatus.PROCESSING);
        if (!messages.show(player, show, () -> request.setStatus(RequestStatus.DONE))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
        }
    }

    /**
     * Perl: Commands displayCommand — display &lt;line1&gt; &lt;line2&gt; &lt;duration&gt; in seconds. TODO Perl: $p4
     * (firstLine of the old showBriefly args)
     */
    public void display(Request request) {
        Player player = request.getPlayer();
        String line1 = request.getParam("_line1");
        if (line1 == null || player == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        messages.display(player, line1, request.getParam("_line2"), seconds(request.getParam("_duration")));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries displayQuery — the two lines of the screen shown ('' for none) */
    public void displayQuery(Request request) {
        Lines parsed = playerDisplay(request).map(Display::curLines).orElse(null);
        // Perl: $parsed->{line}[0] || ''
        request.addResult("_line1", parsed != null && PerlUtils.isTrue(parsed.line0) ? parsed.line0 : "");
        request.addResult("_line2", parsed != null && PerlUtils.isTrue(parsed.line1) ? parsed.line1 : "");
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries displaynowQuery — the two lines on the display right now (the render cache) */
    public void displaynowQuery(Request request) {
        Optional<Display> display = playerDisplay(request);
        request.addResult("_line1", display.map(Display::prevline1).orElse(null));
        request.addResult("_line2", display.map(Display::prevline2).orElse(null));
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: Queries displaystatusQuery — for a new subscription only done, no results. The subscription
     * (notifyLevel, %subscribers) is control.cometd NotificationPushes'.
     */
    public void displaystatusQuery(Request request) {
        request.setStatus(RequestStatus.DONE);
    }

    /** The player's display; empty without one or before the HELO */
    private static Optional<Display> playerDisplay(Request request) {
        return request.getPlayer() != null ? Display.of(request.getPlayer()) : Optional.empty();
    }

    /** a number of seconds; empty for none or not a number */
    private static Optional<Duration> seconds(String value) {
        return number(value).map(seconds -> Duration.ofMillis((long) (seconds * 1000)));
    }

    private static Optional<Double> number(String value) {
        if (value == null) return Optional.empty();
        try {
            return Optional.of(Double.parseDouble(value.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
