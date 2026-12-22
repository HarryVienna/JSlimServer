package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;

@Getter
@Setter
public abstract class GraphicsDisplay extends Display {

    /** Perl: the timer of the display — endAnimation (animateState >= 4) or the update after an ANIC (2) */
    private ScheduledFuture<?> animationTimer;

    /** Perl: bytesPerColumn — the 32 rows of a column */
    public static final int BYTES_PER_COLUMN = 4;

    /** Perl: $cache->{sbinfo} — the full and the empty bar of simpleSliderBar for a width and font */
    private record SliderBits(int width, String font, byte[] full, byte[] empty) {}
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private SliderBits sliderBits;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private final Renderer renderer;

    /**
     * Perl: sbOldDisplay->{screen2} — what screen 2 showed before a brief message that covers it; it comes back after
     * the message unless the next lines bring their own screen 2 (Perl: returnOldDisplay)
     */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Lines screen2Back;
    /** The brief message has ended, the next update returns {@link #screen2Back} */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean returnScreen2;
    /** Perl: pushpopScreen2 — the screen 2 for the next lines of screen 1; null if none */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Lines pendingScreen2;

    public GraphicsDisplay(DisplayContext context) {
        super(context);
        this.renderer = new Renderer(context.fonts());
    }

    /** Perl: Slim::Display::Graphics::render — draws the lines with the display fonts */
    protected Renderer renderer() {
        return renderer;
    }

    public abstract int getWidth();

    public abstract int getHeight();

    /**
     * Hardware rendering — implemented by subclasses.
     * Perl: Display::render() — direct hardware output, no updateMode check.
     */
    public abstract void render(Lines lines);

    /**
     * Modes call this to update the display (Perl: Display::update). Only a showBriefly that blocks all updates
     * (updateMode 2) holds it back; updateMode 1 holds back the periodic updates only (Perl: _periodicUpdate).
     */
    public void update(Lines lines) {
        // Perl: curLines is the mode's lines function — evaluated even while updates are blocked
        curLines = lines;
        if (updateMode == 2) return;
        // Perl: clear any server side animations or pending updates, don't kill scrolling (killAnimation(1) if
        // animateState > 0) — a pending update after an ANIC, a showBriefly, the block of a push or bump
        if (animateState > 0) killAnimation(true);
        Lines shown = lines;
        if (pendingScreen2 != null) {
            // Perl: pushpopScreen2 adds it to the new lines, unless they have their own
            if (lines.screen2 == null) shown = lines.toBuilder().screen2(pendingScreen2).build();
            pendingScreen2 = null;
        }
        cacheRendered(shown);
        render(shown);
        returnScreen2(shown);
    }

    @Override
    public void screen2WithNextUpdate(Lines lines) {
        if (hasScreen2()) pendingScreen2 = lines;
    }

    @Override
    public void drawPendingScreen2() {
        if (pendingScreen2 == null) return;
        Lines lines = pendingScreen2;
        pendingScreen2 = null;
        updateScreen2(lines, false);
    }

    /**
     * Perl: Display::update with $s2periodic — see {@link Display#updateScreen2}. Not periodic, or while a brief
     * message covers screen 2, it ends the animations like any update.
     */
    @Override
    public void updateScreen2(Lines lines, boolean periodic) {
        if (!hasScreen2()) return;
        boolean briefEnds = false;
        if (!(periodic && Boolean.TRUE.equals(screen2updateOK))) {
            // return if updates are blocked
            if (updateMode == 2) return;
            // clear any server side animations or pending updates, don't kill scrolling
            briefEnds = animateState == 5;
            if (animateState > 0) killAnimation(true);
        }
        renderScreen2(lines);
        if (briefEnds) {
            // Perl: returnOldDisplay — screen 2 is covered by this update, screen 1 shows the screen again
            returnScreen2 = false;
            screen2Back = null;
            refreshScreen();
        }
    }

    /** The lines on screen 2 (Perl: curDisplay->{screen2}); empty on a display without it */
    protected Lines screen2Lines() {
        return Lines.empty();
    }

    /** Draws screen 2 (Perl: render and updateScreen of screen 2); nothing on a display without it */
    protected void renderScreen2(Lines lines) {
    }

