package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The menu of a saved playlist: the number of its tracks, add it to the end, play it next, play it, delete it (Perl:
 * Slim::Menu::PlaylistInfo — the entries only with a player, all but the count only for SqueezePlay). A saved
 * playlist is a track of the library, its entries are playlist tracks.
 * <p>
 * The delete entry comes after the entry of the favorites (Perl: deleteplaylist after favorites;
 * core.favorites.FavoritesInfoEntries registers it after playitem).
 */
@Service
public class PlaylistInfoMenu extends InfoMenu<Track> {

    private final PlaylistService playlists;
    private final Translations translations;

    public PlaylistInfoMenu(PlaylistService playlists, Translations translations) {
        this.translations = translations;
        this.playlists = playlists;

        register(Provider.after("playlistitemcount", "top", this::itemCount));
        register(Provider.after("addplaylist", "playlistitemcount", (MenuContext c, Track p) ->
                enqueue(c, p, Placement.END, "ADD_TO_END")).onlyAsActionEntries());
        register(Provider.after("addplaylistnext", "addplaylist", (MenuContext c, Track p) ->
                enqueue(c, p, Placement.NEXT, "PLAY_NEXT")).onlyAsActionEntries());
        register(Provider.after("playitem", "addplaylistnext", (MenuContext c, Track p) ->
                enqueue(c, p, Placement.PLAY, "PLAY")).onlyAsActionEntries());
        // Perl: after favorites (the entry of the favorites, core.favorites.FavoritesInfoEntries)
        register(Provider.after("deleteplaylist", "favorites", PlaylistInfoMenu::delete).onlyAsActionEntries());
    }

    @Override
    protected String name() {
        return "PLAYLIST_INFO";
    }

    @Override
    protected MenuText title(MenuContext context, Track playlist) {
        return MenuText.text(playlist.getTitle());
    }

    /**
     * Perl: playlistItemCount — "Total Tracks 1,234", only with a player. Without a colon: Perl's cstring('COLON')
     * passes the token as the client and gives an empty string (checked against LMS 8.3.0: playlistinfo_menu).
     */
    private List<DisplayEntry> itemCount(MenuContext context, Track playlist) {
        if (context.player() == null) return List.of();
        int count = playlists.trackCount(playlist.getId());
        return List.of(new DisplayEntry.Text(MenuText.join(MenuText.token("INFORMATION_TRACKS"),
                MenuText.text(" " + translations.delimitThousands(count)))));
    }

    /** Perl: addPlaylist / playPlaylist — nothing without a player */
    private static List<DisplayEntry> enqueue(MenuContext context, Track playlist, Placement placement, String token) {
        if (context.player() == null) return List.of();
        return List.of(new Enqueue(MenuText.token(token), new Playable.SavedPlaylist(playlist.getId()), placement));
    }

    /** Perl: deletePlaylist — "Delete Playlist %s"; the line break of the string (bug 8670) becomes a space */
    private static List<DisplayEntry> delete(MenuContext context, Track playlist) {
        if (context.player() == null) return List.of();
        MenuText title = new MenuText.OneLine(MenuText.token("JIVE_DELETE_PLAYLIST", playlist.getTitle()));
        return List.of(new DisplayEntry.DeletePlaylist(title, playlist.getId(), playlist.getTitle(), playlist.getUrl()));
    }
}
