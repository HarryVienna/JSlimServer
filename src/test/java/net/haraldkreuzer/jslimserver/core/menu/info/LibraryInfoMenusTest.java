package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The menus of an artist, genre, year and saved playlist (Perl: Slim::Menu::ArtistInfo, GenreInfo, YearInfo,
 * PlaylistInfo): their entries with and without a player and in the menu mode of SqueezePlay.
 */
class LibraryInfoMenusTest {

    private static final MenuContext JIVE = new MenuContext(mock(Player.class), true);
    private static final MenuContext NO_PLAYER = new MenuContext(null, true);
    private static final MenuContext NOT_MENU_MODE = new MenuContext(mock(Player.class), false);

    private static List<Playable> playables(DisplayEntry.Folder menu) {
        return menu.items().stream().filter(Enqueue.class::isInstance).map(i -> ((Enqueue) i).what()).toList();
    }

    private static List<Placement> placements(DisplayEntry.Folder menu) {
        return menu.items().stream().filter(Enqueue.class::isInstance).map(i -> ((Enqueue) i).placement()).toList();
    }

    @Test
    void anArtistIsAddedPlayedNextAndPlayed() {
        Contributor placebo = new Contributor();
        placebo.setId(528L);
        placebo.setName("Placebo");
        DisplayEntry.Folder menu = new ArtistInfoMenu().menu(JIVE, placebo);

        assertThat(menu.title()).isEqualTo(MenuText.text("Placebo"));
        assertThat(placements(menu)).containsExactly(Placement.END, Placement.NEXT, Placement.PLAY);
        assertThat(playables(menu)).containsOnly(new Playable.Artist(528));
        assertThat(new ArtistInfoMenu().menu(NO_PLAYER, placebo).items()).isEmpty();
        assertThat(new ArtistInfoMenu().menu(NOT_MENU_MODE, placebo).items()).isEmpty();
    }

    @Test
    void aGenreAndAYear() {
        Genre rock = new Genre();
        rock.setId(3L);
        rock.setName("Rock");
        assertThat(playables(new GenreInfoMenu().menu(JIVE, rock))).containsOnly(new Playable.Genre(3));

        DisplayEntry.Folder year = new YearInfoMenu().menu(JIVE, 2006);
        assertThat(year.title()).isEqualTo(MenuText.text("2006"));
        assertThat(placements(year)).containsExactly(Placement.END, Placement.NEXT, Placement.PLAY);
        assertThat(playables(year)).containsOnly(new Playable.Year(2006));
    }

    @Test
    void aPlaylistHasItsCountTheThreeAndItsDelete() {
        Track playlist = new Track();
        playlist.setId(77L);
        playlist.setTitle("Party");
        playlist.setUrl("file:///C:/Playlists/Party.m3u");
        PlaylistService playlists = mock(PlaylistService.class);
        when(playlists.trackCount(77L)).thenReturn(3);
        PlaylistInfoMenu info = new PlaylistInfoMenu(playlists, TestTexts.TRANSLATIONS);
        // Perl: deleteplaylist after favorites — the entry of the favorites, here without entries
        info.register(InfoMenu.Provider.after("favorites", "playitem", (MenuContext c, Track p) -> List.of()));

        List<DisplayEntry> items = info.menu(JIVE, playlist).items();
        assertThat(items).hasSize(5);
        assertThat(items.getFirst()).isInstanceOf(DisplayEntry.Text.class);
        assertThat(items.getFirst().title()).isEqualTo(MenuText.join(MenuText.token("INFORMATION_TRACKS"),
                MenuText.text(" 3")));
        assertThat(items.subList(1, 4)).extracting(i -> ((Enqueue) i).what()).containsOnly(new Playable.SavedPlaylist(77));
        assertThat(items.getLast()).isInstanceOfSatisfying(DisplayEntry.DeletePlaylist.class, d -> {
            assertThat(d.playlistId()).isEqualTo(77);
            assertThat(d.name()).isEqualTo("Party");
            assertThat(d.url()).isEqualTo("file:///C:/Playlists/Party.m3u");
        });

        // the count also outside the menu mode, but nothing without a player
        assertThat(info.menu(NOT_MENU_MODE, playlist).items()).singleElement().isInstanceOf(DisplayEntry.Text.class);
        assertThat(info.menu(NO_PLAYER, playlist).items()).isEmpty();
    }
}
