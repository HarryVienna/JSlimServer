package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * A message of a client on the display of a player (Perl: Slim::Control::Commands showCommand, displayCommand). In the
 * player's mailbox, where its commands run.
 */
@Component
public class DisplayMessages {

    /** Perl: showCommand, $duration = 3 unless defined */
    private static final Duration SHOW = Duration.ofSeconds(3);
    /** Perl: displayCommand — a second unless a duration is given */
    private static final Duration DISPLAY = Duration.ofSeconds(1);

    /** Perl: font huge — the biggest family of each display model ('text' => 1 of the text displays: not built) */
    private static final Map<String, ScreenFonts> HUGE = Map.of(
            "graphic-320x32", new ScreenFonts.Family("full"),
            "graphic-160x32", new ScreenFonts.Family("full_n"),
            "graphic-280x16", new ScreenFonts.Family("huge"));
    /** Perl: else — the standard family ('text' => 2 of the text displays: not built) */
    private static final Map<String, ScreenFonts> STANDARD = Map.of(
            "graphic-320x32", new ScreenFonts.Family("standard"),
            "graphic-160x32", new ScreenFonts.Family("standard_n"),
            "graphic-280x16", new ScreenFonts.Family("medium"));

    private final ObjectProvider<DisplayActivity> activityProvider;
    private final DisplayActivity directActivity;

    @Autowired
    public DisplayMessages(ObjectProvider<DisplayActivity> activityProvider) {
        this.activityProvider = activityProvider;
        this.directActivity = null;
    }

    /** Convenience constructor for unit tests without a Spring container. */
    public DisplayMessages(DisplayActivity activity) {
        this.activityProvider = null;
        this.directActivity = activity;
    }

    /**
     * A message of one or two lines that holds back everything else and runs a line too long once to its end (Perl:
     * showCommand).
     *
     * @param huge       the biggest font of the display, else the standard one
     * @param duration   empty: 3 seconds
     * @param brightness empty: the brightest level of the display
     * @param screen2    on the second screen of a Transporter
     */
    public record Show(Optional<String> line1, Optional<String> line2, boolean centered, boolean huge,
                       Optional<Duration> duration, Optional<Integer> brightness, boolean screen2) {
        public Show {
            if (line1.isEmpty() && line2.isEmpty()) throw new IllegalArgumentException("a message without a line");
        }
    }

    /**
     * Shows the message; done runs when it has ended. A screensaver shown while playing or stopped is left first; it
     * comes back by itself. False if the player has no display.
     */
    public boolean show(Player player, Show message, Runnable done) {
        Optional<Display> display = Display.of(player);
        if (display.isEmpty()) return false;

        Lines.Builder lines = Lines.builder().fonts(message.huge() ? HUGE : STANDARD);
        String line1 = message.line1().orElse(null);
        String line2 = message.line2().orElse(null);
        if (message.centered()) lines.center0(line1).center1(line2);
        else lines.line0(line1).line1(line2);

        // Perl: $brightness = $client->maxBrightness() unless defined — none for a player without a dimmable display
        Integer brightness = message.brightness()
                .or(() -> Optional.of(player.profile().display().maxBrightness()).filter(max -> max > 0))
                .orElse(null);
        Brief brief = Brief.of(message.duration().orElse(SHOW))
                .withBlockUpdate(true)
                .withScrollToEnd(true)
                .withBrightness(brightness)
                .withScreen2(message.screen2())
                .withDone(done);

        DisplayActivity activity = activity();
        if (activity != null) activity.leaveForMessage(player);
        display.get().showBriefly(lines.build(), brief);
        return true;
    }

    /**
     * The lines briefly, as lines only (Perl: displayCommand); wakes the display first (Perl: ScreenSaver::wakeup).
     *
     * @param line2    null for none
     * @param duration empty or zero: a second
     */
    public void display(Player player, String line1, String line2, Optional<Duration> duration) {
        DisplayActivity activity = activity();
        if (activity != null) activity.wakeup(player);
        Display.showBriefly(player, DisplayParts.ofLines(line1, line2),
                (int) duration.filter(d -> !d.isZero()).orElse(DISPLAY).toMillis());
    }

    private DisplayActivity activity() {
        return directActivity != null ? directActivity
                : activityProvider != null ? activityProvider.getIfAvailable() : null;
    }
}
