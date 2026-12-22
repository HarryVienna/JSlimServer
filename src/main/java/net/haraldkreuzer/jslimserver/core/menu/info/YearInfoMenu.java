package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The menu of a year: add all of its tracks to the end, play them next, play them (Perl: Slim::Menu::YearInfo — only
 * for SqueezePlay and with a player). The title is the year.
 */
@Service
public class YearInfoMenu extends InfoMenu<Integer> {

    public YearInfoMenu() {
        register(Provider.after("addyear", "top", (MenuContext c, Integer y) ->
                enqueue(c, y, Placement.END, "ADD_TO_END")).onlyAsActionEntries());
        register(Provider.after("addyearnext", "addyear", (MenuContext c, Integer y) ->
                enqueue(c, y, Placement.NEXT, "PLAY_NEXT")).onlyAsActionEntries());
        register(Provider.after("playitem", "addyearnext", (MenuContext c, Integer y) ->
                enqueue(c, y, Placement.PLAY, "PLAY")).onlyAsActionEntries());
    }

    @Override
    protected String name() {
        return "YEAR_INFO";
    }

    @Override
    protected MenuText title(MenuContext context, Integer year) {
        return MenuText.text(year);
    }

    /** Perl: addYear / playYear — nothing without a player */
    private static List<DisplayEntry> enqueue(MenuContext context, Integer year, Placement placement, String token) {
        if (context.player() == null) return List.of();
        return List.of(new Enqueue(MenuText.token(token), new Playable.Year(year), placement));
    }
}
