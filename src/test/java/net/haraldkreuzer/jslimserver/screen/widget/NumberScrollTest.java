package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A number key in a list (Perl: Slim::Buttons::Common numberScroll, numberLetter, firstIndexOf) */
class NumberScrollTest {

    private final NumberScroll scroll = new NumberScroll(() -> Duration.ofSeconds(1));

    @Test
    void aShortListJumpsToThePosition_zeroIsTheTenth_beyondTheEndTheLast() {
        assertThat(scroll.index(3, 10, null)).isEqualTo(2);
        assertThat(scroll.index(0, 10, null)).isEqualTo(9);
        assertThat(scroll.index(7, 4, null)).isEqualTo(3);
        assertThat(scroll.index(5, 1, null)).isZero();
    }

    @Test
    void aLongListTakesMoreDigitsWithinTheMessageTime() {
        assertThat(scroll.index(2, 100, null)).isEqualTo(1);
        assertThat(scroll.index(5, 100, null)).isEqualTo(24);
        assertThat(scroll.index(9, 100, null)).isEqualTo(99);
    }

    @Test
    void aSortedListJumpsToTheLetter_theSameKeyAgainToTheNext() {
        List<String> names = List.of("Abba", "Beatles", "Cake", "Doors", "Eels");
        assertThat(scroll.index(2, names.size(), names::get)).isZero();
        assertThat(scroll.index(2, names.size(), names::get)).isEqualTo(1);
        assertThat(scroll.index(2, names.size(), names::get)).isEqualTo(2);
        assertThat(scroll.index(3, names.size(), names::get)).isEqualTo(3);
    }

    @Test
    void firstIndexOfGoesBackToTheFirstMatch() {
        List<String> names = List.of("Alpha", "Bach", "Beck", "Bjork", "Cash");
        assertThat(NumberScroll.firstIndexOf("B", names::get, names.size())).isEqualTo(1);
    }
}
