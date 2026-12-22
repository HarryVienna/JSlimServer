package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ScheduledFuture;

/**
 * The display of a player (Perl: Slim::Display::Display and its subclasses per device): what is shown, the
 * showBriefly and animation states, rendering into the device's frames. One per player, an attachment of the
 * {@link Player} ({@link Displays}, at the HELO; kept over reconnects of the same device); used only in the player's
 * mailbox.
 */
public abstract class Display {

    private static final Logger LOGGER = LoggerFactory.getLogger(Display.class);

    private static final Player.Key<Display> KEY = Player.Key.perPlayer("display");

    /** The display of the player's device; none before its first HELO */
    public static Optional<Display> of(Player player) {
        return player.find(KEY);
    }

    /** {@link Displays#attach} */
    static void attach(Player player, Display display) {
        player.put(KEY, display);
    }

    /**
     * Perl: $client->showBriefly($parts, $duration) — on the player's display, also to the controllers (jive); nothing
     * before the HELO
     */
    public static void showBriefly(Player player, DisplayParts parts, int durationMs) {
        of(player).ifPresent(display -> display.showBriefly(parts, durationMs));
    }

    protected final DisplayContext context;

    protected final Player player;

    @Getter
    @Setter
    protected Integer updateMode = 0; // 0 = normal, 1 = periodic update blocked, 2 = all updates blocked
    @Getter
    protected Boolean screen2updateOK = null;
    @Getter
    protected Integer animateState = 0;
    /** The screen shown, given when the player connects */
    private volatile ShownScreen shown = ShownScreen.NONE;
    /** Perl: renderCache->{screen1} — the lines last rendered to the screen; null before the first */
    private volatile Lines lastRendered;
    /** Perl: sbName — who owns the showBriefly shown; null for none */
    @Getter
    protected String sbName = null;
    /**
     * Perl: currBrightness while a showBriefly shows at its own level; null: the level of the state, which comes back
     * at endShowBriefly (Perl: sbCallbackData brightness)
     */
    protected Integer briefBrightness = null;
    /**
     * Perl: notifyLevel — 0 = notify off, 1 = showbriefly (Perl 2 = also update/bits: not implemented). Set by
     * {@link Displays#refreshNotifyLevel} from the displaystatus subscriptions, in the mailbox.
     */
    @Getter
    @Setter(AccessLevel.PACKAGE)
    protected int notifyLevel = 0;
    /** The end of the message shown with a callback (Perl: the timer of endShowBriefly); null for none */
    private ScheduledFuture<?> briefTimer;
    /** What the message shown runs at its end (Perl: sbCallbackData callback) */
    private Runnable briefDone;

    public Display(DisplayContext context) {
        this.context = context;
        this.player = context.player();
    }

    /** The settings of the player */
    protected PlayerSettings settings() {
        return context.settings().get();
    }

    /** A timer in the player's mailbox (Perl: Slim::Utils::Timers::setTimer) */
    protected ScheduledFuture<?> schedule(Runnable task, long delayMs) {
        return context.mailbox().schedule(task, Duration.ofMillis(delayMs));
    }

    /** The screens of the player, whose shown one this display draws (at the HELO) */
    public void shows(ShownScreen screen) {
        shown = screen;
    }

    /** The name of the screen shown (Perl: Slim::Buttons::Common::mode($client)) */
    protected String screenMode() {
        return shown.mode();
    }

    /** Draw the screen shown again (Perl: $client->update) */
    protected void refreshScreen() {
        shown.refresh();
    }

    // ── Animation state machine — Perl: Display.pm ──────────────────────────

    /**
     * Perl: animateState 5 — a showBriefly of the server shows (the table of the states: Slim::Display::Display)
     */
    public boolean showingBriefly() {
        return animateState == 5;
    }

    /** Perl: animateState not 0 — an animation runs or an update waits for its timer */
    public boolean animating() {
        return animateState != 0;
    }

