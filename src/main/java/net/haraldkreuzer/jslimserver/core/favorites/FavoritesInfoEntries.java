package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.menu.info.StreamInfoMenu;
import jakarta.annotation.PostConstruct;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.info.AlbumInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.ArtistInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenu.Provider;
import net.haraldkreuzer.jslimserver.core.menu.info.PlaylistInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.TrackInfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryFavorite;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The entry of the favorites in the info menus of a track, a stream, an album, an artist and a playlist (Perl:
 * Slim::Plugin::Favorites::Plugin trackInfoHandler, albumInfoHandler, artistInfoHandler, playlistInfoHandler —
 * registerInfoProvider favorites after playitem): save it as a favorite, or remove it if it is one.
 */
@Component
public class FavoritesInfoEntries {

    private final Favorites favorites;
    private final Translations translations;
    private final TrackInfoMenu trackInfo;
    private final StreamInfoMenu streamInfo;
    private final AlbumInfoMenu albumInfo;
    private final ArtistInfoMenu artistInfo;
    private final PlaylistInfoMenu playlistInfo;

    public FavoritesInfoEntries(Favorites favorites, Translations translations, TrackInfoMenu trackInfo,
                                StreamInfoMenu streamInfo, AlbumInfoMenu albumInfo, ArtistInfoMenu artistInfo,
                                PlaylistInfoMenu playlistInfo) {
        this.favorites = favorites;
        this.translations = translations;
        this.trackInfo = trackInfo;
        this.streamInfo = streamInfo;
        this.albumInfo = albumInfo;
        this.artistInfo = artistInfo;
        this.playlistInfo = playlistInfo;
    }

    /** Perl: initPlugin — the info providers */
    @PostConstruct
    void register() {
        trackInfo.register(Provider.after("favorites", "playitem", (MenuContext c, TrackInfoMenu.About a) ->
                entry(c, a.track().getUrl(), a.track().getTitle())));
        streamInfo.register(Provider.after("favorites", "playitem", (MenuContext c, StreamInfoMenu.About a) ->
                entry(c, a.track().getUrl(), a.title())));
        albumInfo.register(Provider.after("favorites", "playitem", (MenuContext c, AlbumInfoMenu.About a) ->
                entry(c, LibraryFavorite.url(new LibraryObject.Album(a.album().getId(), a.album().getTitle(), null,
                        null), a.album().getTitle()), a.album().getTitle())));
        artistInfo.register(Provider.after("favorites", "playitem", (MenuContext c, Contributor a) ->
                entry(c, LibraryFavorite.url(new LibraryObject.Artist(a.getId(), a.getName()), a.getName()),
                        a.getName())));
        playlistInfo.register(Provider.after("favorites", "playitem", (MenuContext c, Track p) ->
                entry(c, p.getUrl(), p.getTitle())));
    }

    /**
     * Perl: _objectInfoHandler — "Save to Favorites" or, if the URL is a favorite (findUrl), "Remove from Favorites";
     * with the texts of SqueezePlay in its menu mode (JIVE_SAVE_TO_FAVORITES, JIVE_DELETE_FROM_FAVORITES). Perl
     * translates with cstring($client, …): without a player in the server's language, not in the request's.
     *
     * @param title the name of the object (Perl: $obj->name for an artist, else $obj->title)
     */
    private List<DisplayEntry> entry(MenuContext context, String url, String title) {
        if (url == null) return List.of();
        boolean saved = favorites.find(url).isPresent();
        String token = context.actionEntries()
                ? saved ? "JIVE_DELETE_FROM_FAVORITES" : "JIVE_SAVE_TO_FAVORITES"
                : saved ? "FAVORITES_REMOVE" : "FAVORITES_SAVE";
        MenuText text = context.player() != null ? MenuText.token(token)
                : MenuText.text(translations.text(translations.serverLanguage(), token));
        return List.of(new DisplayEntry.FavoriteEntry(text, url, title, saved));
    }
}
