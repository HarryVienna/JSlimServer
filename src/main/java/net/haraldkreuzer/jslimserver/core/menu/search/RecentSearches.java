package net.haraldkreuzer.jslimserver.core.menu.search;

import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The searches of the library the server remembers (Perl: Slim::Control::Jive @recentSearches, cacheSearch): those of
 * all players, the newest first, only in memory; the controllers show them as "Recent
 * Searches".
 */
@Component
public class RecentSearches {

    /** At most this many are shown (Perl: jiveRecentSearchQuery $maxCount) */
    public static final int SHOWN = 200;

    /**
     * A remembered search.
     *
     * @param title    the kind of search and the words, e.g. "Artists: abba" (Perl: the labeled title of cacheSearch)
     * @param searched the list the search found
     */
    public record Search(MenuText title, LibraryRef searched) {
    }

    private final List<Search> searches = new CopyOnWriteArrayList<>();

    /**
     * Perl: cacheSearch — a search with words is remembered, the newest first.
     *
     * @param kind the kind of search, a string token like ARTISTS (or a name); null: only the words
     * @return the remembered search; null if it had no words
     */
    public Search remember(String kind, String words, LibraryRef searched) {
        if (words == null || words.isEmpty()) return null;
        MenuText title = MenuText.text(words);
        // Perl: make a best effort to make a labeled title for the search
        if (kind != null && kind.length() > 1) {
            MenuText label = kind.toUpperCase(Locale.ROOT).equals(kind) ? MenuText.token(kind) : MenuText.text(kind);
            title = MenuText.join(label, MenuText.text(": " + words));
        }
        Search search = new Search(title, searched);
        searches.addFirst(search);
        return search;
    }

    /** The remembered searches, the newest first */
    public List<Search> all() {
        return List.copyOf(searches);
    }
}
