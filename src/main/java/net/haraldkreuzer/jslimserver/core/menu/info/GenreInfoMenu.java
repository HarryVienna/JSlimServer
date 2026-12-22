package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The menu of a genre: add all of its tracks to the end, play them next, play them (Perl: Slim::Menu::GenreInfo —
 * only for SqueezePlay and with a player).
 */
@Service
public class GenreInfoMenu extends InfoMenu<Genre> {

    public GenreInfoMenu() {
        register(Provider.after("addgenre", "top", (MenuContext c, Genre g) ->
                enqueue(c, g, Placement.END, "ADD_TO_END")).onlyAsActionEntries());
        register(Provider.after("addgenrenext", "addgenre", (MenuContext c, Genre g) ->
                enqueue(c, g, Placement.NEXT, "PLAY_NEXT")).onlyAsActionEntries());
        register(Provider.after("playitem", "addgenrenext", (MenuContext c, Genre g) ->
                enqueue(c, g, Placement.PLAY, "PLAY")).onlyAsActionEntries());
    }

    @Override
    protected String name() {
        return "GENRE_INFO";
    }

    @Override
    protected MenuText title(MenuContext context, Genre genre) {
        return MenuText.text(genre.getName());
    }

    /** Perl: addGenre / playGenre — nothing without a player */
    private static List<DisplayEntry> enqueue(MenuContext context, Genre genre, Placement placement, String token) {
        if (context.player() == null) return List.of();
        return List.of(new Enqueue(MenuText.token(token), new Playable.Genre(genre.getId()), placement));
    }
}
