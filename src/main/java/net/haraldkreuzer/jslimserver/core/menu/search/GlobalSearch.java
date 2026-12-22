package net.haraldkreuzer.jslimserver.core.menu.search;

import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * The search over everything that can be searched: the menu of one search with an entry per provider (Perl:
 * Slim::Menu::GlobalSearch — "Search … in:", and My Music of Slim::Menu::BrowseLibrary _globalSearchMenu with the
 * searches of the library, each with the words).
 * TODO Perl: the search providers of plugins (registerInfoProvider, registerSearchProviders)
 */
@Service
public class GlobalSearch {

    /** Perl: menu($client, {search => $words}) */
    public BrowseNode.Folder menu(MenuContext context, String words) {
        List<BrowseNode> providers = new ArrayList<>();
        providers.add(myMusic(words));
        return new BrowseNode.Folder(MenuText.token("GLOBAL_SEARCH_IN", words), providers);
    }

    /** Perl: BrowseLibrary _globalSearchMenu — My Music with the searches of the library, each with the words */
    private static BrowseNode myMusic(String words) {
        List<BrowseNode> searches = new ArrayList<>();
        for (BrowseNode item : MyMusic.searches()) {
            searches.add(item instanceof BrowseNode.LibrarySearch s ? s.withWords(words) : item);
        }
        return new BrowseNode.Folder(MenuText.token("MY_MUSIC"), searches);
    }
}