    /**
     * Perl: showBriefly — a message with its own screen 2 keeps what screen 2 showed (sbOldDisplay); one without lets
     * the periodic updates of screen 2 through while it shows (screen2updateOK)
     */
    private void keepScreen2(Lines brief) {
        if (!hasScreen2()) return;
        if (brief.screen2 != null && screen2Back == null) screen2Back = screen2Lines();
        screen2updateOK = brief.screen2 == null;
    }

    /** Perl: returnOldDisplay after the update that follows a brief message — screen 2 unless the lines bring one */
    private void returnScreen2(Lines lines) {
        if (!returnScreen2) return;
        Lines back = screen2Back;
        returnScreen2 = false;
        screen2Back = null;
        if (lines.screen2 == null) renderScreen2(back);
    }

    /** Perl: endShowBriefly — and the screen 2 of before comes back with the next update */
    @Override
    public void endShowBriefly() {
        super.endShowBriefly();
        if (screen2Back != null) returnScreen2 = true;
        // Perl: the callback of the message
        Runnable done = briefDone;
        briefDone = null;
        if (done != null) done.run();
    }

    /**
     * Perl: Display::showBriefly — GraphicsDisplay override.
     * Renders on the physical screen AND fires displaynotify if notifyLevel >= 1.
     * Perl: Display.pm line 221 — showBriefly($parts, $args)
     *   → sets updateMode=1 + animateState=5
     *   → if (notifyLevel >= 1): notify('showbriefly', $parts, $duration)
     */
    @Override
    public void showBriefly(DisplayParts parts, int requestedMs, String name, Integer brightness) {
        int durationMs = briefDuration(requestedMs);
        // Perl: parts with only a jive hash (the playlistcontrol popups, currentSongLines while screen 2 shows Now
        // Playing) draw nothing: the message before ends without being drawn over ("Adding to end of playlist:"
        // stays), screen 2 takes its periodic updates, and the screen is drawn again after the duration
        Lines lines = parts.line != null || parts.center != null ? toLines(parts) : null;
        if (!show(lines, Brief.of(Duration.ofMillis(durationMs)).withName(name)
                .withBrightness(brightness))) return;
        // Perl: Display.pm line 286: if ($display->notifyLevel >= 1) { $display->notify(...) }
        if (notifyLevel >= 1) {
            notify(parts, durationMs);
        }
    }

    /**
     * Perl: showBriefly() renders via render($parts), which goes through Slim::Display rendering; blockUpdate holds
     * back every update while it shows (updateMode 2), else only the periodic ones (1).
     */
    @Override
    public void showBriefly(Lines lines, Brief brief) {
        if (!show(lines, brief)) {
            // Unlike Perl: Perl drops a message while updates are blocked without its callback — a request waiting
            // for it (show) would never answer; here the callback runs at once
            if (brief.done() != null) brief.done().run();
            return;
        }
        // Perl: notify('showbriefly', $parts, $duration) — the subscribers filter out what goes nowhere (Popup.NONE)
        if (notifyLevel >= 1) {
            notify(briefParts(lines, brief), (int) brief.durationMs());
        }
    }

    /** What {@link Brief#done} runs at the end of the message (Perl: sbCallbackData callback) */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Runnable briefDone;

    /**
     * Perl: Display::showBriefly for the player's display — nothing while updates are blocked (false); the lines
     * (on screen 2 alone, or running to their end; none: nothing is drawn), then the message holds back the updates,
     * shows at its brightness and ends after its duration — or, running to the end, a pause after the run (see
     * {@link #lineRanToEnd})
     */
    private boolean show(Lines lines, Brief brief) {
        // TODO Perl: animateState 1 or 7 — a message during a push of the player is shown after it (sbDeferred)
        // return if update blocked
        if (updateMode == 2) return false;
        // Perl: update — clear any server side animations or pending updates (a message before ends, its callback
        // runs), don't kill scrolling
        if (animateState > 0) killAnimation(true);

        if (lines == null) {
            // Perl: the parts have no lines — render draws nothing, screen 2 goes on with its periodic updates
            keepScreen2(Lines.empty());
        } else {
            Lines shown = brief.screen2() ? Lines.empty().toBuilder().screen2(lines).build() : lines;
            keepScreen2(shown);
            if (brief.screen2()) {
                renderScreen2(lines, brief.scrollToEnd());
            } else {
                cacheRendered(lines);
                render(lines, brief.scrollToEnd());
            }
        }
        updateMode   = brief.blockUpdate() ? 2 : 1;
        animateState = 5;

        // Perl: the old level goes back at endShowBriefly
        if (brief.brightness() != null) {
            briefBrightness = brief.brightness();
            sendBrightness(brief.brightness());
        }
        sbName = brief.name();
        briefDone = brief.done();

        // Perl: if (!$scrollToEnd || !$display->scrollData()) — a running line ends it instead
        if (!brief.scrollToEnd() || !scrolling()) {
            animationTimer = schedule(this::endAnimation, brief.durationMs());
        }
        return true;
    }

