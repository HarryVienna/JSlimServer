package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** What a preset of an entry of My Music keeps (Perl: favorites_url of BrowseLibrary) */
class LibraryFavoriteTest {

    private static LibraryEntry entry(String title, LibraryObject object) {
        return new LibraryEntry(new MenuText.Literal(title), null, null, null, object, null, null);
    }

    @Test
    void anArtistAlbumGenreOrYear_asItsDbUrl_escapedLikeUriEscapeUtf8() {
        assertThat(LibraryFavorite.of(entry("Röyksopp (Live!)", new LibraryObject.Artist(1, "Röyksopp (Live!)")), TestTexts.MENU_TEXTS))
                .hasValue(new Playable("db:contributor.name=R%C3%B6yksopp%20(Live!)", "Röyksopp (Live!)",
                        UrlKind.PLAYLIST, Optional.empty(), Optional.empty()));
        assertThat(LibraryFavorite.of(entry("70's Collection", new LibraryObject.Album(2, "70's Collection", null, null)), TestTexts.MENU_TEXTS))
                .map(Playable::url).hasValue("db:album.title=70's%20Collection");
        assertThat(LibraryFavorite.of(entry("Rock & Roll", new LibraryObject.Genre(3, "Rock & Roll")), TestTexts.MENU_TEXTS))
                .map(Playable::url).hasValue("db:genre.name=Rock%20%26%20Roll");
        assertThat(LibraryFavorite.of(entry("1979", new LibraryObject.Year(1979)), TestTexts.MENU_TEXTS))
                .map(Playable::url).hasValue("db:year.id=1979");
    }

    @Test
    void aPlaylistAndATrack_byTheirUrl() {
        assertThat(LibraryFavorite.of(entry("Mix", new LibraryObject.Playlist(4, "Mix", "file:///mix.m3u", false, false)), TestTexts.MENU_TEXTS))
                .hasValue(new Playable("file:///mix.m3u", "Mix", UrlKind.PLAYLIST, Optional.empty(), Optional.empty()));
        assertThat(LibraryFavorite.of(new TrackEntry(new MenuText.Literal("Song"), null, null, 5, "file:///song.flac",
                0, null, true), TestTexts.MENU_TEXTS)).hasValue(Playable.audio("file:///song.flac", "Song"));
    }

    @Test
    void aStation_withItsLogo_aCoverOfTheLibraryIsNotKept() {
        assertThat(LibraryFavorite.of(new BrowseNode.UrlEntry(new MenuText.Literal("SWR3"), "http://swr3/stream",
                new Image.Url("http://swr3/logo.png"), null), TestTexts.MENU_TEXTS))
                .hasValue(Playable.audio("http://swr3/stream", "SWR3", Optional.of("http://swr3/logo.png")));
        assertThat(LibraryFavorite.of(new BrowseNode.UrlEntry(new MenuText.Literal("Song"), "file:///song.flac",
                UrlKind.AUDIO, new Image.Cover("5")), TestTexts.MENU_TEXTS)).map(Playable::image)
                .hasValue(Optional.empty());
    }

    @Test
    void whatHasNoUrl_keepsNothing() {
        assertThat(LibraryFavorite.of(entry("Music", new LibraryObject.MusicFolder(6)), TestTexts.MENU_TEXTS)).isEmpty();
        assertThat(LibraryFavorite.of(entry("All Songs", new LibraryObject.AllSongs()), TestTexts.MENU_TEXTS)).isEmpty();
    }
}
