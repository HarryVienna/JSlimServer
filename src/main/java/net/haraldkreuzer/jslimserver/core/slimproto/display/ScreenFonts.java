package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The fonts a screen asks for on one display model instead of the player's (Perl: $parts->{fonts}->{$vfdmodel} — a
 * font family, or the fonts of single parts). What it leaves out comes from the player's family.
 */
public sealed interface ScreenFonts {

    /** Perl: 'graphic-320x32' => 'full' — every part in this family */
    record Family(String name) implements ScreenFonts {

        /**
         * The family as the fonts of its parts for {@code lines} lines: "name.1", "name.2", … for line, overlay and
         * center (Perl: Buttons::Block — expand font definition so we can redefine one component only)
         */
        public Parts parts(int lines) {
            List<String> fonts = new ArrayList<>();
            for (int l = 0; l < lines; l++) fonts.add(name + "." + (l + 1));
            return new Parts(fonts, fonts, fonts);
        }
    }

    /**
     * Perl: 'graphic-160x32' => { center => [ 'standard_n.1', 'logoSB2.2' ] } — the font of a part per line; null or
     * missing lines keep the player's font
     */
    record Parts(List<String> line, List<String> overlay, List<String> center) implements ScreenFonts {

        public Parts {
            line = unmodifiable(line);
            overlay = unmodifiable(overlay);
            center = unmodifiable(center);
        }

        public static Parts overlay(String... fonts) {
            return new Parts(null, Arrays.asList(fonts), null);
        }

        public static Parts center(String... fonts) {
            return new Parts(null, null, Arrays.asList(fonts));
        }

        /** These fonts with another font for the overlay of a line (Perl: $fonts->{overlay}[$line] = $font) */
        public Parts withOverlay(int l, String font) {
            List<String> fonts = new ArrayList<>(overlay);
            while (fonts.size() <= l) fonts.add(null);
            fonts.set(l, font);
            return new Parts(line, fonts, center);
        }

        /** a copy that may hold null (a line keeping the player's font) */
        private static List<String> unmodifiable(List<String> fonts) {
            return fonts != null ? Collections.unmodifiableList(new ArrayList<>(fonts)) : List.of();
        }
    }
}
