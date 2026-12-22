package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.util.List;

/**
 * Perl: an entry of @modes in Slim::Display::Squeezebox2 / Boom / Transporter — one playing display mode.
 *
 * @param desc     the string tokens of the description (Perl: desc)
 * @param bar      show the progress bar (Perl: bar, -1 = reversed)
 * @param secs     show the song time (Perl: secs, 1 = elapsed, -1 = remaining)
 * @param width    the width for the text (Perl: width — less when the visualizer is on the right)
 * @param fullness show the buffer fullness (Perl: fullness)
 * @param clock    show the clock (Perl: clock)
 * @param params   the visualizer params of the 'visu' frame (Perl: params)
 */
public record DisplayMode(List<String> desc, int bar, int secs, int width, boolean fullness, boolean clock, int[] params) {

    public DisplayMode(List<String> desc, int bar, int secs, int width, int[] params) {
        this(desc, bar, secs, width, false, false, params);
    }
}
