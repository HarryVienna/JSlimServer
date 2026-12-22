package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;

/**
 * The display of the Squeezebox 2 and 3, 320×32 pixels (Perl: Slim::Display::Squeezebox2): renders the lines with the
 * LMS fonts ({@link Renderer}) and sends the columns as a grfe frame; the firmware draws the visualizer beside the
 * text, the transitions and the bumps. A line too long scrolls ({@link Scroller}). The Transporter has a second screen
 * at offset 640 (Perl: Slim::Display::Transporter), drawn the same way when the lines bring one.
 */
public class Squeezebox2Display extends GraphicsDisplay {

    public static final int WIDTH  = 320;
    public static final int HEIGHT = 32;

    /** Perl: Transporter::updateScreen — screen 2 starts at this offset of the frame buffer */
    private static final short SCREEN_2_OFFSET = 640;

    private final Screen screen1;
    /** The second screen of the Transporter; null on the others */
    private final Screen screen2;
    /** Perl: lastVisMode — the visualizer last sent */
    private int[] lastVisu;

    public Squeezebox2Display(DisplayContext context) {
        this(context, false);
    }

    /** @param withScreen2 the display has a second screen (the Transporter) */
    protected Squeezebox2Display(DisplayContext context, boolean withScreen2) {
        super(context);
        screen1 = new Screen(1, (short) 0);
        screen2 = withScreen2 ? new Screen(2, SCREEN_2_OFFSET) : null;
    }

    /** Perl: hasScreen2 — 1 on the Transporter, 0 on the others */
    @Override
    public boolean hasScreen2() {
        return screen2 != null;
    }

    /**
     * One screen of the display (Perl: screen1, screen2 of the render cache; scrollState, scrollData per screen): the
     * lines it shows, the frame last sent and the scrolling of its line too long
     */
    private final class Screen {

        final int number;
        final short offset;
        final Scroller scroller;
        /** The lines on the screen (Perl: the render cache) — the bumps animate them */
        Lines lines;
        /** The screen last sent: only a changed screen is sent again (Perl: $screen->{changed}) */
        Frame sent;

        Screen(int number, short offset) {
            this.number = number;
            this.offset = offset;
            this.scroller = new Scroller(number, offset, player::send, Squeezebox2Display.this::schedule,
                    Squeezebox2Display.this::lineRanToEnd);
        }

        /** Perl: screenBytes($screenNo) / 4 — screen 1 beside the visualizer, screen 2 the whole width */
        int width() {
            return number == 1 ? displayWidth() : getWidth();
        }

        /** Perl: render without scrolling (push, bump) */
        Frame render() {
            return renderer().render(lines, vfdmodel(), fonts(), width());
        }

        boolean changed(Frame frame) {
            return sent == null || sent.scroll() != null || !Arrays.equals(sent.bits(), frame.bits());
        }

        /**
         * Perl: Display::update for one screen after render($parts, $scroll): a changed screen (updateScreen), a line
         * too long scrolls (scrollInit), the same scrolling line gets the new screen behind it (scrollUpdateBackground)
         */
        void update(Lines lines) {
            update(lines, false);
        }

        /** ... toEnd: a line too long runs once to its end, then the display is told (Perl: scrollMode 3) */
        void update(Lines lines, boolean toEnd) {
            this.lines = lines;
            if (!player.connected()) {
                // Unlike Perl, which draws and scrolls on while sendFrame drops the frames of a disconnected player:
                // nothing is drawn and no line scrolls, the reconnect draws the screen anew (resetDisplay)
                scroller.stop();
                sent = null;
                return;
            }
            PlayerSettings.Display.Scrolling prefs = settings().display().scrolling();
            boolean single = linesPerScreen() == 1;
            int pixels = single ? prefs.pixelsDouble() : prefs.pixels();
            // Perl: scrollMode 0 scrolls always, 1 once and stop, 2 not at all, 3 once to the end and end
            Renderer.Scrolling scrolling = toEnd ? Renderer.Scrolling.TO_END
                    : prefs.mode() == 2 ? Renderer.Scrolling.NONE : Renderer.Scrolling.WRAPPED;
            Frame frame = renderer().render(lines, vfdmodel(), fonts(), width(), scrolling, pixels);
            boolean changed = changed(frame);

            if (frame.scroll() == null) {
                // no scrolling required
                if (scroller.state() != Scroller.State.NONE) scroller.stop();
                if (changed) drawFrameBuf(frame.bits(), Transition.CUT.code, (byte) 0, offset);
                else sendVisuFrame();   // Perl: check to see if visualiser has changed even if screen display has not
            } else if (!scroller.scrolls(frame.scroll())) {
                // not scrolling, or a new line: start scrolling (Perl: Squeezebox2::scrollInit updates the visualizer)
                sendVisuFrame();
                scroller.start(frame, new Scroller.Params(single ? prefs.pauseDouble() : prefs.pause(),
                        single ? prefs.rateDouble() : prefs.rate(), pixels, !toEnd && prefs.mode() == 1, toEnd),
                        player.profile().has(DeviceProfile.Feature.SCROLLING));
            } else {
                // same scrolling text, possibly new background (Perl: Squeezebox2::scrollUpdateBackground)
                sendVisuFrame();
                if (!Arrays.equals(sent.bits(), frame.bits())) scroller.background(frame);
            }
            sent = frame;
        }

