package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Random Mix on the controllers (Perl: Slim::Plugin::RandomPlay::Plugin initPlugin registerPluginMenu,
 * chooseGenresMenu — a part of the core here): the node under My Music with the four mixes, the genres and the entry that
 * ends the mix; the genres as checkboxes.
 * <p>
 * Unlike Perl: no entry "Use library view" (randomchooselibrary) — the core has no library filter for the mixes.
 */
@Component
public class JiveRandomMixRenderer implements CommandRegistrar {

    private final RandomMix randomMix;
    private final Translations translations;

    public JiveRandomMixRenderer(RandomMix randomMix, Translations translations) {
        this.randomMix = randomMix;
        this.translations = translations;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("randomplaygenrelist", "_index", "_quantity"), 1, 1, 0, this::genreList);
    }

    /** Perl: the items of registerPluginMenu — the mixes play and go to Now Playing, the node is a text list */
    public List<Map<String, Object>> menu() {
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(mix("RANDOMMIX_TRACK", "randomtracks", 10, "tracks"));
        items.add(mix("RANDOMMIX_ALBUM", "randomalbums", 20, "albums"));
        items.add(mix("RANDOMMIX_CONTRIBUTOR", "randomartists", 30, "contributors"));
        items.add(mix("RANDOMMIX_YEAR", "randomyears", 40, "year"));
        items.add(map("text", translations.text("RANDOMMIX_CHOOSE_GENRES"), "id", "randomchoosegenres", "weight", 50,
                "window", map("titleStyle", "random"), "node", "randomplay",
                "actions", map("go", command(List.of("randomplaygenrelist")))));
        Map<String, Object> disable = command(List.of("randomplay", "disable"));
        items.add(map("text", translations.text("RANDOMMIX_DISABLE"), "id", "randomdisable", "weight", 100,
                "style", "itemplay", "nextWindow", "refresh", "node", "randomplay", "actions", map("play", disable, "go", disable)));
        // Perl: MENU_WEIGHT 60, the node of the mixes
        items.add(map("text", translations.text("RANDOMMIX"), "weight", 60, "id", "randomplay", "node", "myMusic",
                "isANode", 1, "windowStyle", "text_list", "window", map("titleStyle", "random")));
        return items;
    }

    private Map<String, Object> mix(String token, String id, int weight, String mode) {
        Map<String, Object> play = command(List.of("randomplay", mode));
        return map("text", translations.text(token), "id", id, "weight", weight, "style", "itemplay",
                "nextWindow", "nowPlaying", "node", "randomplay", "actions", map("play", play, "go", play));
    }

    /**
     * Perl: chooseGenresMenu (randomplaygenrelist) — select all, select none, then each genre as a checkbox that
     * switches it in or out of the mixes
     */
    public void genreList(Request request) {
        List<Map<String, Object>> menu = new ArrayList<>();
        menu.add(map("text", translations.text("RANDOMMIX_SELECT_ALL"), "nextWindow", "refresh",
                "actions", map("go", command(List.of("randomplaygenreselectall", 1)))));
        menu.add(map("text", translations.text("RANDOMMIX_SELECT_NONE"), "nextWindow", "refresh",
                "actions", map("go", command(List.of("randomplaygenreselectall", 0)))));
        randomMix.genres().forEach((genre, included) -> menu.add(map("text", genre, "checkbox", included ? 1 : 0,
                "actions", map("on", command(List.of("randomplaychoosegenre", genre, 1)),
                        "off", command(List.of("randomplaychoosegenre", genre, 0))))));
        JiveSupport.sliceAndShip(request, menu);
    }

    private static Map<String, Object> command(List<Object> cmd) {
        return map("player", 0, "cmd", cmd);
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return map;
    }
}
