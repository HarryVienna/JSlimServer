package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.util.Map;

/**
 * What a screen shows (Perl: the display hash of a lines function — line, overlay and center per display line):
 * line0/line1 left, overlay0/overlay1 at the right of their line, center0/center1 centered. Symbols, bars and the
 * cursor are characters of the text, as in Perl ({@link Display#symbols}, {@link Display#sliderBar}, the symbol
 * "cursorpos"); the display renders them with its fonts — or with those the screen asks for on its display model
 * ({@link #fonts}). bits is a bitmap over the whole screen (Perl: bits, e.g. the
 * {@link GraphicsDisplay#simpleSliderBar}).
 * <p>
 * The lines are screen 1; {@link #screen2} those of the second screen of the Transporter (Perl: the parts at the top
 * are screen1, screen2 its own hash): null leaves screen 2 as it is, empty lines clear it.
 */
public final class Lines {

    /** Main text for the top area. */
    public final String line0;
    /** Main text for the bottom area. */
    public final String line1;
    /** Right-aligned overlay for the top area (e.g. counter "3 von 10"). */
    public final String overlay0;
    /** Right-aligned overlay for the bottom area (e.g. arrow "►"). */
    public final String overlay1;
    /** Perl: center[0] — text centered in the top area (e.g. the date of the DateTime screensaver). */
    public final String center0;
    /** Perl: center[1] — text centered in the bottom area (e.g. the time of the DateTime screensaver). */
    public final String center1;
    /** Perl: bits — the columns of a bitmap, 4 bytes (32 rows) each, combined with the rendered lines; or null */
    public final byte[] bits;
    /** Perl: fonts — the fonts per display model ("graphic-320x32", "graphic-160x32"); empty: the player's */
    public final Map<String, ScreenFonts> fonts;
    /** Perl: screen2 — the lines of the second screen of the Transporter; null: it stays as it is */
    public final Lines screen2;
    /** Animation transition. */
    public final Transition transition;

    public Lines(String line0, String overlay0, String line1, String overlay1, Transition transition) {
        this(line0, overlay0, line1, overlay1, null, null, null, Map.of(), null, transition);
    }

    private Lines(String line0, String overlay0, String line1, String overlay1, String center0, String center1,
                  byte[] bits, Map<String, ScreenFonts> fonts, Lines screen2, Transition transition) {
        this.line0 = line0;
        this.overlay0 = overlay0;
        this.line1 = line1;
        this.overlay1 = overlay1;
        this.center0 = center0;
        this.center1 = center1;
        this.bits = bits;
        this.fonts = Map.copyOf(fonts);
        this.screen2 = screen2;
        this.transition = transition != null ? transition : Transition.CUT;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Perl: {} — an empty screen */
    public static Lines empty() {
        return builder().build();
    }

    /** These lines to change some parts of (Perl: changing the hash of curLines) */
    public Builder toBuilder() {
        return builder().line0(line0).overlay0(overlay0).line1(line1).overlay1(overlay1).center0(center0)
                .center1(center1).bits(bits).fonts(fonts).screen2(screen2).transition(transition);
    }

    public static final class Builder {
        private String line0, overlay0, line1, overlay1, center0, center1;
        private byte[] bits;
        private Map<String, ScreenFonts> fonts = Map.of();
        private Lines screen2;
        private Transition transition = Transition.CUT;

        public Builder line0(String v)          { line0 = v;      return this; }
        public Builder overlay0(String v)       { overlay0 = v;   return this; }
        public Builder line1(String v)          { line1 = v;      return this; }
        public Builder overlay1(String v)       { overlay1 = v;   return this; }
        /** Perl: center[0] — centered text in the top area. */
        public Builder center0(String v)        { center0 = v;    return this; }
        /** Perl: center[1] — centered text in the bottom area. */
        public Builder center1(String v)        { center1 = v;    return this; }
        /** Perl: bits — a bitmap over the screen */
        public Builder bits(byte[] v)           { bits = v;       return this; }
        /** Perl: fonts — the fonts per display model */
        public Builder fonts(Map<String, ScreenFonts> v) { fonts = v; return this; }
        /** Perl: screen2 — the second screen of the Transporter; null leaves it as it is */
        public Builder screen2(Lines v)         { screen2 = v;    return this; }
        public Builder transition(Transition v) { transition = v; return this; }

        public Lines build() {
            return new Lines(line0, overlay0, line1, overlay1, center0, center1, bits, fonts, screen2, transition);
        }
    }
}
