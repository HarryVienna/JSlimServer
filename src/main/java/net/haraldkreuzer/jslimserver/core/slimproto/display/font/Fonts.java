package net.haraldkreuzer.jslimserver.core.slimproto.display.font;

import net.gcardone.junidecode.Junidecode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The display fonts (Perl: Slim::Display::Lib::Fonts): the bitmap fonts of resources/graphics, read at start, and
 * text turned into the columns of a display line.
 * <p>
 * {@link #string} is Perl's {@code string}: the characters' columns with the font's space between them; the commands
 * inside a line — 0x1d tight (no space), 0x1c not tight, 0x1b name 0x1b another font (an empty name: back), 0x0a a
 * cursor under the next character. Characters above 255 come from the TrueType font at the size of the bitmap font
 * (only for the fonts Perl has a size for; the cp1252 characters then from the bitmap font only in the capital
 * fonts, as Perl); other fonts write such a text in Latin (Text::Unidecode).
 */
public final class Fonts {

    private static final Logger LOGGER = LoggerFactory.getLogger(Fonts.class);

    private static final String DIRECTORY = "graphics";
    private static final String TRUE_TYPE = "CODE2000.TTF";

    private static final int CURSOR = 0x0a;
    private static final int FONT_CHANGE = 0x1b;
    private static final int NOT_TIGHT = 0x1c;
    private static final int TIGHT = 0x1d;
    private static final int EXTENT = 0x1f;

    /** Perl: %font2TTF — the TrueType size and baseline of the bitmap fonts that may use it */
    private record TrueTypeSize(int size, int baseline) {}

    private static final Map<String, TrueTypeSize> TRUE_TYPE_SIZES = Map.ofEntries(
            Map.entry("standard.1", new TrueTypeSize(9, 8)),
            Map.entry("standard.2", new TrueTypeSize(14, 28)),
            Map.entry("light.1", new TrueTypeSize(10, 10)),
            Map.entry("light.2", new TrueTypeSize(11, 29)),
            Map.entry("full.2", new TrueTypeSize(24, 25)),
            Map.entry("high.2", new TrueTypeSize(7, 7)),
            // narrow fonts for Boom
            Map.entry("standard_n.1", new TrueTypeSize(9, 8)),
            Map.entry("standard_n.2", new TrueTypeSize(14, 28)),
            Map.entry("light_n.1", new TrueTypeSize(10, 10)),
            Map.entry("light_n.2", new TrueTypeSize(11, 29)),
            Map.entry("full_n.2", new TrueTypeSize(24, 25)));

    /** Perl: %font2uc — with TrueType these fonts show the text in capitals */
    private static final Set<String> UPPER_CASE = Set.of("standard.1", "standard_n.1");

    /** Perl: %cp1252mapping — the Unicode characters our bitmap fonts have at their cp1252 places */
    private static final Map<Integer, Integer> CP1252 = Map.ofEntries(
            Map.entry(0x0152, 0x8C), Map.entry(0x0153, 0x9C), Map.entry(0x0160, 0x8A), Map.entry(0x0161, 0x9A),
            Map.entry(0x0178, 0x9F), Map.entry(0x017D, 0x8E), Map.entry(0x017E, 0x9E), Map.entry(0x0192, 0x83),
            Map.entry(0x02C6, 0x88), Map.entry(0x02DC, 0x98), Map.entry(0x2013, 0x96), Map.entry(0x2014, 0x97),
            Map.entry(0x2018, 0x91), Map.entry(0x2019, 0x92), Map.entry(0x201A, 0x82), Map.entry(0x201C, 0x93),
            Map.entry(0x201D, 0x94), Map.entry(0x201E, 0x84), Map.entry(0x2020, 0x86), Map.entry(0x2021, 0x87),
            Map.entry(0x2022, 0x95), Map.entry(0x2026, 0x85), Map.entry(0x2030, 0x89), Map.entry(0x2039, 0x8B),
            Map.entry(0x203A, 0x9B), Map.entry(0x20AC, 0x80), Map.entry(0x2122, 0x99));

    /** The columns of a text, and whether it was reversed (right-to-left; Perl: $reverse) */
    public record Text(boolean reverse, byte[] bits) {}

    private final Map<String, BmpFont> fonts;
    private final Map<String, Integer> extents = new HashMap<>();
    private final TrueTypeGlyphs trueType;

    Fonts(Map<String, BmpFont> fonts, TrueTypeGlyphs trueType) {
        this.fonts = Map.copyOf(fonts);
        this.trueType = trueType;
        this.fonts.keySet().forEach(name -> extents.put(name, loadExtent(name)));
    }

    /** The fonts of resources/graphics (Perl: loadFonts) */
    public static Fonts fromClasspath() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Map<String, BmpFont> fonts = new HashMap<>();
        try {
            for (Resource file : resolver.getResources("classpath:" + DIRECTORY + "/*.font.bmp")) {
                String name = file.getFilename().substring(0, file.getFilename().length() - ".font.bmp".length());
                fonts.put(name, BmpFont.parse(name, bytes(file)));
            }
            Resource ttf = resolver.getResource("classpath:" + DIRECTORY + "/" + TRUE_TYPE);
            TrueTypeGlyphs trueType = null;
            if (ttf.exists()) {
                try (InputStream in = ttf.getInputStream()) {
                    trueType = TrueTypeGlyphs.load(in);
                }
            }
            LOGGER.info("Display fonts {}, TrueType {}", fonts.keySet().stream().sorted().toList(),
                    trueType != null ? TRUE_TYPE : "none");
            return new Fonts(fonts, trueType);
        } catch (IOException e) {
            throw new UncheckedIOException("display fonts in resources/" + DIRECTORY, e);
        }
    }

    private static byte[] bytes(Resource file) throws IOException {
        try (InputStream in = file.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            in.transferTo(out);
            return out.toByteArray();
        }
    }

    /**
     * Perl: gfonthash()->{$family}->{line}[$line] — the font of a line of a family ("standard.2" is line 1 of
     * "standard"; the same for overlay and center); null if the family has none for the line
     */
    public String lineFont(String family, int line) {
        String font = family + "." + (line + 1);
        return family != null && fonts.containsKey(font) ? font : null;
    }

    public Optional<BmpFont> font(String name) {
        return Optional.ofNullable(name != null ? fonts.get(name) : null);
    }

    /** Perl: fontheight — the rows of a character; 0 for an unknown font */
    public int height(String name) {
        return font(name).map(BmpFont::height).orElse(0);
    }

    /**
     * Perl: extent — the rows the font fills (the set bits of character 0x1f), negative for a top-line font (.1); 0
     * for a font without it
     */
    public int extent(String name) {
        return extents.getOrDefault(name, 0);
    }

    private int loadExtent(String name) {
        BmpFont font = fonts.get(name);
        int extent = 0;
        if (font.glyphs().size() >= EXTENT) {
            for (byte b : string(name, Character.toString(EXTENT)).bits()) extent += Integer.bitCount(b & 0xFF);
        }
        return name.contains(".1") ? -extent : extent;
    }

    /** Whether the font draws characters above 255 from the TrueType font (Perl: exists $font2TTF{$fontname}) */
    boolean usesTrueType(String name) {
        return trueType != null && TRUE_TYPE_SIZES.containsKey(name);
    }

    /** Perl: measureText — the width of the text in columns; 0 for an unknown font */
    public int measureText(String name, String text) {
        int height = height(name);
        return height == 0 ? 0 : string(name, text).bits().length / (height / 8);
    }

    /** Perl: string($fontname, $string) — the columns of the text in the font; nothing for an unknown font */
    public Text string(String name, String text) {
        BmpFont defaultFont = name != null ? fonts.get(name) : null;
        if (defaultFont == null) {
            if (name != null) LOGGER.warn("Invalid font {}", name);
            return new Text(false, new byte[0]);
        }
        if (text == null || text.isEmpty()) return new Text(false, new byte[0]);

        int[] codes = text.codePoints().toArray();
        if (fastPath(codes)) {
            ByteArrayOutputStream bits = new ByteArrayOutputStream();
            for (int i = 0; i < codes.length; i++) {
                bits.writeBytes(defaultFont.glyph(codes[i]));
                if (i < codes.length - 1) bits.writeBytes(defaultFont.interspace());
            }
            return new Text(false, bits.toByteArray());
        }

        TrueTypeSize trueTypeSize = null;
        if (Arrays.stream(codes).anyMatch(code -> code > 255)) {
            trueTypeSize = trueType != null ? TRUE_TYPE_SIZES.get(name) : null;
            if (trueTypeSize != null) {
                // Perl maps the cp1252 characters to their bitmap places in the string, but the characters were
                // taken from it before: only the capital fonts take them again (uc), the others draw the cp1252
                // characters from the TrueType font too
                if (UPPER_CASE.contains(name)) {
                    String mapped = new String(Arrays.stream(codes)
                            .map(code -> CP1252.getOrDefault(code, code)).toArray(), 0, codes.length);
                    codes = mapped.toUpperCase(Locale.ROOT).codePoints().toArray();
                }
            } else {
                // fall back to transliteration for people who don't have the font installed
                codes = latin1(Junidecode.unidecode(text));
            }
        }
        return new Text(false, render(defaultFont, codes, trueTypeSize));
    }

    /** Perl: the fast path — no command and only characters of the bitmap font */
    private static boolean fastPath(int[] codes) {
        for (int code : codes) {
            if (code > 0xff || code == CURSOR || code == FONT_CHANGE || code == NOT_TIGHT || code == TIGHT)
                return false;
        }
        return true;
    }

    /** Perl: utf8toLatin1 — characters beyond Latin-1 become '?' */
    private static int[] latin1(String text) {
        return text.codePoints().map(code -> code > 0xff ? '?' : code).toArray();
    }

    /** Perl: the loop of string over the characters and commands */
    private byte[] render(BmpFont defaultFont, int[] codes, TrueTypeSize trueTypeSize) {
        ByteArrayOutputStream bits = new ByteArrayOutputStream();
        BmpFont font = defaultFont;
        byte[] interspace = defaultFont.interspace();
        boolean fontChange = false;
        boolean tight = false;
        boolean cursor = false;
        StringBuilder newFont = new StringBuilder();
        int remaining = codes.length;

        for (int code : codes) {
            remaining--;
            if (fontChange) {
                if (code == FONT_CHANGE) {
                    // end of new font definition - switch font
                    font = fonts.getOrDefault(newFont.toString(), defaultFont);
                    interspace = tight ? new byte[0] : font.interspace();
                    fontChange = false;
                    newFont.setLength(0);
                } else {
                    newFont.appendCodePoint(code);
                }
            } else if (code == FONT_CHANGE) {
                fontChange = true;
            } else if (code == TIGHT) {
                interspace = new byte[0];
                tight = true;
            } else if (code == NOT_TIGHT) {
                interspace = font.interspace();
                tight = false;
            } else if (code == CURSOR) {
                cursor = true;
            } else if (code > 255 && trueTypeSize != null) {
                byte[] glyph = trueType.glyph(code, trueTypeSize.size(), trueTypeSize.baseline()).clone();
                if (cursor) {
                    withCursor(glyph, defaultFont);
                    cursor = false;
                }
                bits.writeBytes(glyph);
            } else {
                // We don't handle anything outside ISO-8859-1 right now in our non-TTF bitmaps.
                if (code > 255) code = '?';
                byte[] glyph = font.glyph(code);
                if (cursor) {
                    // pad narrow characters so the cursor is wide enough to see
                    if (glyph.length < 3 * interspace.length) glyph = concat(interspace, glyph, interspace);
                    else glyph = glyph.clone();
                    withCursor(glyph, defaultFont);
                    cursor = false;
                }
                bits.writeBytes(glyph);
                // add inter character space except at end of string
                if (remaining > 0) bits.writeBytes(interspace);
            }
        }
        return bits.toByteArray();
    }

    /** Perl: $char_bits |= substr($defaultFont->[0x0a] x $len, 0, $len) — the cursor character under it */
    private static void withCursor(byte[] glyph, BmpFont defaultFont) {
        byte[] cursor = defaultFont.glyph(CURSOR);
        if (cursor.length == 0) return;
        for (int i = 0; i < glyph.length; i++) glyph[i] |= cursor[i % cursor.length];
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }
}
