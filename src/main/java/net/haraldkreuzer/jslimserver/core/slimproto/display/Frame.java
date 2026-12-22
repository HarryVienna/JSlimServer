package net.haraldkreuzer.jslimserver.core.slimproto.display;

/**
 * A rendered screen (Perl: the screen1 part of the render cache): the columns, 4 bytes (32 rows) each, the extent of
 * the font of line 1 (the parameter of the vertical animations) and the line that scrolls, if any.
 *
 * @param bits   Perl: bitsref — the columns of the screen; with a scrolling line only its overlay
 * @param extent Perl: extent — the rows the font of line 1 fills
 * @param scroll the line that scrolls over the screen; null if none does
 */
public record Frame(byte[] bits, int extent, Scroll scroll) {

    /**
     * A line too long for the screen, to scroll (Perl: the scrolling state of render). The offsets are in bytes of
     * the scrolling columns.
     *
     * @param line         Perl: scrollline — 1 or higher, line 0 never scrolls
     * @param bits         Perl: scrollbitsref — the columns to scroll (wrapped: the line, a gap, its start again)
     * @param start        Perl: scrollstart — the offset to begin at
     * @param end          Perl: scrollend — the offset to end at
     * @param direction    Perl: scrolldir — 1 to the left, -1 to the right (right-to-left text)
     * @param overlayStart Perl: overlaystart — where the overlay of the line begins: the width of the scrolling area
     */
    public record Scroll(int line, byte[] bits, int start, int end, int direction, int overlayStart) {
    }
}
