package net.haraldkreuzer.jslimserver.core.slimproto.display;


import java.util.List;
import java.util.Set;

/**
 * Display driver for the Transporter — two 320×32 pixel screens.
 * Perl: Slim::Display::Transporter extends Slim::Display::Squeezebox2
 *
 * Screen 1 (UI/navigation): grfe offset = 0   — full 320px text (Perl: updateScreen of screen 1)
 * Screen 2:                 grfe offset = 640 — the lines of screen 2 ({@link Lines#screen2}, drawn by
 *                                               {@link Squeezebox2Display}); the firmware draws the visualizer
 *                                               chosen by the 'visu' frame (pref 'visualMode', default 2 = analog
 *                                               needle VU meter)
 */
public class TransporterDisplay extends Squeezebox2Display {

    // ── Screen 2 visualizer modes ─────────────────────────────────────────
    //
    // Mirrors Perl: Slim::Display::Transporter @visualizers (indices 0..5).
    // VU meter format:      { type, stereo, style, left_x, left_w, right_x, right_w }
    // Spectrum format:      { type, stereo, bw, preemph, left_x, left_w, orient, barW, barSp, clip, barI, capI,
    //                                                    right_x, right_w, orient, barW, barSp, clip, barI, capI }
    // stereo=0: two channels; style: 0=digital bars, 1=analog needle.
    // Positions are in combined-framebuffer columns (screen 2 starts at 320).
    //
    private static final int[][] VISUALIZERS = {
        { VISUALIZER_NONE },                                                          // 0: off
        { VISUALIZER_NONE },                                                          // 1: extended text (off on screen 2)
        { VISUALIZER_VUMETER,  0, 1, 320, 160, 480, 160 },                           // 2: analog VU (default)
        { VISUALIZER_VUMETER,  0, 0, 340, 130, 490, 130 },                           // 3: digital VU
        { VISUALIZER_SPECTRUM, 0, 0, 0x10000, 320, 160, 0, 4, 1, 1, 1, 3,
                                               480, 160, 1, 4, 1, 1, 1, 3 },         // 4: spectrum
        { VISUALIZER_SPECTRUM, 0, 0, 0x10000, 320, 160, 0, 4, 1, 1, 1, 1,
                                               480, 160, 1, 4, 1, 1, 1, 1 },         // 5: spectrum + extended text
    };

    /** Perl: @modes in Slim::Display::Transporter (screen 1: text, progress bar, time — no visualizer) */
    private static final DisplayMode[] TRANSPORTER_MODES = {
        new DisplayMode(List.of("BLANK"), 0, 0, 320, NONE_PARAMS),                                   // mode 0
        new DisplayMode(List.of("PROGRESS_BAR"), 1, 0, 320, NONE_PARAMS),                            // mode 1
        new DisplayMode(List.of("PROGRESS_BAR", "AND", "ELAPSED"), 1, 1, 320, NONE_PARAMS),          // mode 2
        new DisplayMode(List.of("PROGRESS_BAR", "AND", "REMAINING"), 1, -1, 320, NONE_PARAMS),       // mode 3
        new DisplayMode(List.of("ELAPSED"), 0, 1, 320, NONE_PARAMS),                                 // mode 4
        new DisplayMode(List.of("REMAINING"), 0, -1, 320, NONE_PARAMS),                              // mode 5
        new DisplayMode(List.of("SETUP_SHOWBUFFERFULLNESS"), 1, 0, 320, true, false, NONE_PARAMS),   // mode 6
        new DisplayMode(List.of("CLOCK"), 0, 0, 320, false, true, NONE_PARAMS),                      // mode 7
    };

    /** Perl: Transporter hasScreen2 { 1 } — two physical screens */
    public TransporterDisplay(DisplayContext context) {
        super(context, true);
    }

    @Override
    protected DisplayMode[] getDisplayModes() { return TRANSPORTER_MODES; }

    // ── Screen 1 text width ───────────────────────────────────────────────

    /**
     * Screen 1 always uses the full 320px — the visualizer lives on screen 2,
     * not on screen 1, so no text-area reduction is needed here.
     * Perl: Slim::Display::Transporter::displayWidth() always returns 320.
     */
    @Override
    public int displayWidth() {
        return getWidth();   // 320 — full screen 1 width
    }

    // ── Visualizer frame for screen 2 ────────────────────────────────────

    /**
     * Perl: Transporter::showVisualizer — screen 2 shows the visualizer while the player is on, also stopped (the
     * meters at rest), but not for a digital input ("turn off visualizer if we're playing a digital input"; the
     * engine is formally stopped then, so neither playing nor stopped tells it)
     */
    @Override
    protected boolean showVisualizer() {
        return settings().power().on() && !player.playsInput();
    }

    /**
     * Send the visualizer config for screen 2, chosen by the 'visualMode' preference.
     * Perl: Slim::Display::Transporter::visualizerParams()
     *   $visu = visualModes[visualMode];
     *   $visu = 0 if !showVisualizer();
     *   return $visualizers[$visu]{params};
     */
    @Override
    protected void sendVisuFrame() {
        if (!showVisualizer()) {
            sendVisu(new int[]{ VISUALIZER_NONE });
            return;
        }
        int visuIdx = visualizer();
        if (visuIdx < 0 || visuIdx >= VISUALIZERS.length) visuIdx = 2;
        sendVisu(VISUALIZERS[visuIdx]);
    }

    /** Perl: $cprefs->get('visualModes')->[ $cprefs->get('visualMode') ] — the index into @visualizers; -1 if none */
    private int visualizer() {
        var visualizer = settings().display().visualizer();
        return visualizer.current() < visualizer.available().size()
                ? visualizer.available().get(visualizer.current()) : -1;
    }

    /** Perl: the desc of @visualizers */
    private static final List<List<String>> VISUALIZER_DESC = List.of(
            List.of("BLANK"),
            List.of("VISUALIZER_EXTENDED_TEXT"),
            List.of("VISUALIZER_ANALOG_VUMETER"),
            List.of("VISUALIZER_DIGITAL_VUMETER"),
            List.of("VISUALIZER_SPECTRUM_ANALYZER"),
            List.of("VISUALIZER_SPECTRUM_ANALYZER", "AND", "VISUALIZER_EXTENDED_TEXT"));

    /** Perl: visualizerModes */
    @Override
    public List<List<String>> visualizerModes() {
        return VISUALIZER_DESC;
    }

    /** Perl: @visualizers with text => 1 — extended text (1) and the spectrum analyzer with extended text (5) */
    private static final Set<Integer> EXTENDED_TEXT = Set.of(1, 5);

    /** Perl: Transporter::showExtendedText — screen 2 shows text in the visualizer modes with text */
    @Override
    public boolean showExtendedText() {
        return EXTENDED_TEXT.contains(visualizer());
    }
}
