package net.haraldkreuzer.jslimserver.core.slimproto.display;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Perl: $parts hash passed to Display::showBriefly() and Display::notify().
 *
 * The lines for the player's display, and the popup for the controllers.
 * Perl: { line => [...], center => [...], jive => ..., fonts => {...}, ... }
 */
public class DisplayParts {

    /** Perl: $parts->{line}   — text lines for physical display (line[0]=top, line[1]=bottom). */
    public List<String> line;

    /** Perl: $parts->{center} — centered text lines for physical display. */
    public List<String> center;

    /** Perl: $parts->{overlay} — the overlays at the right of the lines (e.g. the alarm sign of the clock). */
    public List<String> overlay;

    /** Perl: $parts->{fonts} — the fonts per display model (ScreenFonts); empty: the player's */
    public Map<String, ScreenFonts> fonts = Map.of();

    /** Perl: $parts->{jive} — what the controllers show; without one, the lines (no jive key) */
    public Popup popup = Popup.FROM_LINES;

    // ── Factory methods ───────────────────────────────────────────────────────

    /**
     * Two-line content shown on physical display and Jive.
     * Perl: { line => [$line0, $line1], jive => [$line0, $line1] }
     */
    public static DisplayParts of(String line0, String line1) {
        DisplayParts p = new DisplayParts();
        p.line = Arrays.asList(line0, line1);
        p.popup = new Popup.Text(Arrays.asList(line0, line1));
        return p;
    }

    /**
     * Lines for the physical display; the controllers get them too (Perl: { line => [...] }, no jive key).
     * A line may be null.
     */
    public static DisplayParts ofLines(String... lines) {
        DisplayParts p = new DisplayParts();
        p.line = Arrays.asList(lines);
        return p;
    }

    /**
     * Only a popup for the controllers — Perl: { jive => { type => ..., text => [...] } }.
     * Physical displays get no line, like Perl's showBriefly with only a jive key.
     */
    public static DisplayParts ofPopup(Popup popup) {
        DisplayParts p = new DisplayParts();
        p.popup = popup;
        return p;
    }

    /**
     * Physical-display-only content — nothing to the controllers.
     * Perl: { line => [...], jive => undef }
     */
    public static DisplayParts ofPhysicalOnly(String... lines) {
        DisplayParts p = new DisplayParts();
        p.line = Arrays.asList(lines);
        p.popup = Popup.NONE;
        return p;
    }
}
