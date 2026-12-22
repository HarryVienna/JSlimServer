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
 * The menu of a music folder: add it to the end, play it next, play it (Perl: Slim::Menu::FolderInfo — only for
 * SqueezePlay and with a player).
 */
@Service
public class FolderInfoMenu extends InfoMenu<Playable.MusicFolder> {

    public FolderInfoMenu() {
        register(Provider.after("addFolder", "top", (MenuContext c, Playable.MusicFolder f) ->
                enqueue(c, f, Placement.END, "ADD_TO_END")).onlyAsActionEntries());
        register(Provider.after("addFolderNext", "addFolder", (MenuContext c, Playable.MusicFolder f) ->
                enqueue(c, f, Placement.NEXT, "PLAY_NEXT")).onlyAsActionEntries());
        register(Provider.after("playItem", "addFolderNext", (MenuContext c, Playable.MusicFolder f) ->
                enqueue(c, f, Placement.PLAY, "PLAY")).onlyAsActionEntries());
    }

    @Override
    protected String name() {
        return "FOLDER_INFO";
    }

    /** Perl: addFolder / playFolder — nothing without a player */
    private static List<DisplayEntry> enqueue(MenuContext context, Playable.MusicFolder folder, Placement placement,
                                          String token) {
        if (context.player() == null) return List.of();
        return List.of(new Enqueue(MenuText.token(token), folder, placement));
    }
}
