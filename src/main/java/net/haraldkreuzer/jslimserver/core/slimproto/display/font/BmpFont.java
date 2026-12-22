package net.haraldkreuzer.jslimserver.core.slimproto.display.font;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * A bitmap font of the players' displays (Perl: Slim::Display::Lib::Fonts parseBMP, parseFont): a monochrome,
 * uncompressed BMP with all characters side by side. The bottom row separates them — a set pixel is a gap, the
 * columns between two gaps are one character; each column above is a piece of the character, top pixel first.
 * Character 0 is the space between two characters (empty if it has a set pixel), character 0x1f marks the rows the
 * font uses ({@link Fonts#extent}).
 *
 * @param name   e.g. "standard.2"
 * @param height the rows of a character: the height of the BMP without the separator row (32 or 16)
 * @param glyphs the characters by code: their columns, {@code height / 8} bytes each, top pixel the high bit
 */
public record BmpFont(String name, int height, List<byte[]> glyphs) {

    /** The bytes of one column */
    public int bytesPerColumn() {
        return height / 8;
    }

    /** The columns of a character; empty for a code the font does not have (Perl: undef in the font table) */
    public byte[] glyph(int code) {
        return code >= 0 && code < glyphs.size() ? glyphs.get(code) : new byte[0];
    }

    /** Perl: $font->[0] — the space between two characters */
    public byte[] interspace() {
        return glyph(0);
    }

    /** Perl: parseBMP and parseFont — the font of a BMP file */
    public static BmpFont parse(String name, byte[] bmp) {
        ByteBuffer in = ByteBuffer.wrap(bmp).order(ByteOrder.LITTLE_ENDIAN);
        if (bmp.length < 58 || bmp[0] != 'B' || bmp[1] != 'M')
            throw new IllegalArgumentException("No BM header on " + name);
        int offset = in.getInt(10);
        int width = in.getInt(18);
        int height = in.getInt(22);
        if (in.getShort(26) != 1) throw new IllegalArgumentException("Planes must be one in " + name);
        if (in.getShort(28) != 1) throw new IllegalArgumentException("Font files must be one bpp in " + name);
        if (in.getInt(30) != 0) throw new IllegalArgumentException("Font files must be uncompressed in " + name);
        // a white first palette entry: a set bit is a lit pixel, else reversed
        boolean normal = in.getInt(54) == 0xFFFFFF;

        // rows top first (the BMP stores them bottom up), each padded to 32 pixels
        int bytesPerLine = (width + 31) / 32 * 4;
        boolean[][] pixels = new boolean[height][width];
        for (int line = 0; line < height; line++) {
            int start = offset + line * bytesPerLine;
            boolean[] row = pixels[height - line - 1];
            for (int x = 0; x < width; x++) {
                boolean bit = (bmp[start + x / 8] >> (7 - x % 8) & 1) == 1;
                row[x] = normal == bit;
            }
        }
        return new BmpFont(name, height - 1, glyphs(pixels));
    }

    /** Perl: parseFont — the characters between the set pixels of the bottom row */
    private static List<byte[]> glyphs(boolean[][] pixels) {
        int bottom = pixels.length - 1;
        boolean[] separators = pixels[bottom];
        List<byte[]> glyphs = new ArrayList<>();
        int x = 0;
        while (x < separators.length) {
            if (separators[x]) {
                x++;
                continue;
            }
            int start = x;
            while (x < separators.length && !separators[x]) x++;
            byte[] columns = new byte[(x - start) * bottom / 8];
            for (int col = start; col < x; col++) {
                for (int row = 0; row < bottom; row++) {
                    if (pixels[row][col]) {
                        int bit = (col - start) * bottom + row;
                        columns[bit / 8] |= (byte) (0x80 >> bit % 8);
                    }
                }
            }
            // pixels in interspace character indicate no interspace
            if (glyphs.isEmpty() && hasPixel(columns)) columns = new byte[0];
            glyphs.add(columns);
        }
        return List.copyOf(glyphs);
    }

    private static boolean hasPixel(byte[] columns) {
        for (byte b : columns) if (b != 0) return true;
        return false;
    }
}
