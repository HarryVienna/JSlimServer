package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.DoubleConsumer;

/**
 * The scrolling of a line too long for one screen of a graphic display (Perl: Slim::Display::Display scrollInit,
 * scrollUpdate, scrollUpdateBackground, scrollStop and Graphics::scrollUpdateDisplay; scrollState and scrollData per
 * screen). A player that scrolls itself gets the columns to scroll (grfs) and the screen behind them (grfg), both with
 * the number of the screen; for the others the server moves the line one step at a time and sends each screen (grfe at
 * the offset of the screen, Perl: scrollHeader). Runs in the player's mailbox like the display.
 * A line that runs to its end (Perl: scrollonceend, scrollMode 3) tells the display when it got there.
 */
final class Scroller {

    /** Perl: scrollState — 0 not scrolling, 1 server side, 3 client side (2 is the ticker) */
    enum State { NONE, SERVER, CLIENT }

    /**
     * How to scroll (Perl: the client prefs scrollPause, scrollRate, scrollPixels — or their …Double in single line
     * mode — and the scroll once of scrollMode 1)
     *
     * @param pause   seconds before the line runs and between the runs
     * @param rate    seconds per step
     * @param pixels  columns per step
     * @param once    the line runs once and stops (Perl: scrollonce)
     * @param toEnd   ... and then the display is told, which ends its message (Perl: scrollonceend)
     */
    record Params(double pause, double rate, int pixels, boolean once, boolean toEnd) {
    }

    /** Perl: split up into normal max grf size */
    private static final int GRF_SIZE = 1280;
    /** Perl: don't exceed max width the firmware can handle (10 screen widths) */
    private static final int MAX_SCREENS = 10;

    /** Perl: $screenNo — 1, or 2 on the Transporter */
    private final int screen;
    /** Perl: scrollHeader — the offset of the screen in the frame buffer (0, 640 for screen 2 of the Transporter) */
    private final short offsetOfScreen;
    private final BiConsumer<String, byte[]> send;
    private final BiFunction<Runnable, Long, ScheduledFuture<?>> schedule;
    /** Told with the pause (s) when a line that runs to its end got there (Perl: scrollonceend) */
    private final DoubleConsumer ranToEnd;

    private State state = State.NONE;
    /** Perl: scrollonceend */
    private boolean toEnd;
    private Frame.Scroll scroll;
    private byte[] background;
    private int overlayStart;
    private int end;
    private int offset;
    private int shift;
    private double pauseInt;
    private double refreshInt;
    private double pauseUntil;
    private double refreshTime;
    private boolean paused;
    /** Perl: scrollonce — 0 runs again, 1 once, 2 the run has reached its end */
    private int once;
    /** Perl: inhibitsaver — no screensaver before the end of the first run */
    private boolean inhibitSaver;
    private ScheduledFuture<?> timer;

    /**
     * @param screen         the number of the screen (1, 2)
     * @param offsetOfScreen where the screen starts in the frame buffer (grfe)
     * @param send           sends a frame to the player (op, payload)
     * @param schedule       a timer in the player's mailbox (task, delay in ms)
     * @param ranToEnd       told with the pause (s) when a line that runs to its end got there
     */
    Scroller(int screen, short offsetOfScreen, BiConsumer<String, byte[]> send,
             BiFunction<Runnable, Long, ScheduledFuture<?>> schedule, DoubleConsumer ranToEnd) {
        this.screen = screen;
        this.offsetOfScreen = offsetOfScreen;
        this.send = send;
        this.schedule = schedule;
        this.ranToEnd = ranToEnd;
    }

    State state() {
        return state;
    }

    /** Whether the line is the one already scrolling (Perl: no newscroll — same scrolling text, maybe new background) */
    boolean scrolls(Frame.Scroll line) {
        return state != State.NONE && scroll.line() == line.line() && scroll.direction() == line.direction()
                && Arrays.equals(scroll.bits(), line.bits());
    }

    /**
     * Perl: scrollInit — the line of the frame runs over its screen: on the player if it scrolls itself
     * ({@code client}), else stepped by the server
     */
    void start(Frame frame, Params params, boolean client) {
        stop();
        scroll = frame.scroll();
        background = frame.bits();
        overlayStart = scroll.overlayStart();
        end = scroll.end();
        offset = scroll.start();
        shift = params.pixels() * GraphicsDisplay.BYTES_PER_COLUMN * scroll.direction();
        pauseInt = params.pause();
        refreshInt = params.rate();
        double start = now() + Math.max(params.pause(), 0.5);
        pauseUntil = start;
        refreshTime = start;
        paused = false;
        once = params.once() || params.toEnd() ? 1 : 0;
        toEnd = params.toEnd();
        inhibitSaver = true;

        if (client) {
            state = State.CLIENT;
            sendScroll(params, frame.bits().length);
            sendBackground();
        } else {
            state = State.SERVER;
            step();
        }
    }

    /** Perl: scrollUpdateBackground — a new screen behind the same scrolling line */
    void background(Frame frame) {
        background = frame.bits();
        overlayStart = frame.scroll().overlayStart();
        if (state == State.CLIENT) {
            sendBackground();
        } else if (paused) {
            // force update of screen for if paused, otherwise rely on scrolling to update
            sendScreen();
        }
    }

    /** Perl: scrollStop */
    void stop() {
        if (timer != null) timer.cancel(false);
        timer = null;
        state = State.NONE;
        scroll = null;
        background = null;
    }