    /**
     * Perl: Graphics::simpleSliderBar($width, $value, $line) — a bar without midpoint and cursor as a bitmap; none on a
     * display without pixels, it draws the bar as text ({@link #sliderBar})
     */
    public Optional<byte[]> simpleSliderBar(int width, double value, int line) {
        return Optional.empty();
    }

    /**
     * Kill all server-side animation and reset state.
     * Perl: Display::killAnimation() — no-op in base, overridden by graphics displays.
     */
    public void killAnimation() {}

    /**
     * Called after showBriefly completes (callback / brightness restore).
     * Perl: Display::endShowBriefly()
     */
    public void endShowBriefly() {
        sbName = null;
        if (briefBrightness != null) {
            briefBrightness = null;
            sendBrightness(brightness());
        }
    }

    /**
     * Perl: Display::brightness — the level shown (0 dark … the brightest): the one of a showBriefly, else the level
     * of the state (on, off, idle; core.slimproto DeviceSettings sends it)
     */
    public int brightness() {
        if (briefBrightness != null) return briefBrightness;
        PlayerSettings settings = settings();
        return settings.display().brightness().level(settings.power().on(), player.idle());
    }

    /**
     * Perl: $client->brightness($level) without a pref — the device at this level until the display's state sets it
     * again (the firmware update: the brightest, or dim instead of dark)
     */
    public void showBrightness(int level) {
        sendBrightness(level);
    }

    /** Perl: $display->brightness($level) — the level to the device, if it has one */
    protected void sendBrightness(int level) {
        DeviceFrames.brightnessValue(player.profile().display(), settings().display().brightness(), level)
                .ifPresent(value -> player.send(DeviceFrames.brightness(value)));
    }

    /**
     * Don't switch to screensaver if blocked, animating, or on first scroll.
     * Perl: Display::inhibitSaver()
     */
    public boolean inhibitSaver() {
        // don't switch to screensaver if blocked, performing animation or on first scroll
        return updateMode == 2 || animateState != 0 || firstScroll();
    }

    /** Perl: scrollState(1) == 1 && scrollData(1)->{inhibitsaver} — the first run of a line the server scrolls */
    protected boolean firstScroll() {
        return false;
    }

    // ── Push / Bump — declared here so callers never need instanceof ────────
    // Perl: Display.pm lines 367-374 — empty stubs, Squeezebox2 overrides them.

    /** Perl: sub pushLeft  {} */
    public void pushLeft()  {}
    /** Perl: sub pushRight {} */
    public void pushRight() {}
    /** Perl: sub pushUp    {} */
    public void pushUp()    {}
    /** Perl: sub pushDown  {} */
    public void pushDown()  {}
    /** Perl: sub bumpLeft  {} */
    public void bumpLeft()  {}
    /** Perl: sub bumpRight {} */
    public void bumpRight() {}
    /** Perl: sub bumpUp    {} */
    public void bumpUp()    {}
    /** Perl: sub bumpDown  {} */
    public void bumpDown()  {}

    // ── Display metadata stubs — Perl: Display.pm lines 850-858 ─────────────

    /**
     * Perl: Display::notify('showbriefly', $parts, $duration) — Display.pm line 905
     *
     * Fires a displaynotify event for all 'displaystatus' subscribers of this player.
     * Perl: Slim::Control::Request->new($clientId, ['displaynotify', $type, $parts, $duration])
     *            ->notify('displaystatus')
     *
     * Java: the event goes to control (NotificationPushes), which applies the displaystatusQuery_filter logic
     * and pushes displaystatusQuery-formatted data to subscribed Jive clients. Only brief messages are reported
     * (update/bits are not implemented).
     */
    protected void notify(DisplayParts parts, int durationMs) {
        context.events().accept(new DisplayNotified(player.id(), parts, durationMs));
    }