    /** Draws the lines of screen 1 running to their end if too long (Perl: update with scrollMode 3) */
    protected void render(Lines lines, boolean scrollToEnd) {
        render(lines);
    }

    /** ... of screen 2 */
    protected void renderScreen2(Lines lines, boolean scrollToEnd) {
        renderScreen2(lines);
    }

    /** Perl: $display->scrollData() — a line of screen 1 runs */
    protected boolean scrolling() {
        return false;
    }

    /**
     * Perl: scrollUpdate and clientAnimationComplete with scrollonceend — a line run to its end ends the message a
     * pause later (at least half a second)
     */
    protected void lineRanToEnd(double pause) {
        // Perl: animateState(6) unless animateState == 5
        if (animateState != 5) animateState = 6;
        if (animationTimer != null) animationTimer.cancel(false);
        animationTimer = schedule(this::endAnimation, (long) (Math.max(pause, 0.5) * 1000));
    }

    /** Perl: render($parts) — the lines, overlays, centered lines and fonts of the parts for the player's display */
    private static Lines toLines(DisplayParts parts) {
        return Lines.builder()
                .line0(at(parts.line, 0)).line1(at(parts.line, 1))
                .overlay0(at(parts.overlay, 0)).overlay1(at(parts.overlay, 1))
                .center0(at(parts.center, 0)).center1(at(parts.center, 1))
                .fonts(parts.fonts)
                .build();
    }

    private static String at(List<String> texts, int index) {
        return texts != null && texts.size() > index ? texts.get(index) : null;
    }

    /**
     * Called after an animation (showBriefly, push, bump) to restore the display.
     * Perl: Display::endAnimation()
     */
    protected void endAnimation() {
        int animate = animateState;
        animateState    = 0;
        updateMode      = 0;
        screen2updateOK = null;
        if (animate == 5) endShowBriefly();  // Perl: endShowBriefly() if $animate == 5
        refreshScreen();
    }

    /**
     * Kill all server-side animation and reset state.
     * Perl: Slim::Display::Squeezebox2::killAnimation()
     */
    @Override
    public void killAnimation() {
        killAnimation(false);
    }

    /** Perl: killAnimation($exceptScroll) — all but scrolling to be killed if {@code exceptScroll} */
    protected void killAnimation(boolean exceptScroll) {
        int animate = animateState;
        // cancel pending update timer (animateState == 2) or endAnimation timer (animateState >= 4)
        if (animationTimer != null) {
            animationTimer.cancel(false);
            animationTimer = null;
        }
        if (!exceptScroll) scrollStop();
        animateState    = 0;
        updateMode      = 0;
        screen2updateOK = null;
        if (animate == 5) endShowBriefly();  // Perl: endShowBriefly() if $animate == 5
    }

    /** Perl: scrollStop — the scrolling of the display ends (a display that scrolls overrides it) */
    protected void scrollStop() {
    }

    @Override
    public int displayHeight() { return getHeight(); }

    /**
     * Perl: Graphics::linesPerScreen — 3 with a font for a third line, 2 with one for the top line, else 1 (a family
     * with one big line, e.g. "full")
     */
    @Override
    public int linesPerScreen() {
        String family = fonts();
        if (family == null) return 2;
        if (context.fonts().lineFont(family, 2) != null) return 3;
        return context.fonts().lineFont(family, 0) != null ? 2 : 1;
    }

