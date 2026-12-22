package net.haraldkreuzer.jslimserver.core.menu.search;

import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The search over everything (Perl: Slim::Menu::GlobalSearch, BrowseLibrary _globalSearchMenu) */
class GlobalSearchTest {

    @Test
    void myMusicWithTheSearchesOfTheLibrary_eachWithTheWords() {
        BrowseNode.Folder menu = new GlobalSearch().menu(new MenuContext(null, false), "abba");

        assertThat(menu.title()).isEqualTo(MenuText.token("GLOBAL_SEARCH_IN", "abba"));
        assertThat(menu.items()).singleElement().isInstanceOfSatisfying(BrowseNode.Folder.class, myMusic -> {
            assertThat(myMusic.title()).isEqualTo(MenuText.token("MY_MUSIC"));
            assertThat(myMusic.items()).hasSize(4).allSatisfy(search -> assertThat(search)
                    .isInstanceOfSatisfying(BrowseNode.LibrarySearch.class, s -> assertThat(s.words()).isEqualTo("abba")));
            assertThat(myMusic.items()).extracting(item -> ((BrowseNode.LibrarySearch) item).recent())
                    .containsExactly("ARTISTS", "ALBUMS", "SONGS", "PLAYLISTS");
        });
    }
}
