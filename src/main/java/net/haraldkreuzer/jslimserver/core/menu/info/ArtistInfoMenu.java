package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The menu of an artist: add all of its tracks to the end, play them next, play them (Perl: Slim::Menu::ArtistInfo —
 * only for SqueezePlay and with a player; the entry of the favorites follows after playitem, core.favorites
 * FavoritesInfoEntries).
 */
@Service
public class ArtistInfoMenu extends InfoMenu<Contributor> {

    public ArtistInfoMenu() {
        register(Provider.after("addartist", "top", (MenuContext c, Contributor a) ->
                enqueue(c, a, Placement.END, "ADD_TO_END")).onlyAsActionEntries());
        register(Provider.after("addartistnext", "addartist", (MenuContext c, Contributor a) ->
                enqueue(c, a, Placement.NEXT, "PLAY_NEXT")).onlyAsActionEntries());
        register(Provider.after("playitem", "addartistnext", (MenuContext c, Contributor a) ->
                enqueue(c, a, Placement.PLAY, "PLAY")).onlyAsActionEntries());
    }

    @Override
    protected String name() {
        return "ARTIST_INFO";
    }

    @Override
    protected MenuText title(MenuContext context, Contributor artist) {
        return MenuText.text(artist.getName());
    }

    /** Perl: addArtist / playArtist — nothing without a player */
    private static List<DisplayEntry> enqueue(MenuContext context, Contributor artist, Placement placement, String token) {
        if (context.player() == null) return List.of();
        return List.of(new Enqueue(MenuText.token(token), new Playable.Artist(artist.getId()), placement));
    }
}
