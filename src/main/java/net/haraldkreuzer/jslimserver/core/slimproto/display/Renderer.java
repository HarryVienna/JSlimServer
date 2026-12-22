package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.slimproto.display.font.Fonts;

import java.util.Arrays;
import java.util.List;

/**
 * Draws the lines of a screen with the display fonts (Perl: Slim::Display::Graphics::render, without the ticker): per
 * line the text left and the overlay right, the centered text, the bitmap — all combined by OR into columns of 4 bytes.
 * A line too long for the screen is cut off before its overlay; with scrolling, the lowest one after line 0 runs
 * instead: the screen keeps only its overlay, the {@link Frame.Scroll} holds the line to scroll over it.
 * <p>
 * The fonts are the player's family, or those the lines ask for on the display model ({@link Lines#fonts}).
 * <p>
 * Perl keeps a render cache to render only what changed and to keep the scrolling state; this renderer draws the whole
 * screen each time, the display keeps the state.
 */
public final class Renderer {

    /** Perl: $scroll of render — 0 no scrolling, 1 wrapped scroll if line too long, 2 non wrapped scroll */
    public enum Scrolling { NONE, WRAPPED, TO_END }

    /** Perl: bytesPerColumn — 32 rows */
    private static final int BYTES_PER_COLUMN = GraphicsDisplay.BYTES_PER_COLUMN;
    private static final int LINES = 2;
    /** Perl: $scroll_pad_scroll — columns of padding between scrolling text */
    private static final int SCROLL_PAD = 40;

    private final Fonts fonts;

    public Renderer(Fonts fonts) {
        this.fonts = fonts;
    }

    /** The screen without scrolling: lines too long are cut off */
    public Frame render(Lines lines, String model, String family, int width) {
        return render(lines, model, family, width, Scrolling.NONE, 1);
    }

    /**
     * The screen of the lines on a display model (Perl: vfdmodel, e.g. "graphic-320x32") in the player's font family,
     * {@code width} columns wide (Perl: screenBytes — the width of the text area, without the visualizer); with
     * scrolling, a line too long runs {@code pixels} columns per step (Perl: scrollPixels — the padding of a wrapped
     * line ends on a whole step)
     */
    public Frame render(Lines lines, String model, String family, int width, Scrolling scrolling, int pixels) {
        Faces faces = new Faces(fonts, family, lines.fonts.get(model));
        int screenSize = width * BYTES_PER_COLUMN;
        byte[] screen = new byte[screenSize];
        String[] line = {lines.line0, lines.line1};
        String[] overlay = {lines.overlay0, lines.overlay1};
        String[] center = {lines.center0, lines.center1};

        // Perl: if in single line mode and nothing on line[1], copy line[0]
        if (faces.line(0) == null && (line[1] == null || line[1].isEmpty())) line[1] = line[0];

        Frame.Scroll scroll = null;
        for (int l = LINES - 1; l >= 0; l--) {   // Perl: in reverse order as prefer to scroll lower lines
            if (line[l] == null && overlay[l] == null && l == 0) continue;
            Fonts.Text text = line[l] != null
                    ? fonts.string(faces.line(l), line[l]) : new Fonts.Text(false, new byte[0]);
            byte[] lineBits = text.bits();
            byte[] overlayBits = new byte[0];
            if (overlay[l] != null) {
                // Perl: the overlay starts with an inter-character space
                overlayBits = fonts.string(faces.overlay(l), "\0" + overlay[l]).bits();
                if (overlayBits.length > screenSize) overlayBits = Arrays.copyOf(overlayBits, screenSize);
            }
            int overlayStart = screenSize - overlayBits.length;

            if (lineBits.length <= overlayStart) {
                or(screen, lineBits, 0, 0, lineBits.length);
            } else if (scrolling == Scrolling.NONE || l == 0 || scroll != null) {
                // scrolling not enabled, line 0 or already scrolling another line: cut off before the overlay
                // (right-to-left text keeps its end)
                or(screen, lineBits, text.reverse() ? lineBits.length - overlayStart : 0, 0, overlayStart);
            } else {
                // the line runs: the screen keeps only the overlay
                scroll = scroll(l, lineBits, overlayStart, screenSize, text.reverse(), scrolling, pixels);
            }
            or(screen, overlayBits, 0, overlayStart, overlayBits.length);
        }

        for (int l = 0; l < LINES; l++) {
            if (center[l] == null) continue;
            byte[] bits = fonts.string(faces.center(l), center[l]).bits();
            // Perl: indented by whole columns, int((screensize - length) / (bytesPerColumn * 2)) columns
            int indent = Math.max(0, (screenSize - bits.length) / (BYTES_PER_COLUMN * 2) * BYTES_PER_COLUMN);
            or(screen, bits, 0, indent, Math.min(bits.length, screenSize - indent));
        }

        if (lines.bits != null) or(screen, lines.bits, 0, 0, Math.min(lines.bits.length, screenSize));

        return new Frame(screen, fonts.extent(faces.line(1)), scroll);
    }