    /** Perl: clientAnimationComplete with ANIM_SCREEN_1 — the player's first run has ended */
    void firstRunEnded() {
        inhibitSaver = false;
    }

    /**
     * Perl: clientAnimationComplete with ANIM_SCROLL_ONCE — the player's run once has ended; a line that runs to its
     * end tells the display
     */
    void onceEnded() {
        inhibitSaver = false;
        if (state == State.CLIENT && toEnd) ranToEnd.accept(pauseInt);
    }

    /** Perl: inhibitSaver — scrollState(1) == 1 && scrollData(1)->{inhibitsaver}: the server's first run */
    boolean inhibitsSaver() {
        return state == State.SERVER && inhibitSaver;
    }

    // ── The player scrolls ───────────────────────────────────────────────────────────────────────────────────────

    /**
     * Perl: scrollInit — the columns to scroll as grfs frames (pack 'ccNNnnn': screen, direction 1 left / 2 right,
     * pause and rate in ms, pixels, once, the end in columns; then the offset of the part), at most ten screens
     */
    private void sendScroll(Params params, int screenBytes) {
        byte[] bits = scroll.bits();
        int maxWidth = screenBytes * MAX_SCREENS;
        if (bits.length > maxWidth) {
            bits = Arrays.copyOf(bits, maxWidth);
            end = maxWidth - screenBytes;
        }
        for (int at = 0; at < bits.length; at += GRF_SIZE) {
            int length = Math.min(GRF_SIZE, bits.length - at);
            ByteBuffer frame = ByteBuffer.allocate(18 + length);
            frame.put((byte) screen);
            frame.put((byte) (scroll.direction() == 1 ? 1 : 2));
            frame.putInt((int) (params.pause() * 1000));
            frame.putInt((int) (params.rate() * 1000));
            frame.putShort((short) params.pixels());
            frame.putShort((short) once);
            frame.putShort((short) (end / 4));
            frame.putShort((short) at);
            frame.put(bits, at, length);
            send.accept("grfs", frame.array());
        }
    }

    /** Perl: the background frame grfg (pack 'nn': screen, the width of the scrolling area in columns; the screen) */
    private void sendBackground() {
        ByteBuffer frame = ByteBuffer.allocate(4 + background.length);
        frame.putShort((short) screen);
        frame.putShort((short) (overlayStart / 4));
        frame.put(background);
        send.accept("grfg", frame.array());
    }

    // ── The server scrolls ───────────────────────────────────────────────────────────────────────────────────────

    /** Perl: scrollUpdate — sends the screen, moves the line one step (or pauses) and sets the next step */
    private void step() {
        timer = null;
        if (state != State.SERVER) return;
        sendScreen();

        double timenow = now();
        if (timenow < pauseUntil) {
            // called during pause phase - don't scroll
            paused = true;
            refreshTime = pauseUntil;
        } else {
            // update refresh time and skip frame if running behind actual timenow
            do {
                offset += shift;
                refreshTime += refreshInt;
            } while (refreshTime < timenow);

            paused = false;
            if (scroll.direction() == 1 && offset >= end || scroll.direction() == -1 && offset <= end) {
                if (once > 0) {
                    offset = end;
                    if (once == 1) {
                        // finished scrolling at next scrollUpdate
                        once = 2;
                    } else {
                        // transition to permanent scroll pause state
                        offset = scroll.start();
                        paused = true;
                        inhibitSaver = false;
                        // schedule endAnimaton to kill off scrolling and display new screen
                        if (toEnd) ranToEnd.accept(pauseInt);
                        return;
                    }
                } else if (pauseInt > 0) {
                    offset = scroll.start();
                    pauseUntil = refreshTime + pauseInt;
                    inhibitSaver = false;
                } else {
                    offset = scroll.start();
                    inhibitSaver = false;
                }
            }
        }
        timer = schedule.apply(this::step, Math.max(0, (long) ((refreshTime - timenow) * 1000)));
    }

    /**
     * Perl: Graphics::scrollUpdateDisplay — the screen OR the part of the line at the offset, as grfe with the
     * scroll header (the offset of the screen, cut)
     */
    private void sendScreen() {
        byte[] bits = scroll.bits();
        byte[] part;
        if (scroll.direction() == 1 || offset >= 0) {
            part = range(bits, offset, overlayStart);
        } else {
            byte[] left = range(background, 0, -offset);
            byte[] right = range(bits, 0, overlayStart + offset);
            part = Arrays.copyOf(left, left.length + right.length);
            System.arraycopy(right, 0, part, left.length, right.length);
        }
        byte[] screen = Arrays.copyOf(background, Math.max(background.length, part.length));
        for (int i = 0; i < part.length; i++) screen[i] |= part[i];

        ByteBuffer frame = ByteBuffer.allocate(4 + screen.length);
        frame.putShort(offsetOfScreen);
        frame.put(Transition.CUT.code);
        frame.put((byte) 0);
        frame.put(screen);
        send.accept("grfe", frame.array());
    }

    /** Perl: substr($bits, $from, $length) — what there is of it */
    private static byte[] range(byte[] bits, int from, int length) {
        if (from >= bits.length || length <= 0) return new byte[0];
        return Arrays.copyOfRange(bits, from, Math.min(bits.length, from + length));
    }

    private static double now() {
        return System.nanoTime() / 1e9;
    }
}
