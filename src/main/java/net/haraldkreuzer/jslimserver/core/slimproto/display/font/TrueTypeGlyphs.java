package net.haraldkreuzer.jslimserver.core.slimproto.display.font;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphMetrics;
import java.awt.font.GlyphVector;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The characters above 255 from a TrueType font (Perl: Slim::Display::Lib::Fonts string with Font::FreeType): a
 * monochrome glyph at the size and baseline of the bitmap font it stands in for, always 32 pixels high, with the
 * bearings as empty columns. Characters the font lacks are drawn as a white square (U+25AF).
 */
final class TrueTypeGlyphs {

    /** Perl: set_char_size($size, $size, 96, 96) — points at 96 dpi */
    private static final double DPI = 96;
    /** Perl: glyph_from_char_code(9647) — the square as fallback */
    private static final int FALLBACK = 0x25AF;
    private static final int COLUMN_BITS = 32;

    private final Font font;
    /** Perl: %TTFCache — "size.baseline.code" */
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();

    private TrueTypeGlyphs(Font font) {
        this.font = font;
    }

    static TrueTypeGlyphs load(InputStream ttf) throws IOException {
        try {
            return new TrueTypeGlyphs(Font.createFont(Font.TRUETYPE_FONT, ttf));
        } catch (FontFormatException e) {
            throw new IOException("not a TrueType font", e);
        }
    }

    /** The columns of one character, 4 bytes each (Perl: the bits of a glyph from FreeType) */
    byte[] glyph(int code, int size, int baseline) {
        return cache.computeIfAbsent(size + "." + baseline + "." + code, key -> render(code, size, baseline));
    }

    private byte[] render(int code, int size, int baseline) {
        Font sized = font.deriveFont((float) (size * DPI / 72));
        if (!sized.canDisplay(code)) code = FALLBACK;
        FontRenderContext frc = new FontRenderContext(null, false, false);
        GlyphVector vector = sized.createGlyphVector(frc, Character.toChars(code));
        GlyphMetrics metrics = vector.getGlyphMetrics(0);
        Rectangle box = vector.getGlyphPixelBounds(0, frc, 0, 0);
        int width = Math.max(box.width, 0);
        int height = Math.max(box.height, 0);
        boolean[][] pixels = pixels(vector, box);

        // Perl: the top of the glyph at the baseline of the font, cut off above row 0 and below row 31
        int top = -box.y;
        int topPadding = baseline - top;
        int startY = 0;
        if (topPadding < 0) {
            startY = -topPadding;
            topPadding = 0;
        }
        if (height + topPadding > COLUMN_BITS) height = COLUMN_BITS - topPadding;
        // the rest of each column (Perl: $bottom_padding) stays empty

        int left = bearing(metrics.getLSB());
        int right = bearing(metrics.getRSB());
        byte[] bits = new byte[(left + width + right) * COLUMN_BITS / 8];
        for (int x = 0; x < width; x++) {
            int bit = (left + x) * COLUMN_BITS + topPadding;
            for (int y = startY; y < height; y++, bit++) {
                if (pixels[y][x]) bits[bit / 8] |= (byte) (0x80 >> bit % 8);
            }
        }
        return bits;
    }

    /** Perl: for (my $x = 0; $x < $glyph->left_bearing; $x++) — empty columns for a positive bearing */
    private static int bearing(float bearing) {
        return bearing > 0 ? Math.round(bearing) : 0;
    }

    /** The glyph's pixels without anti-aliasing (Perl: FT_RENDER_MODE_MONO) */
    private static boolean[][] pixels(GlyphVector vector, Rectangle box) {
        boolean[][] pixels = new boolean[Math.max(box.height, 0)][Math.max(box.width, 0)];
        if (box.width <= 0 || box.height <= 0) return pixels;
        BufferedImage image = new BufferedImage(box.width, box.height, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.drawGlyphVector(vector, -box.x, -box.y);
        g.dispose();
        for (int y = 0; y < box.height; y++) {
            for (int x = 0; x < box.width; x++) pixels[y][x] = (image.getRGB(x, y) & 0xFFFFFF) != 0;
        }
        return pixels;
    }
}
