package net.haraldkreuzer.jslimserver.core.slimproto.display;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for GraphicsDisplay.
 */
class GraphicsDisplayTest {

    /** Minimal concrete subclass for testing. */
    private static class TestDisplay extends GraphicsDisplay {

        Lines lastRendered;

        TestDisplay(DisplayContext context) { super(context); }

        @Override public int getWidth()  { return 320; }
        @Override public int getHeight() { return 32;  }

        @Override
        public void render(Lines lines) {
            this.lastRendered = lines;
        }
    }

    // -----------------------------------------------------------------------
    // fonts(), lineFont(), simpleSliderBar() — Perl: Slim::Display::Graphics
    // -----------------------------------------------------------------------

    @Test
    void fonts_theStandardFamilyOfTheSqueezebox2() {
        TestDisplay display = new TestDisplay(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2));
        assertEquals("standard", display.fonts());
        assertEquals("standard.1", display.lineFont(0));
        assertEquals("standard.2", display.lineFont(1));
    }

    @Test
    void simpleSliderBar_theFullBarUpToTheValueThenTheEmptyOne() {
        TestDisplay display = new TestDisplay(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2));
        byte[] full = display.context.fonts().string("standard.2", display.sliderBar(320, 100, 0, false, false, null)).bits();
        byte[] empty = display.context.fonts().string("standard.2", display.sliderBar(320, 0, 0, false, false, null)).bits();
        assertArrayEquals(full, display.simpleSliderBar(320, 100, 1).orElseThrow());
        assertArrayEquals(empty, display.simpleSliderBar(320, 0, 1).orElseThrow());

        byte[] half = display.simpleSliderBar(320, 50, 1).orElseThrow();
        int splice = 160 * GraphicsDisplay.BYTES_PER_COLUMN;
        assertEquals(empty.length, half.length);
        assertArrayEquals(Arrays.copyOf(full, splice), Arrays.copyOf(half, splice));
        assertArrayEquals(Arrays.copyOfRange(empty, splice, empty.length),
                Arrays.copyOfRange(half, splice, half.length));
    }

    // -----------------------------------------------------------------------
    // vfdmodel()
    // -----------------------------------------------------------------------

    @Test
    void vfdmodel_returnsWidthTimesHeight() {
        assertEquals("graphic-320x32", new TestDisplay(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2)).vfdmodel());
    }

    // -----------------------------------------------------------------------
    // render() is called by modes
    // -----------------------------------------------------------------------

    @Test
    void render_passesLinesThrough() {
        TestDisplay d = new TestDisplay(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2));
        Lines lines = new Lines("Header", "1 von 5", "Item", "\u21E8", Transition.CUT);
        d.render(lines);
        assertSame(lines, d.lastRendered);
    }
}
