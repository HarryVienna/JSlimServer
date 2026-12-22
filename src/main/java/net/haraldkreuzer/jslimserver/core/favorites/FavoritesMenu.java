package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The favorites as a menu (Perl: Slim::Plugin::Favorites::OpmlFavorites xmlbrowser, cliBrowse with search): a
 * folder is a folder, an entry an entry with its URL and its picture. In a menu a favorite of an album, an artist or
 * a genre opens its list of the library (Perl: _prepareDbItems, _dbItem): the tracks of the album, the albums of the
 * artist, the artists of the genre.
 * <p>
 * Unlike Perl: Perl makes such a favorite a list also when its album, artist or genre is not in the library (it opens
 * an "Empty"); here it stays an entry that plays its URL.
 */
@Component
public class FavoritesMenu {

    /** Perl: OpmlFavorites icon — the picture of a favorite whose URL has none, and of a folder */
    static final String FAVORITES_ICON = "html/images/favorites.png";

    private final Favorites favorites;
    private final LibraryCatalog catalog;
    private final DbUrls dbUrls;
    private final ProtocolHandlers protocols;
    private final MediaUrls mediaUrls;

    public FavoritesMenu(Favorites favorites, LibraryCatalog catalog, DbUrls dbUrls, ProtocolHandlers protocols,
                         MediaUrls mediaUrls) {
        this.protocols = protocols;
        this.mediaUrls = mediaUrls;
        this.favorites = favorites;
        this.catalog = catalog;
        this.dbUrls = dbUrls;
    }

    /**
     * The menu of the favorites; with a search only the entries whose title has the words, from all folders, and the
     * words in the title (Perl: cliBrowse — _search, title . ' ("search")')
     *
     * @param openLibrary favorites of the library open their lists (Perl: xmlbrowser without dontBrowseDb — for a
     *                    menu, not for the CLI)
     */
    @Transactional(readOnly = true)
    public BrowseNode.Folder menu(String search, boolean openLibrary) {
        List<Favorite> shown = favorites.top();
        MenuText title = MenuText.token("FAVORITES");
        if (search != null && !search.isEmpty()) {
            shown = search(shown, search.toLowerCase(Locale.ROOT));
            title = MenuText.join(title, MenuText.text(" (\"" + search + "\")"));
        }
        return new BrowseNode.Folder(title, items(shown, openLibrary));
    }

    private List<BrowseNode> items(List<Favorite> level, boolean openLibrary) {
        List<BrowseNode> items = new ArrayList<>();
        for (Favorite favorite : level) {
            if (favorite.isFolder()) {
                items.add(new BrowseNode.Folder(MenuText.text(favorite.title()), items(favorite.items(), openLibrary),
                        new Image.Icon(FAVORITES_ICON)));
            } else {
                String url = favorite.url().orElseThrow();
                MenuText title = MenuText.text(favorite.title());
                Image image = image(url, favorite.image());
                Optional<DbUrls.Single> single = openLibrary ? dbUrls.single(url) : Optional.empty();
                items.add(single.map(s -> libraryEntry(title, url, image, s)).orElseGet(() ->
                        new BrowseNode.UrlEntry(title, url, favorite.kind().orElseThrow(), image)));
            }
        }
        return items;
    }

    /**
     * Perl: _dbItem — the list of the library a favorite opens, with library_id -1 (the whole library): the album's
     * tracks, the artist's albums, the genre's artists; it plays their tracks
     */
    private static BrowseNode.UrlEntry libraryEntry(MenuText title, String url, Image image, DbUrls.Single single) {
        LibraryFilter whole = LibraryFilter.NONE.withLibrary("-1");
        LibraryFilter of = switch (single) {
            case DbUrls.Single.OfAlbum a -> whole.withAlbum(a.album().getId());
            case DbUrls.Single.OfArtist a -> whole.withArtist(a.artist().getId());
            case DbUrls.Single.OfGenre g -> whole.withGenres(List.of(g.genre().getId()));
        };
        LibraryRef opens = switch (single) {
            case DbUrls.Single.OfAlbum a -> new LibraryRef.Tracks(of, TrackSort.ALBUMTRACK, null);
            case DbUrls.Single.OfArtist a -> new LibraryRef.Albums(of, null, null);
            case DbUrls.Single.OfGenre g -> new LibraryRef.Artists(of, null);
        };
        LibraryRef plays = opens instanceof LibraryRef.Tracks ? opens : new LibraryRef.Tracks(of, TrackSort.ALBUMTRACK, null);
        return new BrowseNode.UrlEntry(title, url, UrlKind.PLAYLIST, image, opens, plays);
    }

    /** Perl: _search — the entries with a URL whose title has the words, in folders too, in order */
    private static List<Favorite> search(List<Favorite> level, String words) {
        List<Favorite> found = new ArrayList<>();
        for (Favorite favorite : level) {
            if (favorite.isFolder()) found.addAll(search(favorite.items(), words));
            else if (favorite.title().toLowerCase(Locale.ROOT).contains(words)) found.add(favorite);
        }
        return found;
    }

    /**
     * Perl: OpmlFavorites _urlindex — the entry's own icon, except for a track or an album (their cover can change
     * with a rescan) unless it is a picture on the web; else the icon of the URL
     */
    private Image image(String url, Optional<String> icon) {
        boolean ownCover = url.matches("^(?:db:album|file:).*");
        if (icon.isPresent() && (!ownCover || icon.get().startsWith("http"))) {
            return icon.get().startsWith("http") ? new Image.Url(icon.get()) : new Image.Icon(icon.get());
        }
        return new Image.Icon(icon(url));
    }

    /**
     * Perl: OpmlFavorites icon — Slim::Player::ProtocolHandlers iconForURL, else the favorites icon: the cover of a
     * track or an album of the library, the icon of a stream, a playlist, an artist, a genre or a year
     */
    @Transactional(readOnly = true)
    public String icon(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("file:")) {
            // Perl: Protocols::File getIcon
            Optional<Track> track = catalog.trackByUrl(url);
            if (track.isPresent() && !PlaylistService.isPlaylist(track.get())) {
                return track.get().getCover() != null ? "music/" + track.get().getId() + "/cover.png"
                        : "html/images/cover.png";
            }
            if (track.isPresent() || ContentTypes.isPlaylist(mediaUrls.typeFromPath(url)) != null) {
                return "html/images/playlists.png";
            }
            return "html/images/cover.png";
        }
        // Perl: the remote handler's getIcon (HTTP: radio.png; the radio directories bring their own icons)
        if (protocols.isRemote(url)) return protocols.remoteIcon(url);
        if (lower.matches("^[a-z0-9\\-]*playlist:.*")) return "html/images/playlists.png";
        if (lower.startsWith("db:album.")) {
            return dbUrls.album(url).map(album -> album.getArtwork() != null
                    ? "music/" + album.getArtwork() + "/cover.png" : "html/images/albums.png")
                    .orElse("html/images/albums.png");
        }
        if (lower.startsWith("db:contributor")) return "html/images/artists.png";
        if (lower.startsWith("db:year")) return "html/images/years.png";
        if (lower.startsWith("db:genre")) return "html/images/genres.png";
        return FAVORITES_ICON;
    }
}