    /** Perl: %fontSymbols of Slim::Display::Graphics — code for handling name to symbol mappings */
    public static final Map<String, String> FONT_SYMBOLS = Map.ofEntries(
            Map.entry("notesymbol", "\u0001"),
            Map.entry("rightarrow", "\u0002"),
            Map.entry("progressEnd", "\u0003"),
            Map.entry("progress1e", "\u0004"),
            Map.entry("progress2e", "\u0005"),
            Map.entry("progress3e", "\u0006"),
            Map.entry("progress1", "\u0007"),
            Map.entry("progress2", "\b"),
            Map.entry("progress3", "\t"),
            Map.entry("cursor", "\n"),
            Map.entry("mixable", "\u000b"),
            Map.entry("circle", "\f"),
            Map.entry("filledcircle", "\r"),
            Map.entry("square", "\u000e"),
            Map.entry("filledsquare", "\u000f"),
            Map.entry("bell", "\u0010"),
            Map.entry("sleep", "\u0011"),
            Map.entry("hardspace", " "),
            // following are commands rather than symbols
            Map.entry("tight", "\u001d"),        // escape command to avoid inter character gap
            Map.entry("/tight", "\u001c"),
            Map.entry("cursorpos", "\n"),        // set cursor position
            Map.entry("font", "\u001b"),         // change font - to allow change of font mid string
            Map.entry("/font", "\u001b"),
            Map.entry("defaultfont", "\u001b\u001b")); // return to default font for string

    /**
     * Perl: Slim::Display::Graphics::sliderBar($width, $value, $midpoint, $fullstep, $reverse, $cursor) — the bar as
     * a string of the progress symbols, one column per symbol (the "e" symbols are the empty part).
     */
    @Override
    public String sliderBar(int width, double value, double midpoint, boolean fullstep, boolean reverse, Integer cursor) {
        if (value < 0)   { value = 0; }
        if (value > 100) { value = 100; }
        if (width == 0)  { return ""; }

        int spaces  = midpoint != 0 ? width - 2 : width - 1; // allocate space for progressEnd and mid point
        int dots    = (int) (value / 100 * spaces);
        int divider = (int) (midpoint / 100 * spaces);
        if (cursor != null) {
            cursor = (int) (cursor / 100.0 * spaces);
        }

        if (dots < 0) { dots = 0; }

        String prog1   = symbols("progress1");
        String prog2   = symbols("progress2");
        String prog3   = symbols("progress2");
        String prog1e  = symbols("progress1e");
        String prog2e  = symbols("progress2e");
        String prog3e  = symbols("progress2e");
        String progEnd = symbols("progressEnd");
        String cursorSymbol = symbols("cursor");

        StringBuilder chart = new StringBuilder(symbols("tight") + progEnd);

        if (midpoint != 0) {
            //left half
            for (int i = 0; i < divider; i++) {
                if (value >= midpoint) {
                    if (((i == divider - 1) && !(cursor != null && cursor == divider)) || i == 0) {
                        chart.append(prog1e);
                    } else if (((i == divider - 2) && !(cursor != null && cursor == divider)) || i == 1) {
                        chart.append(prog2e);
                    } else {
                        chart.append(prog3e);
                    }
                } else {
                    if (((i == divider - 1) && !(cursor != null && cursor == divider)) || i == 0) {
                        chart.append(i < dots ? prog1e : prog1);
                    } else if (((i == divider - 2) && !(cursor != null && cursor == divider)) || i == 1) {
                        chart.append(i < dots ? prog2e : prog2);
                    } else {
                        chart.append(i < dots ? prog3e : prog3);
                    }
                }
            }

            if (cursor != null && cursor == divider) {
                chart.append(cursorSymbol);
                chart.append(prog3);
            } else {
                chart.append(progEnd);
            }
        }

        // right half
        boolean hasMid = midpoint != 0;
        for (int i = divider + 1; i < spaces; i++) {
            boolean atMidCursor = cursor != null && cursor == divider && hasMid;
            if (value <= midpoint) {

                // create end lobes
                // check for midpoint and cursor position to skip the lobe when a left half exists.
                if (((i == divider + 1) && !atMidCursor) || i == spaces - 1) {
                    chart.append(reverse ? prog1 : prog1e);
                } else if (((i == divider + 2) && !atMidCursor) || i == spaces - 2) {
                    chart.append(reverse ? prog2 : prog2e);
                } else {
                    chart.append(reverse ? prog3 : prog3e);
                }
            } else {
                boolean pos = reverse ? (i <= dots) : (i > dots);
                if (cursor != null && i == cursor) {
                    chart.append(cursorSymbol);
                    chart.append(pos ? prog3 : prog3e);
                } else if (((i == divider + 1) && !atMidCursor) || i == spaces - 1) {
                    chart.append(pos ? prog1e : prog1);
                } else if (((i == divider + 2) && !atMidCursor) || i == spaces - 2) {
                    chart.append(pos ? prog2e : prog2);
                } else {
                    chart.append(pos ? prog3e : prog3);
                }
            }
        }
        chart.append(progEnd).append(symbols("/tight"));

        return chart.toString();
    }

