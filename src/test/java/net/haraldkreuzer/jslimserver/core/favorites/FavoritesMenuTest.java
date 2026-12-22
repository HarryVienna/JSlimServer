package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static net.haraldkreuzer.jslimserver.TestTexts.MENU_TEXTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The favorites as a menu (Perl: OpmlFavorites xmlbrowser, _urlindex icons, cliBrowse search) */
class FavoritesMenuTest {

    private static final String TRACK = "file:///music/a.flac";

    @TempDir
    Path prefs;

    private SettingsStore store;
    private Favorites favorites;
    private FavoritesMenu menu;

    @BeforeEach
    void setUp() {
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        favorites = new Favorites(store, new RemoteTracks(), TestProtocols.HANDLERS);
        LibraryCatalog catalog = mock(LibraryCatalog.class);
        Track track = new Track();
        track.setId(1748L);
        track.setUrl(TRACK);
        track.setCover("123");
        when(catalog.trackByUrl(anyString())).thenReturn(Optional.empty());
        when(catalog.trackByUrl(TRACK)).thenReturn(Optional.of(track));
        DbUrls dbUrls = mock(DbUrls.class);
        Album album = new Album();
        album.setArtwork("c34a578c");
        when(dbUrls.album(anyString())).thenReturn(Optional.empty());
        when(dbUrls.album("db:album.title=Meds")).thenReturn(Optional.of(album));
        album.setId(7L);
        when(dbUrls.single(anyString())).thenReturn(Optional.empty());
        when(dbUrls.single("db:album.title=Meds")).thenReturn(Optional.of(new DbUrls.Single.OfAlbum(album)));
        menu = new FavoritesMenu(favorites, catalog, dbUrls, TestProtocols.HANDLERS,
                new MediaUrls(TestProtocols.HANDLERS));
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private void entry(FavoritePath at, String title, String url, UrlKind kind, String icon) {
        favorites.insert(at, Favorite.entry(title, url, kind, Optional.ofNullable(icon), Optional.empty()));
    }

    @Test
    void entriesFoldersAndTheirPictures() {
        entry(FavoritePath.TOP, "A", TRACK, UrlKind.AUDIO, "html/images/old.png");
        entry(FavoritePath.TOP, "Meds", "db:album.title=Meds", UrlKind.PLAYLIST, null);
        favorites.insert(FavoritePath.TOP, Favorite.folder("Radio"));
        entry(FavoritePath.of(2, 0), "FM4", "http://fm4/stream", UrlKind.AUDIO, null);
        entry(FavoritePath.of(2, 1), "Logo", "http://x/stream", UrlKind.AUDIO, "http://x/logo.png");
        entry(FavoritePath.TOP, "Artist", "db:contributor.name=Placebo", UrlKind.PLAYLIST, null);
        entry(FavoritePath.TOP, "Other", "spotify:album:1", UrlKind.PLAYLIST, null);

        BrowseNode.Folder top = menu.menu(null, false);
        assertThat(MENU_TEXTS.render(top.title(), TextForm.FULL)).isEqualTo("Favorites");
        // Perl: _urlindex — the cover of a track or an album is looked up again, whatever icon was kept
        assertThat(image(top, 0)).isEqualTo(new Image.Icon("music/1748/cover.png"));
        assertThat(image(top, 1)).isEqualTo(new Image.Icon("music/c34a578c/cover.png"));
        BrowseNode.Folder radio = (BrowseNode.Folder) top.items().get(2);
        assertThat(radio.image()).isEqualTo(new Image.Icon("html/images/favorites.png"));
        assertThat(((BrowseNode.UrlEntry) radio.items().get(0)).image()).isEqualTo(new Image.Icon("html/images/radio.png"));
        assertThat(((BrowseNode.UrlEntry) radio.items().get(1)).image()).isEqualTo(new Image.Url("http://x/logo.png"));
        assertThat(image(top, 3)).isEqualTo(new Image.Icon("html/images/artists.png"));
        assertThat(image(top, 4)).isEqualTo(new Image.Icon("html/images/favorites.png"));
    }

    @Test
    void aSearchFindsTheEntriesInAllFolders() {
        entry(FavoritePath.TOP, "Meds", "db:album.title=Meds", UrlKind.PLAYLIST, null);
        favorites.insert(FavoritePath.TOP, Favorite.folder("Medley"));
        entry(FavoritePath.of(1, 0), "FM4 Medley", "http://fm4/stream", UrlKind.AUDIO, null);

        BrowseNode.Folder found = menu.menu("med", false);
        assertThat(MENU_TEXTS.render(found.title(), TextForm.FULL)).isEqualTo("Favorites (\"med\")");
        assertThat(found.items()).extracting(item -> MENU_TEXTS.render(item.title(), TextForm.FULL))
                .containsExactly("Meds", "FM4 Medley");
    }

    @Test
    void inAMenuAFavoriteOfTheLibraryOpensItsList() {
        // Perl: _prepareDbItems — only for a menu (xmlbrowser without dontBrowseDb)
        entry(FavoritePath.TOP, "Meds", "db:album.title=Meds", UrlKind.PLAYLIST, null);
        entry(FavoritePath.TOP, "Gone", "db:album.title=Gone", UrlKind.PLAYLIST, null);

        BrowseNode.UrlEntry meds = (BrowseNode.UrlEntry) menu.menu(null, true).items().get(0);
        assertThat(meds.opens()).isInstanceOf(LibraryRef.Tracks.class);
        assertThat(((LibraryRef.Tracks) meds.opens()).filter().albumId()).isEqualTo(7L);
        assertThat(meds.plays()).isEqualTo(meds.opens());
        assertThat(((BrowseNode.UrlEntry) menu.menu(null, true).items().get(1)).opens()).isNull();
        assertThat(((BrowseNode.UrlEntry) menu.menu(null, false).items().get(0)).opens()).isNull();
    }

    private static Image image(BrowseNode.Folder folder, int index) {
        return ((BrowseNode.UrlEntry) folder.items().get(index)).image();
    }
}
