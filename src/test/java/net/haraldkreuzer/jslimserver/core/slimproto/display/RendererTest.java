package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.slimproto.display.font.Fonts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The renderer against Perl: the reference frames of display/lms830-render.json were written by a Perl script with
 * Slim::Display::Graphics::render of LMS 8.3.0 — lines, overlays, centered text, bits, lines too long, a family without a font for line 0, the widths of the
 * SB2 (with and without the small visualizer) and the Boom; with scrolling (wrapped and to the end, several
 * scrollPixels) also the columns of the scrolling line, its start and end; the fonts of the parts (the clock, the
 * welcome screen, show font:huge, a family, single parts, the fonts of the other model).
 */
class RendererTest {

    private static Renderer renderer;
    private static JsonNode reference;

    @BeforeAll
    static void load() throws IOException {
        renderer = new Renderer(Fonts.fromClasspath());
        try (InputStream in = RendererTest.class.getResourceAsStream("/display/lms830-render.json")) {
            reference = new ObjectMapper().readTree(in);
        }
    }

    @TestFactory
    Stream<DynamicTest> framesAsPerl() {
        List<DynamicTest> tests = new ArrayList<>();
        reference.get("cases").forEach(c -> {
            String family = c.get("family").asString();
            int width = c.get("width").asInt();
            JsonNode parts = c.get("parts");
            Renderer.Scrolling scrolling = Renderer.Scrolling.values()[c.has("scroll") ? c.get("scroll").asInt() : 0];
            int pixels = c.has("pixels") ? c.get("pixels").asInt() : 1;
            String name = family + " " + width + " " + parts.propertyNames() + " " + scrolling + " " + pixels;
            tests.add(DynamicTest.dynamicTest(name, () -> {
                String model = width == 160 ? "graphic-160x32" : "graphic-320x32";
                Frame frame = renderer.render(lines(parts), model, family, width, scrolling, pixels);
                assertThat(HexFormat.of().formatHex(frame.bits())).isEqualTo(c.get("frame").asString());
                assertThat(frame.extent()).isEqualTo(c.get("extent").asInt());
                JsonNode expected = c.get("scrolling");
                if (expected == null) {
                    assertThat(frame.scroll()).isNull();
                    return;
                }
                Frame.Scroll scroll = frame.scroll();
                assertThat(scroll).isNotNull();
                assertThat(scroll.line()).isEqualTo(expected.get("line").asInt());
                assertThat(HexFormat.of().formatHex(scroll.bits())).isEqualTo(expected.get("bits").asString());
                assertThat(scroll.start()).isEqualTo(expected.get("start").asInt());
                assertThat(scroll.end()).isEqualTo(expected.get("end").asInt());
                assertThat(scroll.direction()).isEqualTo(expected.get("dir").asInt());
                assertThat(scroll.overlayStart()).isEqualTo(expected.get("overlaystart").asInt());
            }));
        });
        return tests.stream();
    }

    @Test
    void withoutScrollingNothingRuns() {
        String longText = "The quick brown fox jumps over the lazy dog and keeps on running far beyond the end";
        Frame frame = renderer.render(new Lines("Now Playing", null, longText, null, Transition.CUT), "graphic-320x32", "standard",
                320);
        assertThat(frame.scroll()).isNull();
    }

    /** Perl: Fonts::fontchars — Buttons::Block turns through the characters of the animation fonts */
    @Test
    void theAnimationFontsHaveTheCharactersOfPerl() {
        Fonts fonts = Fonts.fromClasspath();
        reference.get("fontchars").properties().forEach(font ->
                assertThat(fonts.font(font.getKey()).orElseThrow().glyphs()).hasSize(font.getValue().asInt()));
    }

    /** Buttons::Block expands a family before it gives the overlay of line 1 the animation font, as in the reference */
    @Test
    void aFamilyExpandsLikePerl() {
        JsonNode upgrade = null;
        for (JsonNode c : reference.get("cases")) {
            if ("Player needs upgrade".equals(text(c.get("parts"), "line0"))) upgrade = c;
        }
        assertThat(upgrade).isNotNull();
        assertThat(new ScreenFonts.Family("light_n").parts(3).withOverlay(0, "blockanimateSB2.1"))
                .isEqualTo(fonts(upgrade.get("parts").get("fonts")).get("graphic-160x32"));
    }

    private static Lines lines(JsonNode parts) {
        return Lines.builder()
                .line0(text(parts, "line0")).overlay0(text(parts, "overlay0"))
                .line1(text(parts, "line1")).overlay1(text(parts, "overlay1"))
                .center0(text(parts, "center0")).center1(text(parts, "center1"))
                .bits(parts.has("bits") ? HexFormat.of().parseHex(parts.get("bits").asString()) : null)
                .fonts(fonts(parts.get("fonts")))
                .build();
    }

    /** Perl: fonts — per model a family name or a hash of the fonts of the parts */
    private static Map<String, ScreenFonts> fonts(JsonNode fonts) {
        Map<String, ScreenFonts> byModel = new HashMap<>();
        if (fonts == null) return byModel;
        for (String model : fonts.propertyNames()) {
            JsonNode value = fonts.get(model);
            byModel.put(model, value.isString() ? new ScreenFonts.Family(value.asString())
                    : new ScreenFonts.Parts(names(value.get("line")), names(value.get("overlay")),
                    names(value.get("center"))));
        }
        return byModel;
    }

    private static List<String> names(JsonNode list) {
        List<String> names = new ArrayList<>();
        if (list != null) list.forEach(name -> names.add(name.isNull() ? null : name.asString()));
        return names;
    }

    private static String text(JsonNode parts, String name) {
        return parts.has(name) ? parts.get(name).asString() : null;
    }
}
