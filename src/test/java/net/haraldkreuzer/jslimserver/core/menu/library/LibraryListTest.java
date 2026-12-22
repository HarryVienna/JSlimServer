package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Where the extra entries of a list of My Music go (Perl: _generic of Slim::Menu::BrowseLibrary). */
class LibraryListTest {

    private static BrowseNode text(String s) {
        return new BrowseNode.Text(MenuText.text(s));
    }

    /** A list of n entries "0" … "n-1" and one extra entry "extra" */
    private static LibraryList list(int n) {
        List<BrowseNode> all = new ArrayList<>();
        for (int i = 0; i < n; i++) all.add(text(String.valueOf(i)));
        return new LibraryList(null, LibraryFilter.NONE, range -> {
            int from = range.index() != null ? range.index().intValue() : 0;
            int to = range.quantity() != null ? (int) Math.min(n, from + range.quantity()) : n;
            return new ListPage<>(from < n ? all.subList(from, to) : List.of(), n);
        }, count -> List.of(text("extra")), Optional::empty);
    }

    private static List<String> titles(ListPage<BrowseNode> page) {
        return page.items().stream().map(i -> ((MenuText.Literal) i.title()).text()).toList();
    }

    @Test
    void theExtraEntryComesAfterTheLastEntryAndCounts() {
        ListPage<BrowseNode> page = list(3).page(new ListPage.Range(0L, 10L));
        assertThat(titles(page)).containsExactly("0", "1", "2", "extra");
        assertThat(page.total()).isEqualTo(4);
    }

    @Test
    void aListOfOneEntryHasNoExtras() {
        ListPage<BrowseNode> page = list(1).page(new ListPage.Range(0L, 10L));
        assertThat(titles(page)).containsExactly("0");
        assertThat(page.total()).isEqualTo(1);
    }

    @Test
    void aFullPageHasTheExtrasOnlyWithoutRoomForThem() {
        // Perl: a page without room gets them all — the client cuts them off by the count
        assertThat(titles(list(4).page(new ListPage.Range(0L, 2L)))).containsExactly("0", "1", "extra");
        assertThat(titles(list(4).page(new ListPage.Range(2L, 3L)))).containsExactly("2", "3", "extra");
    }

    @Test
    void aPageBeyondTheEntriesGetsTheRestOfTheExtras() {
        assertThat(titles(list(3).page(new ListPage.Range(3L, 5L)))).containsExactly("extra");
        assertThat(titles(list(3).page(new ListPage.Range(4L, 5L)))).isEmpty();
    }

    @Test
    void aPageWithoutQuantityGetsAll() {
        assertThat(titles(list(2).page(new ListPage.Range(0L, null)))).containsExactly("0", "1", "extra");
    }
}