        /** Perl: resetDisplay — a fresh render cache, no scrolling */
        void reset() {
            sent = null;
            scroller.stop();
        }
    }

    /**
     * Perl: Squeezebox2::resetDisplay (Transporter::resetDisplay: both screens) — a fresh render cache (the next
     * screen is sent whatever it shows) and no animation; at the creation and at each reconnect of the player
     */
    @Override
    public void resetDisplay() {
        screen1.reset();
        if (screen2 != null) screen2.reset();
        lastVisu = null;
        killAnimation();
    }

    @Override public int getWidth()  { return WIDTH; }
    @Override public int getHeight() { return HEIGHT; }

    // ── Visualizer / display-mode table ──────────────────────────────────────
    // Perl: Slim::Display::Squeezebox2 — @modes array + visualizer() + displayWidth()

    static final int VISUALIZER_NONE     = 0;
    static final int VISUALIZER_VUMETER  = 1;
    static final int VISUALIZER_SPECTRUM = 2;

    // VU meter: stereo(0), digital(0), left=280px/18px wide, right=302px/18px wide
    private static final int[] VU_PARAMS =
            { VISUALIZER_VUMETER, 0, 0, 280, 18, 302, 18 };

    // Spectrum (small): mono, 280px start, 40px wide
    private static final int[] SPEC_SMALL_PARAMS =
            { VISUALIZER_SPECTRUM, 1, 1, 0x10000, 280, 40, 0, 4, 1, 0, 1, 3 };

    // Spectrum (full): stereo, two 160px panels
    private static final int[] SPEC_FULL_PARAMS =
            { VISUALIZER_SPECTRUM, 0, 0, 0x10000, 0, 160, 0, 4, 1, 1, 1, 1,
                                   160, 160, 1, 4, 1, 1, 1, 1 };

    static final int[] NONE_PARAMS = { VISUALIZER_NONE };

    /** Perl: @modes in Slim::Display::Squeezebox2 */
    private static final DisplayMode[] MODES = {
        new DisplayMode(List.of("BLANK"), 0, 0, 320, NONE_PARAMS),                                                         // mode 0
        new DisplayMode(List.of("ELAPSED"), 1, 1, 320, NONE_PARAMS),                                                       // mode 1
        new DisplayMode(List.of("REMAINING"), 1, -1, 320, NONE_PARAMS),                                                    // mode 2
        new DisplayMode(List.of("VISUALIZER_VUMETER_SMALL"), 0, 0, 278, VU_PARAMS),                                        // mode 3
        new DisplayMode(List.of("VISUALIZER_VUMETER_SMALL", "AND", "ELAPSED"), 1, 1, 278, VU_PARAMS),                      // mode 4
        new DisplayMode(List.of("VISUALIZER_VUMETER_SMALL", "AND", "REMAINING"), 1, -1, 278, VU_PARAMS),                   // mode 5
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER_SMALL"), 0, 0, 278, SPEC_SMALL_PARAMS),                      // mode 6
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER_SMALL", "AND", "ELAPSED"), 1, 1, 278, SPEC_SMALL_PARAMS),    // mode 7
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER_SMALL", "AND", "REMAINING"), 1, -1, 278, SPEC_SMALL_PARAMS), // mode 8
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER"), 0, 0, 320, SPEC_FULL_PARAMS),                             // mode 9
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER", "AND", "ELAPSED"), 1, 1, 320, SPEC_FULL_PARAMS),           // mode 10
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER", "AND", "REMAINING"), 1, -1, 320, SPEC_FULL_PARAMS),        // mode 11
        new DisplayMode(List.of("SETUP_SHOWBUFFERFULLNESS"), 1, 0, 320, true, false, NONE_PARAMS),                         // mode 12
        new DisplayMode(List.of("CLOCK"), 0, 0, 320, false, true, NONE_PARAMS),                                            // mode 13
    };