    /**
     * Perl: Display::showBriefly — base class implementation (no physical display).
     * Perl: Display.pm line 286: if ($display->notifyLevel >= 1) { $display->notify('showbriefly', ...) }
     *
     * For NoDisplay (Jive players like Radio): only fires the CometD notification.
     * GraphicsDisplay overrides this to also render on the physical screen.
     */
    public void showBriefly(DisplayParts parts, int durationMs) {
        showBriefly(parts, durationMs, null, null);
    }

    /**
     * Perl: showBriefly($parts, { duration, name, brightness }) — name: who owns the showBriefly (sbName); brightness:
     * the level to show it at, the old one comes back after it. The base display only notifies.
     */
    public void showBriefly(DisplayParts parts, int durationMs, String name, Integer brightness) {
        // Perl: a new message ends the one shown, its callback runs
        endBrief();
        // Perl: if ($display->notifyLevel >= 1) { $display->notify('showbriefly', $parts, $duration) }
        if (notifyLevel >= 1) {
            notify(parts, briefDuration(durationMs));
        }
    }

    /**
     * Perl: showBriefly with the lines of a screen (currentSongLines, mixerDisplay, show) — for the player's display,
     * to SqueezePlay only the popup of the brief (none without one); the base display has no screen: it only
     * notifies, and the message ends after its duration or with the next one
     */
    public void showBriefly(Lines lines, Brief brief) {
        showBriefly(briefParts(lines, brief), (int) brief.durationMs());
        if (brief.done() != null) {
            briefDone = brief.done();
            briefTimer = schedule(this::endBrief, brief.durationMs());
        }
    }

    /** Perl: endShowBriefly on a display without a screen — the timer of the message stops, its callback runs */
    private void endBrief() {
        if (briefTimer != null) briefTimer.cancel(false);
        briefTimer = null;
        Runnable done = briefDone;
        briefDone = null;
        if (done != null) done.run();
    }

    /**
     * Perl: the parts of showBriefly — the lines of screen 1 (the centered ones if it has only those; none for a
     * message on screen 2: Perl's parts are { screen2 => … } then), and the popup of the brief
     */
    protected static DisplayParts briefParts(Lines lines, Brief brief) {
        DisplayParts parts = new DisplayParts();
        if (!brief.screen2()) {
            boolean centeredOnly = lines.line0 == null && lines.line1 == null
                    && (lines.center0 != null || lines.center1 != null);
            if (centeredOnly) parts.center = Arrays.asList(lines.center0, lines.center1);
            else parts.line = Arrays.asList(lines.line0, lines.line1);
        }
        parts.popup = brief.popup();
        return parts;
    }

    /** Perl: showBriefly — my $duration = $args->{'duration'} || 1: one second without a duration */
    protected static int briefDuration(int durationMs) {
        return durationMs > 0 ? durationMs : 1000;
    }

    /** Perl: sub update {} */
    public void update(Lines lines) {
        curLines = lines;
    }

    /**
     * The lines of the current mode (Perl: curLines).
     * Unlike Perl: Perl evaluates the lines function of the mode ($client->lines) on every call; the Java modes
     * have no lines function, so this is what the mode last passed to update() (kept also while a showBriefly
     * blocks the update).
     */
    protected Lines curLines;

    /** Perl: Display::curLines — the parts of the current mode's lines function */
    public Lines curLines() {
        return curLines;
    }

    /**
     * Unlike Perl: the mode's current lines without rendering them — Perl's curLines evaluates the lines function
     * live, also before a deferred $client->update (INPUT.Bar renders 50 ms later)
     */
    public void setCurLines(Lines lines) {
        curLines = lines;
    }

    /** Perl: the render cache of what is on the screen — $display->renderCache->{screen1}->{line} */
    protected void cacheRendered(Lines lines) {
        lastRendered = lines;
    }

    /** Perl: Display::measureText($text, $line) — the width of the text in line $line (base: the length) */
    public int measureText(String text, int line) {
        return text != null ? text.length() : 0;
    }

