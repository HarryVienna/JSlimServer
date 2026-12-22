package net.haraldkreuzer.jslimserver.core.slimproto.display.font;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The display fonts against Perl: the reference bits of display/lms830-fonts.json were written by a Perl script with
 * Slim::Display::Lib::Fonts of LMS 8.3.0 — every font, a list of
 * texts (Latin-1, cp1252, the symbols, the commands of a line, characters above 255), their columns and widths.
 */
class FontsTest {

    private static Fonts fonts;
    private static JsonNode reference;

    @BeforeAll
    static void load() throws IOException {
        fonts = Fonts.fromClasspath();
        try (InputStream in = FontsTest.class.getResourceAsStream("/display/lms830-fonts.json")) {
            reference = new ObjectMapper().readTree(in);
        }
    }

    @Test
    void allFontsOfTheLmsAreThere() {
        List<String> names = new ArrayList<>();
        reference.get("cases").forEach(c -> {
            if (c.has("extent")) names.add(c.get("font").asString());
        });
        assertThat(names).hasSize(24).allSatisfy(name -> assertThat(fonts.font(name)).isPresent());
    }

    @TestFactory
    Stream<DynamicTest> heightAndExtentAsPerl() {
        List<DynamicTest> tests = new ArrayList<>();
        reference.get("cases").forEach(c -> {
            if (!c.has("extent")) return;
            String font = c.get("font").asString();
            tests.add(DynamicTest.dynamicTest(font, () -> {
                assertThat(fonts.height(font)).isEqualTo(c.get("height").asInt());
                assertThat(fonts.extent(font)).isEqualTo(c.get("extent").asInt());
            }));
        });
        return tests.stream();
    }

    /** The bitmap characters, including the commands of a line; characters above 255 are in the test below */
    @TestFactory
    Stream<DynamicTest> bitsAndWidthAsPerl() {
        return bitmapCases();
    }

    /**
     * Characters above 255 (close is enough): from CODE2000 Java2D draws them a little
     * differently than FreeType — each character is drawn, at most a column wider or narrower, the lit rows at
     * Perl's place within two rows. Written in Latin (fonts without TrueType): exactly as Perl, but junidecode writes
     * the euro sign as "EUR", the older Text::Unidecode of the LMS as "EU".
     */
    @TestFactory
    Stream<DynamicTest> charactersAbove255AsPerl() {
        List<DynamicTest> tests = new ArrayList<>();
        reference.get("cases").forEach(c -> {
            if (!c.has("text")) return;
            String text = c.get("text").asString();
            long above255 = text.codePoints().filter(code -> code > 255).count();
            if (above255 == 0) return;
            String font = c.get("font").asString();
            byte[] expected = HexFormat.of().parseHex(c.get("bits").asString());
            tests.add(DynamicTest.dynamicTest(font + " " + escaped(text), () -> {
                byte[] actual = fonts.string(font, text).bits();
                if (!fonts.usesTrueType(font)) {
                    if (!text.contains("€")) assertThat(actual).isEqualTo(expected);
                    return;
                }
                int bytes = fonts.height(font) / 8;
                assertThat(Math.abs(actual.length - expected.length) / bytes).isLessThanOrEqualTo((int) above255);
                int[] expectedRows = litRows(expected);
                int[] actualRows = litRows(actual);
                assertThat(actualRows[0]).isCloseTo(expectedRows[0], Offset.offset(2));
                assertThat(actualRows[1]).isCloseTo(expectedRows[1], Offset.offset(2));
            }));
        });
        return tests.stream();
    }

    /** The topmost and the lowest lit row of 32-pixel columns */
    private static int[] litRows(byte[] bits) {
        int top = 32;
        int bottom = -1;
        for (int i = 0; i + 3 < bits.length; i += 4) {
            int column = ByteBuffer.wrap(bits, i, 4).getInt();
            for (int row = 0; row < 32; row++) {
                if ((column >>> (31 - row) & 1) == 1) {
                    top = Math.min(top, row);
                    bottom = Math.max(bottom, row);
                }
            }
        }
        return new int[]{top, bottom};
    }

    private static Stream<DynamicTest> bitmapCases() {
        List<DynamicTest> tests = new ArrayList<>();
        reference.get("cases").forEach(c -> {
            if (!c.has("text")) return;
            String text = c.get("text").asString();
            if (text.codePoints().anyMatch(code -> code > 255)) return;
            String font = c.get("font").asString();
            tests.add(DynamicTest.dynamicTest(font + " " + escaped(text), () -> {
                assertThat(HexFormat.of().formatHex(fonts.string(font, text).bits()))
                        .isEqualTo(c.get("bits").asString());
                assertThat(fonts.measureText(font, text)).isEqualTo(c.get("width").asInt());
            }));
        });
        return tests.stream();
    }

    private static String escaped(String text) {
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(code -> {
            if (code < 0x20 || code > 0x7e) out.append(String.format("\\x{%x}", code));
            else out.appendCodePoint(code);
        });
        return out.toString();
    }
}
