package net.haraldkreuzer.jslimserver.core.slimproto.display;


import java.util.List;

/**
 * Display for the Logitech Boom — 160x32 pixels.
 * Perl: Slim::Display::Boom extends Slim::Display::Squeezebox2
 *
 * Overrides the display mode table with Boom-specific pixel positions.
 * 12 modes total (0-11), 0-10 exposed by default.
 * Unlike Squeezebox2 (12 modes, 0-11 exposed), Boom has only one VU mode (no VU+time variants)
 * and exposes CLOCK (mode 10) instead.
 */
public class BoomDisplay extends Squeezebox2Display {

    public static final int WIDTH = 160;

    // ── Boom-specific visualizer parameters (160px screen) ───────────────
    // Perl: Slim::Display::Boom @modes — exact values from Perl source
    //
    // VU small: two 6px channels at x=146 and x=154, text area=145px
    private static final int[] BOOM_VU_PARAMS =
            { VISUALIZER_VUMETER, 0, 0, 146, 6, 154, 6 };

    // Spectrum small: mono, 16px wide at x=146, barW=2, text area=145px
    private static final int[] BOOM_SPEC_SMALL_PARAMS =
            { VISUALIZER_SPECTRUM, 1, 1, 0x10000, 146, 16, 0, 2, 0, 0, 1, 3 };

    // Spectrum full: stereo, left 0..79, right 81..160, barW=3
    private static final int[] BOOM_SPEC_FULL_PARAMS =
            { VISUALIZER_SPECTRUM, 0, 0, 0x10000, 0, 80, 0, 3, 1, 1, 1, 1,
                                   81, 80, 1, 3, 1, 1, 1, 1 };

    // Perl: @modes in Slim::Display::Boom (playingDisplayModes => [0..10]; 11 = BUFFER_FULLNESS hidden)
    private static final DisplayMode[] BOOM_MODES = {
        new DisplayMode(List.of("BLANK"), 0, 0, 160, NONE_PARAMS),                                                         // mode 0
        new DisplayMode(List.of("PROGRESS_BAR"), 1, 0, 160, NONE_PARAMS),                                                  // mode 1
        new DisplayMode(List.of("ELAPSED"), 0, 1, 160, NONE_PARAMS),                                                       // mode 2
        new DisplayMode(List.of("REMAINING"), 0, -1, 160, NONE_PARAMS),                                                    // mode 3
        new DisplayMode(List.of("VISUALIZER_VUMETER_SMALL"), 0, 0, 145, BOOM_VU_PARAMS),                                   // mode 4
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER_SMALL"), 0, 0, 145, BOOM_SPEC_SMALL_PARAMS),                 // mode 5
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER"), 0, 0, 160, BOOM_SPEC_FULL_PARAMS),                        // mode 6
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER", "AND", "PROGRESS_BAR"), 1, 0, 160, BOOM_SPEC_FULL_PARAMS), // mode 7
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER", "AND", "ELAPSED"), 0, 1, 160, BOOM_SPEC_FULL_PARAMS),      // mode 8
        new DisplayMode(List.of("VISUALIZER_SPECTRUM_ANALYZER", "AND", "REMAINING"), 0, -1, 160, BOOM_SPEC_FULL_PARAMS),   // mode 9
        new DisplayMode(List.of("CLOCK"), 0, 0, 160, false, true, NONE_PARAMS),                                            // mode 10
        new DisplayMode(List.of("SETUP_SHOWBUFFERFULLNESS"), 0, 0, 160, true, false, NONE_PARAMS),                         // mode 11
    };

    public BoomDisplay(DisplayContext context) {
        super(context);
    }

    @Override
    protected DisplayMode[] getDisplayModes() { return BOOM_MODES; }

    @Override
    public int getWidth() {
        return WIDTH;
    }

    /** Perl: Display::Boom string — the abbreviation of the token if there is one (the screen is 160 pixels wide) */
    @Override
    public String string(String token) {
        return context.translations().exists(token + "_ABBR") ? super.string(token + "_ABBR") : super.string(token);
    }
}