    /**
     * Perl: Graphics::measureText($text, $line, $spaces) — the width with additional inter-character spaces (an
     * overlay needs at least one): Perl measures $text . "\x00" x $spaces, the NUL characters as an escape here
     */
    public int measureText(String text, int line, int spaces) {
        return measureText((text != null ? text : "") + "\0".repeat(spaces), line);
    }

    /** Perl: Display::progressBar($width, $fractioncomplete, $reverse) — a sliderBar without midpoint */
    public String progressBar(int width, double fraction, boolean reverse) {
        return sliderBar(width, fraction * 100, 0, false, reverse, null);
    }

    /** Perl: Display::displayWidth — the width available for text (base: 40 characters) */
    public int displayWidth() {
        return 40;
    }

    /** Perl: Display::prevline1 — $cache->{screen1}->{line}[0] */
    public String prevline1() {
        Lines lines = lastRendered;
        return lines != null ? lines.line0 : null;
    }

    /** Perl: Display::prevline2 — $cache->{screen1}->{line}[1] */
    public String prevline2() {
        Lines lines = lastRendered;
        return lines != null ? lines.line1 : null;
    }

    /** Perl: sub resetDisplay {} */
    public void resetDisplay() {}

    /** Perl: sub fonts {} — the font family of the display; a text display has none */
    public String fonts() { return null; }

    /** Perl: Client::linesPerScreen — the lines of text on the screen (a graphic display: its fonts) */
    public int linesPerScreen() {
        return 2;
    }

    /** Perl: sub displayHeight {} */
    public int displayHeight() { return 0; }

    /** Perl: sub showExtendedText {} — whether screen 2 shows text (the Transporter in its visualizer modes with text) */
    public boolean showExtendedText() { return false; }

    /**
     * Perl: visualizerModes — the string tokens describing each visualizer mode (desc); empty for a display without the
     * visualizer setting
     */
    public List<List<String>> visualizerModes() { return List.of(); }

    /** Perl: sub modes { [] } */
    public List<DisplayMode> modes() { return List.of(); }

    /** Perl: sub nmodes { 0 } */
    public int nmodes() { return 0; }

    /** Perl: $display->symbols($name) — the display's code for a symbol (base, like NoDisplay: the name itself) */
    public String symbols(String name) { return name; }

    /**
     * Perl: sliderBar($width, $value, $midpoint, $fullstep, $reverse, $cursor) — the bar as a string of symbols.
     */
    public String sliderBar(int width, double value, double midpoint, boolean fullstep, boolean reverse, Integer cursor) {
        return "";
    }

    /** Perl: $client->string, Display::string — the token's text in the server language (the token if it has none) */
    public String string(String token) {
        return context.translations().text(token);
    }

    /** Perl: sub hasScreen2 { 0 } */
    public boolean hasScreen2() { return false; }

    /**
     * Perl: update({ screen2 => $lines }, undef, $periodic) — the second screen only, screen 1 stays; periodic: the
     * update of every second, which a brief message on screen 1 lets through (screen2updateOK). Nothing on a display
     * without screen 2.
     */
    public void updateScreen2(Lines lines, boolean periodic) {}

    /**
     * Perl: pushpopScreen2 — the screen 2 that goes with the next lines of screen 1 (in the same frame when they push),
     * unless they bring their own; see {@link #drawPendingScreen2}
     */
    public void screen2WithNextUpdate(Lines lines) {}

    /** The screen 2 of {@link #screen2WithNextUpdate} alone, if no lines of screen 1 came to take it */
    public void drawPendingScreen2() {}

    /** Perl: sub vfdmodel {} */
    public String vfdmodel() { return ""; }

    /** Perl: Slim::Display::Lib::Fonts::fontchars — the characters of a display font; 0 without the font */
    public int fontChars(String font) { return 0; }

    /** Perl: sub forgetDisplay — cancel timers etc. */
    public void forgetDisplay() {}

    /** Perl: Slim::Display::Squeezebox2::clientAnimationComplete() — no-op default */
    public void clientAnimationComplete(ByteBuffer data) {}
}
