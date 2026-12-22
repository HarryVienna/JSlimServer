package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu;
import net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Entry;
import net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Place;
import net.haraldkreuzer.jslimserver.core.menu.search.RecentSearches;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The settings items of a controller's home menu (Perl: Slim::Control::Jive playerSettingsMenu) */
class JiveHomeRendererTest {

    private static final PlayerId BOOM_ID = PlayerId.of("00:04:20:12:34:56");
    private static final PlayerId CLASSIC_ID = PlayerId.of("00:04:20:06:00:01");

    private final Players players = new Players();
    private final Player boom = players.connect(BOOM_ID, TestDevice.silent(), DeviceProfiles.of(10, 60, BOOM_ID, ""),
            "60");
    private final Player classic = players.connect(CLASSIC_ID, TestDevice.silent(),
            DeviceProfiles.of(4, 137, CLASSIC_ID, ""), "137");
    private final ControllerMenu controllerMenu = mock(ControllerMenu.class);
    private final JiveHomeRenderer renderer = new JiveHomeRenderer(controllerMenu, mock(RecentSearches.class),
            mock(JiveSettingsRenderer.class), TestTexts.TRANSLATIONS,
            TestTexts.MENU_TEXTS, mock(JiveRandomMixRenderer.class));

    private Map<String, Object> playerName(Player player) {
        when(controllerMenu.settings(player)).thenReturn(List.of(new Entry.PlayerName("Kitchen"),
                new Entry.Opens(ControllerMenu.Dialog.SLEEP, Place.SETTINGS)));
        return renderer.playerSettingsMenu(player).getFirst();
    }

    @Test
    void theTextOfASettingsItem_isTheShortFormOnABoom() {
        Map<String, Object> item = playerName(boom);
        assertThat(item.get("id")).isEqualTo("settingsPlayerNameChange");
        assertThat(item.get("text")).isEqualTo(TestTexts.TRANSLATIONS.text("INFORMATION_PLAYER_NAME_ABBR"));
    }

    @Test
    void theTextOfASettingsItem_isTheFullFormElsewhere() {
        assertThat(playerName(classic).get("text"))
                .isEqualTo(TestTexts.TRANSLATIONS.text("INFORMATION_PLAYER_NAME"));
        // a text without a short form is the same on every player
        playerName(boom);
        assertThat(renderer.playerSettingsMenu(boom).getLast().get("text"))
                .isEqualTo(TestTexts.TRANSLATIONS.text("SLEEP"));
    }

    @Test
    void theNodesAsJiveRegistersThem() {
        MyMusic.Node newMusic = new MyMusic.Node("myMusicNewMusic", "BROWSE_NEW_MUSIC",
                new LibraryRef.Albums(LibraryFilter.NONE, AlbumSort.NEW, null), "BROWSE_NEW_MUSIC", null, 50);
        assertThat(JiveHomeRenderer.nodeParams(newMusic))
                .containsExactly(Map.entry("mode", "albums"), Map.entry("sort", "new"), Map.entry("wantMetadata", "1"));
        MyMusic.Node allArtists = new MyMusic.Node("myMusicArtistsAllArtists", "BROWSE_BY_ALL_ARTISTS",
                new LibraryRef.Artists(LibraryFilter.NONE.withRoles(List.of(ContributorRole.ALBUMARTIST,
                        ContributorRole.ARTIST)), null), "ALL_ARTISTS", "html/images/artists.png", 11);
        assertThat(JiveHomeRenderer.nodeParams(allArtists))
                .containsExactly(Map.entry("mode", "artists"), Map.entry("role_id", "ALBUMARTIST,ARTIST"));
    }
}