    /**
     * Returns the display mode table used for visualizer layout.
     * Subclasses (Boom, Transporter) override with their own @modes.
     */
    protected DisplayMode[] getDisplayModes() { return MODES; }

    /** Perl: sub modes { return \@modes; } */
    @Override
    public List<DisplayMode> modes() { return List.of(getDisplayModes()); }

    /** Perl: sub nmodes { return $#modes; } */
    @Override
    public int nmodes() { return getDisplayModes().length - 1; }


    /**
     * Perl: Squeezebox2::showVisualizer — the always-on visualizer while playing or when showing Now Playing.
     * TODO Perl: the visu mode parameter of the screen (Perl: !defined($client->modeParam('visu')) in displayWidth)
     */
    protected boolean showVisualizer() {
        return player.playback().map(Playback::isPlaying).orElse(false) || "playlist".equals(screenMode());
    }

    /** Perl: $cprefs->get('playingDisplayModes')->[ $cprefs->get('playingDisplayMode') ] — the index into @modes */
    protected int playingDisplayModeIndex() {
        var playing = settings().display().playing();
        return playing.current() < playing.available().size() ? playing.available().get(playing.current()) : 0;
    }

    /**
     * Perl: Squeezebox2::displayWidth — the width of the text: the full screen, or the width of the playing display
     * mode while its visualizer is shown (e.g. 278 beside the small VU meter)
     */
    @Override
    public int displayWidth() {
        if (!showVisualizer()) return getWidth();
        int modeIdx = playingDisplayModeIndex();
        DisplayMode[] modes = getDisplayModes();
        if (modeIdx < 0 || modeIdx >= modes.length) return getWidth();
        return modes[modeIdx].width();
    }

    /**
     * Send the 'visu' slimproto frame that tells the firmware which visualizer
     * to render and where (pixel position / width for each channel).
     * Perl: Squeezebox2::visualizer() — pack("CC N*", type, count, params…)
     */
    protected void sendVisuFrame() {
        int[] params;
        if (!showVisualizer()) {
            params = new int[]{ VISUALIZER_NONE };
        } else {
            int modeIdx = playingDisplayModeIndex();
            DisplayMode[] modes = getDisplayModes();
            if (modeIdx < 0 || modeIdx >= modes.length) modeIdx = 0;
            params = modes[modeIdx].params();
        }
        sendVisu(params);
    }

    /**
     * Pack and send a 'visu' slimproto frame from a raw params array.
     * Extracted so subclasses (TransporterDisplay) can call it with custom params
     * without duplicating the ByteBuffer packing logic.
     * Perl: Squeezebox2::visualizer() — pack("CC N*", type, count, params…); only if the visualizer changed (Perl:
     * lastVisMode — a visu frame makes the player restart its scrolling)
     */
    protected void sendVisu(int[] params) {
        if (Arrays.equals(params, lastVisu)) return;
        lastVisu = params;
        int which = params[0];
        int count = params.length - 1;
        ByteBuffer buf = ByteBuffer.allocate(2 + count * 4);
        buf.order(ByteOrder.BIG_ENDIAN);
        buf.put((byte) which);
        buf.put((byte) count);
        for (int i = 1; i < params.length; i++) {
            buf.putInt(params[i]);
        }
        player.send("visu", buf.array());
    }

    // ── Rendering — Perl: Slim::Display::Graphics::render, Squeezebox2::updateScreen ───

