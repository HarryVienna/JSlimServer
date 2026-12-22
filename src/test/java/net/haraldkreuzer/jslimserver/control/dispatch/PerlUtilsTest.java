package net.haraldkreuzer.jslimserver.control.dispatch;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PerlUtilsTest {

    @Test
    void stringify_and_truth() {
        assertEquals("0", PerlUtils.stringify(0));
        assertEquals("1.5", PerlUtils.stringify(1.5));
        assertFalse(PerlUtils.isTrue("0"));
        assertFalse(PerlUtils.isTrue(""));
        assertTrue(PerlUtils.isTrue("0.0"));
        assertEquals(12, PerlUtils.toNumber("12abc"));
        assertEquals(0, PerlUtils.toNumber("-"));
    }

    @Test
    void anIdIsANumberOrAStringOfDigits() {
        assertEquals(Optional.of(12L), PerlUtils.id("12"));
        assertEquals(Optional.of(12L), PerlUtils.id(" 12 "));
        assertEquals(Optional.of(7L), PerlUtils.id(7));
        // Perl: find('Playlist', '12abc') matches no row, unlike the numeric context
        assertEquals(Optional.empty(), PerlUtils.id("12abc"));
        assertEquals(Optional.empty(), PerlUtils.id(null));
    }
}
