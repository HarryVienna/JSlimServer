package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Folder;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Text;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenu.Provider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The order of the providers of a menu (Perl: Slim::Menu::Base generateInfoOrderingItem, menu). */
class InfoMenuTest {

    /** a menu whose providers each give one text with their name */
    private static class TestMenu extends InfoMenu<String> {
        @Override
        protected String name() {
            return "TEST";
        }

        void add(Provider<String> p) {
            register(p);
        }
    }

    private static Provider<String> text(String name, String after) {
        return Provider.after(name, after, (c, s) -> List.of(new Text(MenuText.text(name))));
    }

    private static List<String> titles(Folder folder) {
        return folder.items().stream().map(i -> ((MenuText.Literal) i.title()).text()).toList();
    }

    private static final MenuContext JIVE = new MenuContext(null, true);

    @Test
    void providersFollowTheOnesTheyArePlacedAfter() {
        TestMenu menu = new TestMenu();
        menu.add(text("c", "b"));
        menu.add(text("a", "top"));
        menu.add(text("b", "a"));
        // without a place: into middle, after top and its followers
        menu.add(new Provider<>("m", null, null, null, null, false, (c, s) -> List.of(new Text(MenuText.text("m")))));

        assertThat(titles(menu.menu(JIVE, "x"))).containsExactly("a", "b", "c", "m");
    }

    /** the menu is asked for by many threads at once (Jive, JSON-RPC, the player's screen): each gets the whole menu */
    @Test
    void manyAtOnceEachGetTheWholeMenu() throws Exception {
        for (int round = 0; round < 50; round++) {
            TestMenu menu = new TestMenu();
            List<String> names = new java.util.ArrayList<>();
            String previous = "top";
            for (int i = 0; i < 30; i++) {
                String name = "p" + (100 + i);
                menu.add(text(name, previous));
                names.add(name);
                previous = name;
            }
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<List<String>>> menus = new java.util.ArrayList<>();
            try (var askers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
                for (int t = 0; t < 8; t++) menus.add(askers.submit(() -> {
                    start.await();
                    return titles(menu.menu(JIVE, "x"));
                }));
                start.countDown();
            }
            for (var asked : menus) assertThat(asked.get()).containsExactlyElementsOf(names);
        }
    }

    @Test
    void childrenBecomeTheItemsOfTheirParent() {
        TestMenu menu = new TestMenu();
        menu.add(text("parent", "top"));
        menu.add(new Provider<>("child", null, null, null, "parent", false, (c, s) -> List.of(new Text(MenuText.text("child " + s)))));

        Folder folder = menu.menu(JIVE, "x");

        assertThat(folder.items()).containsExactly(new Folder(MenuText.text("parent"),
                List.of(new Text(MenuText.text("child x")))));
    }

    @Test
    void actionEntriesOnlyForClientsThatOfferThemAndFailingOnesAreLeftOut() {
        TestMenu menu = new TestMenu();
        menu.add(text("a", "top").onlyAsActionEntries());
        menu.add(Provider.after("b", "a", (c, s) -> { throw new IllegalStateException("broken"); }));
        menu.add(text("c", "b"));

        assertThat(titles(menu.menu(new MenuContext(null, false), "x"))).containsExactly("c");
        assertThat(titles(menu.menu(JIVE, "x"))).containsExactly("a", "c");
    }
}