    /**
     * Perl: Display::update after its checks — render($parts, $scroll) and each screen to the player (see
     * {@link Screen#update}); screen 2 only if the lines bring one. With a transition the player animates the lines
     * without scrolling (Perl: pushLeft, pushRight, pushUp, pushDown — up and down move the rows of line 1, the extent
     * of its font); the scrolling starts with the update after the ANIC.
     */
    @Override
    public void render(Lines lines) {
        render(lines, false);
    }

    @Override
    protected void render(Lines lines, boolean scrollToEnd) {
        boolean withScreen2 = screen2 != null && lines.screen2 != null;
        if (lines.transition != Transition.CUT) {
            screen1.lines = lines;
            if (withScreen2) screen2.lines = lines.screen2;
            pushBumpAnimate(lines.transition,
                    lines.transition == Transition.PUSH_UP || lines.transition == Transition.PUSH_DOWN);
            return;
        }
        screen1.update(lines, scrollToEnd);
        if (withScreen2) screen2.update(lines.screen2, scrollToEnd);
    }

    @Override
    protected Lines screen2Lines() {
        return screen2 != null && screen2.lines != null ? screen2.lines : Lines.empty();
    }

    @Override
    protected void renderScreen2(Lines lines) {
        renderScreen2(lines, false);
    }

    @Override
    protected void renderScreen2(Lines lines, boolean scrollToEnd) {
        if (screen2 != null) screen2.update(lines, scrollToEnd);
    }

    /** Perl: $display->scrollData() — of screen 1 */
    @Override
    protected boolean scrolling() {
        return screen1.scroller.state() != Scroller.State.NONE;
    }

    /** Perl: scrollStop($screenNo) with the default screen 1 of killAnimation */
    @Override
    protected void scrollStop() {
        screen1.scroller.stop();
    }

    @Override
    protected boolean firstScroll() {
        return screen1.scroller.inhibitsSaver();
    }

    // ── Push / Bump animations — Perl: Slim::Display::Squeezebox2 ────────────

    /**
     * Core push/bump animation dispatcher.
     * Perl: Squeezebox2::pushBumpAnimate($render, $trans, $param)
     *   1. killAnimation() — cancel any pending server-side animation
     *   2. animateState = 1 — client-side animation now in progress
     *   3. updateMode = 1   — block mode updates during animation
     *   4. send grfe frame with the requested transition
     * Perl: Transporter::pushBumpAnimate — if both screens changed, one frame over both; if only screen 2 changed,
     * screen 2 alone; else screen 1, and the periodic updates of screen 2 go on (screen2updateOK)
     */
    private void pushBumpAnimate(Transition transition, boolean vertical) {
        if (screen1.lines == null) return;
        // Perl: render($end) or render($display->renderCache()) — without scrolling, the line too long cut off
        Frame frame1 = screen1.render();
        Frame frame2 = screen2 != null && screen2.lines != null ? screen2.render() : null;
        boolean changed1 = screen1.changed(frame1);
        boolean changed2 = frame2 != null && screen2.changed(frame2);

        if (changed1 && changed2) {
            // animate both screens
            screen2.scroller.stop();
            killAnimation();
            byte[] both = Arrays.copyOf(frame1.bits(), frame1.bits().length + frame2.bits().length);
            System.arraycopy(frame2.bits(), 0, both, frame1.bits().length, frame2.bits().length);
            drawFrameBuf(both, transition.code, vertical ? (byte) frame1.extent() : 0);
            screen1.sent = frame1;
            screen2.sent = frame2;
        } else if (changed2) {
            // animate screen 2 only
            screen2.scroller.stop();
            killAnimation();
            drawFrameBuf(frame2.bits(), transition.code, vertical ? (byte) frame2.extent() : 0, SCREEN_2_OFFSET);
            screen2.sent = frame2;
        } else {
            // animate screen 1 only
            killAnimation();
            drawFrameBuf(frame1.bits(), transition.code, vertical ? (byte) frame1.extent() : 0);
            screen1.sent = frame1;
            if (screen2 != null) screen2updateOK = true;
        }
        animateState = 1;
        updateMode   = 1;
    }

    /** Perl: bumpLeft → pushBumpAnimate(render, 'L') */
    @Override
    public void bumpLeft() {
        pushBumpAnimate(Transition.BUMP_LEFT, false);
    }

    /** Perl: bumpRight → pushBumpAnimate(render, 'R') */
    @Override
    public void bumpRight() {
        pushBumpAnimate(Transition.BUMP_RIGHT, false);
    }

