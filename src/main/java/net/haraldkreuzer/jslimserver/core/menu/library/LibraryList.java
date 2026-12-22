package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.core.library.IndexBar;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * A list of My Music: its entries come page by page; after the entries of the library come the extra entries ("All
 * Albums", "All Songs"), which only a list of two or more entries shows (Perl: _generic of Slim::Menu::BrowseLibrary,
 * skipIfSingleton).
 */
public final class LibraryList {

    private final MenuText title;
    private final LibraryFilter scope;
    private final Function<ListPage.Range, ListPage<BrowseNode>> entries;
    private final IntFunction<List<BrowseNode>> extras;
    private final Supplier<Optional<IndexBar>> index;
    private final boolean paged;

    /**
     * @param title   the title of the list, null: none (Perl: the name of the feed)
     * @param scope   the part of the library the entries act on (Perl: the params of the feed actions)
     * @param entries a part of the entries of the library and their number
     * @param extras  the extra entries for that number of entries of the library
     * @param index   the index bar of the entries, empty: none
     */
    public LibraryList(MenuText title, LibraryFilter scope, Function<ListPage.Range, ListPage<BrowseNode>> entries,
                       IntFunction<List<BrowseNode>> extras, Supplier<Optional<IndexBar>> index) {
        this(title, scope, entries, extras, index, true);
    }

    private LibraryList(MenuText title, LibraryFilter scope, Function<ListPage.Range, ListPage<BrowseNode>> entries,
                        IntFunction<List<BrowseNode>> extras, Supplier<Optional<IndexBar>> index, boolean paged) {
        this.title = title;
        this.scope = scope;
        this.entries = entries;
        this.extras = extras;
        this.index = index;
        this.paged = paged;
    }

    /** A short list that comes whole, without extras and index bar (Perl: a feed without _generic) */
    public static LibraryList of(MenuText title, LibraryFilter scope, List<BrowseNode> items) {
        return new LibraryList(title, scope, range -> new ListPage<>(items, items.size()), count -> List.of(),
                Optional::empty, false);
    }

    /**
     * The entries come page by page from the library; an empty page shows "Empty" (Perl: a feed of _generic). A short
     * list comes whole.
     */
    public boolean paged() {
        return paged;
    }

    public MenuText title() {
        return title;
    }

    public LibraryFilter scope() {
        return scope;
    }

    public Optional<IndexBar> index() {
        return index.get();
    }

    /**
     * A part of the list with the length of the whole list (Perl: _generic — where the extra entries go: after the
     * last entry of the library; a part beyond the entries gets the rest of the extras, a part with room gets as many
     * as fit, a part without a quantity all).
     */
    public ListPage<BrowseNode> page(ListPage.Range range) {
        ListPage<BrowseNode> results = entries.apply(range);
        int count = results.total();
        List<BrowseNode> extra = count < 2 ? List.of() : extras.apply(count);

        long q = range.quantity() != null ? range.quantity() : 0;
        long idx = range.index() != null ? range.index() : 0;
        int n = extra.size();

        List<BrowseNode> items = new ArrayList<>(results.items());
        int nResults = items.size();
        if (q != 0 && idx != 0 && nResults == 0) {
            // Only extra items in this result
            for (int i = (int) Math.max(idx - count, 0); i < n; i++) items.add(extra.get(i));
        } else if (q != 0 && nResults < q) {
            int spaceLeft = (int) Math.min(q - nResults, n);
            items.addAll(extra.subList(0, spaceLeft));
        } else {
            items.addAll(extra);
        }
        return new ListPage<>(items, count + n);
    }
}