    /**
     * The font of each part (Perl: $sfonts->{$c}[$l] || $dfonts->{$c}[$l]): the one the lines ask for on this display
     * model, else the player's family — a family the lines name (Perl: gfonthash) has its fonts for every part
     */
    private record Faces(Fonts fonts, String family, ScreenFonts asked) {

        String line(int l) {
            return choose(asked instanceof ScreenFonts.Parts parts ? at(parts.line(), l) : null, l);
        }

        String overlay(int l) {
            return choose(asked instanceof ScreenFonts.Parts parts ? at(parts.overlay(), l) : null, l);
        }

        String center(int l) {
            return choose(asked instanceof ScreenFonts.Parts parts ? at(parts.center(), l) : null, l);
        }

        private String choose(String part, int l) {
            if (part != null) return part;
            String font = asked instanceof ScreenFonts.Family named ? fonts.lineFont(named.name(), l) : null;
            return font != null ? font : fonts.lineFont(family, l);
        }

        private static String at(List<String> fonts, int l) {
            return l < fonts.size() ? fonts.get(l) : null;
        }
    }

    /** Perl: render — create scrolling state */
    private static Frame.Scroll scroll(int line, byte[] lineBits, int overlayStart, int screenSize, boolean reverse,
                                       Scrolling scrolling, int pixels) {
        int finish = lineBits.length;
        int direction = reverse ? -1 : 1;   // Perl: right to left scroll if reverse set
        if (scrolling == Scrolling.WRAPPED) {
            // normal wrapped text scrolling: the line, a gap, the start of the line again
            int padBytes = SCROLL_PAD * BYTES_PER_COLUMN;
            int bytesPerScroll = pixels * BYTES_PER_COLUMN;
            if (pixels > 1) padBytes += bytesPerScroll - (padBytes + finish) % bytesPerScroll;
            byte[] pad = new byte[padBytes];
            if (direction == 1) {
                byte[] bits = concat(lineBits, pad, Arrays.copyOf(lineBits, Math.min(screenSize, finish)));
                return new Frame.Scroll(line, bits, 0, finish + padBytes, direction, overlayStart);
            }
            int offset = finish - overlayStart;
            byte[] bits = concat(Arrays.copyOfRange(lineBits, offset, finish), pad, lineBits);
            return new Frame.Scroll(line, bits, overlayStart + padBytes + offset, 0, direction, overlayStart);
        }
        // don't wrap text - scroll to end only
        return direction == 1
                ? new Frame.Scroll(line, lineBits, 0, finish - overlayStart, direction, overlayStart)
                : new Frame.Scroll(line, lineBits, finish - overlayStart, 0, direction, overlayStart);
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) length += part.length;
        byte[] all = new byte[length];
        int at = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, all, at, part.length);
            at += part.length;
        }
        return all;
    }

    private static void or(byte[] screen, byte[] bits, int from, int at, int length) {
        for (int i = 0; i < length; i++) screen[at + i] |= bits[from + i];
    }
}