    /**
     * Perl: bumpUp → pushBumpAnimate(render, 'D', extent)
     * Note: bumpUp (can't scroll up further) → content briefly moves DOWN → 'D' = BUMP_DOWN
     */
    @Override
    public void bumpUp() {
        pushBumpAnimate(Transition.BUMP_DOWN, true);
    }

    /**
     * Perl: bumpDown → pushBumpAnimate(render, 'U', extent)
     * Note: bumpDown (can't scroll down further) → content briefly moves UP → 'U' = BUMP_UP
     */
    @Override
    public void bumpDown() {
        pushBumpAnimate(Transition.BUMP_UP, true);
    }

    // ANIC flag bits — Perl: Slim::Display::Squeezebox2
    private static final int ANIM_TRANSITION  = 0x01;
    private static final int ANIM_SCROLL_ONCE = 0x02;
    private static final int ANIM_SCREEN_1    = 0x04;
    private static final int ANIM_SCREEN_2    = 0x08;

    /**
     * Called when the player sends ANIC (animation complete).
     * Perl: Slim::Display::Squeezebox2::clientAnimationComplete()
     */
    @Override
    public void clientAnimationComplete(ByteBuffer data) {
        // Perl: my $flags = unpack 'c', $$data_ref — undef (= 0) if buffer empty
        int flags = data.hasRemaining() ? data.get(data.position()) & 0xff : 0;
        // for players with client side scrolling, flags are:
        // ANIM_TRANSITION (0x01) - transition animation has finished (previous use of ANIC)
        // ANIM_SCREEN_1 (0x04)                           - end of first scroll on screen 1
        // ANIM_SCREEN_2 (0x08)                           - end of first scroll on screen 2
        // ANIM_SCROLL_ONCE (0x02) | ANIM_SCREEN_1 (0x04) - end of scroll once on screen 1
        // ANIM_SCROLL_ONCE (0x02) | ANIM_SCREEN_2 (0x08) - end of scroll once on screen 2

        // Perl: if (!$display->client->hasScrolling || $flags & ANIM_TRANSITION)
        if (!player.profile().has(DeviceProfile.Feature.SCROLLING) || (flags & ANIM_TRANSITION) != 0) {
            // end of transition ANIC
            updateMode = 0;

            // process any deferred showBriefly — Perl: animateState == 7
            // TODO Perl: the deferred showBriefly (animateState 7)

            // Ensure scrolling is started by setting a timer to call update in 1.0 seconds
            // Perl: Slim::Utils::Timers::setTimer($display, time() + 1.0, \&update)
            animateState = 2;
            setAnimationTimer(schedule(this::refreshScreen, 1000));
        } else if ((flags & (ANIM_SCREEN_1 | ANIM_SCREEN_2)) != 0) {
            // process end of scroll once ANIC (from clients with native scrolling)
            Scroller scroller = (flags & ANIM_SCREEN_1) != 0 ? screen1.scroller
                    : screen2 != null ? screen2.scroller : null;
            if (scroller == null) return;
            // Perl: with scrollonceend endAnimation after the pause (scrollMode 3)
            if ((flags & ANIM_SCROLL_ONCE) != 0) scroller.onceEnded();
            else scroller.firstRunEnded();
        }
    }

    /** Perl: drawFrameBuf($bits, 0, $trans, $param) — screen 1 */
    protected void drawFrameBuf(byte[] bits, byte transitionCode, byte param) {
        drawFrameBuf(bits, transitionCode, param, (short) 0);
    }

    /**
     * Perl: drawFrameBuf($bits, $offset, $trans, $param) — the grfe frame: offset (0 screen 1, 640 screen 2 of the
     * Transporter), transition, parameter, the columns; then the visualizer (Perl: drawFrameBuf calls visualizer)
     */
    protected void drawFrameBuf(byte[] bits, byte transitionCode, byte param, short offset) {
        ByteBuffer buf = ByteBuffer.allocate(4 + bits.length);
        buf.order(ByteOrder.BIG_ENDIAN);
        buf.putShort(offset);
        buf.put(transitionCode);
        buf.put(param);
        buf.put(bits);
        player.send("grfe", buf.array());
        sendVisuFrame();
    }
}
