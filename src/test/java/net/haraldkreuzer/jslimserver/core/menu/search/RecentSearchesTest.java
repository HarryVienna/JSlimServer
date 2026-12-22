package net.haraldkreuzer.jslimserver.core.menu.search;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The searches the server remembers (Perl: Slim::Control::Jive cacheSearch, @recentSearches) */
class RecentSearchesTest {

    private final RecentSearches searches = new RecentSearches();
    private final LibraryRef artists = new LibraryRef.Artists(LibraryFilter.NONE, null);

    @Test
    void aSearchIsLabeledByItsKind_theNewestFirst() {
        searches.remember("ARTISTS", "abba", artists);
        searches.remember("My Radio", "swr3", artists);

        assertThat(searches.all()).extracting(RecentSearches.Search::title).containsExactly(
                MenuText.join(MenuText.text("My Radio"), MenuText.text(": swr3")),
                MenuText.join(MenuText.token("ARTISTS"), MenuText.text(": abba")));
        assertThat(searches.all().getLast().searched()).isEqualTo(artists);
    }

    @Test
    void withoutAKindOnlyTheWords_withoutWordsNothing() {
        // Perl: "make a best effort to make a labeled title" — a kind of one letter is no label
        assertThat(searches.remember(null, "abba", artists).title()).isEqualTo(MenuText.text("abba"));
        assertThat(searches.remember("X", "queen", artists).title()).isEqualTo(MenuText.text("queen"));
        assertThat(searches.remember("ARTISTS", "", artists)).isNull();
        assertThat(searches.remember("ARTISTS", null, artists)).isNull();
        assertThat(searches.all()).hasSize(2);
    }
}