    /**
     * Perl: Slim::Display::Graphics::fonts — the font family of the chosen size: activeFont while on, idleFont while
     * off (Perl: activeFont_curr, idleFont_curr); null if the display has none. Perl's fonts($size) for another size
     * has no caller in LMS 8.3.0; the render cache (defaultfont) is not needed: each screen is rendered whole.
     */
    @Override
    public String fonts() {
        PlayerSettings settings = settings();
        PlayerSettings.Display.Fonts fonts = settings.display().fonts();
        List<String> family = settings.power().on() ? fonts.active() : fonts.idle();
        int current = settings.power().on() ? fonts.activeCurrent() : fonts.idleCurrent();
        return current < family.size() ? family.get(current) : null;
    }

    /**
     * Perl: $display->fonts->{line}[$line] — the font of a line of the family (Slim::Display::Lib::Fonts loadFonts:
     * "standard.2" is line 1 of "standard"); null if the family has no font for the line
     */
    public String lineFont(int line) {
        return context.fonts().lineFont(fonts(), line);
    }

    /**
     * Perl: Slim::Display::Graphics::measureText($text, $line) — the columns of the text in the font of the line
     * (counted from 1: 1 is the top line)
     */
    @Override
    public int measureText(String text, int line) {
        return context.fonts().measureText(lineFont(line - 1), symbols(text != null ? text : ""));
    }

    /**
     * Perl: Slim::Display::Graphics::simpleSliderBar($width, $value, $line) — a bar without midpoint and cursor as
     * a bitmap: the columns of the full bar up to the value, then those of the empty one (both cached)
     */
    @Override
    public Optional<byte[]> simpleSliderBar(int width, double value, int line) {
        String font = lineFont(line);
        if (sliderBits == null || sliderBits.width() != width || !Objects.equals(sliderBits.font(), font)) {
            sliderBits = new SliderBits(width, font,
                    context.fonts().string(font, sliderBar(width, 100, 0, false, false, null)).bits(),
                    context.fonts().string(font, sliderBar(width, 0, 0, false, false, null)).bits());
        }
        int splice = (int) (width * value / 100) * BYTES_PER_COLUMN;
        byte[] full = Arrays.copyOf(sliderBits.full(), Math.min(splice, sliderBits.full().length));
        byte[] empty = splice < sliderBits.empty().length
                ? Arrays.copyOfRange(sliderBits.empty(), splice, sliderBits.empty().length) : new byte[0];
        byte[] bits = Arrays.copyOf(full, full.length + empty.length);
        System.arraycopy(empty, 0, bits, full.length, empty.length);
        return Optional.of(bits);
    }

    /**
     * Perl: Slim::Display::Graphics::symbols($line) — the font code of a symbol name.
     * TODO Perl: the replacement of the symbol and command markers inside a line
     */
    @Override
    public String symbols(String name) {
        if (name == null) return null;
        return FONT_SYMBOLS.getOrDefault(name, name);
    }

    /** Identifies the hardware display model, e.g. "graphic-320x32". Perl: vfdmodel() */
    @Override
    public String vfdmodel() {
        return "graphic-" + getWidth() + "x" + getHeight();
    }

    @Override
    public int fontChars(String font) {
        return context.fonts().font(font).map(bmp -> bmp.glyphs().size()).orElse(0);
    }
}
