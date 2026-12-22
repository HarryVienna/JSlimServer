package net.haraldkreuzer.jslimserver.core.menu.home;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The home menu of a player with a display (Perl: Slim::Buttons::Home updateMenu, homeheader) */
class HomeMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final MyMusic myMusic = mock(MyMusic.class);
    private final PlayerSettingsMenu settingsMenu = mock(PlayerSettingsMenu.class);
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final MenuFeeds menuFeeds = mock(MenuFeeds.class);
    private final HomeMenu homeMenu = new HomeMenu(myMusic, settingsMenu, settings, TestTexts.MENU_TEXTS, menuFeeds);

    private static final MyMusic.Node ALBUMS = new MyMusic.Node("myMusicAlbums", "BROWSE_BY_ALBUM",
            new LibraryRef.Albums(LibraryFilter.NONE, null, null), "BROWSE_ALBUMS", null, 20);
    private static final MyMusic.Node ARTISTS = new MyMusic.Node("myMusicArtists", "BROWSE_BY_ARTIST",
            new LibraryRef.Artists(LibraryFilter.NONE, null), "BROWSE_ARTISTS", null, 10);

    private Player player(int deviceId, List<String> homeMenuSetting) {
        DeviceProfile profile = DeviceProfiles.of(deviceId, 100, ID, "");
        Player player = mock(Player.class);
        when(player.id()).thenReturn(ID);
        when(player.profile()).thenReturn(profile);
        when(settings.get(PlayerSettings.AREA, ID))
                .thenReturn(PlayerSettings.defaults(profile).withHomeMenu(homeMenuSetting));
        when(myMusic.registeredNodes()).thenReturn(List.of(ARTISTS, ALBUMS));
        when(myMusic.nodes(any())).thenReturn(List.of(ALBUMS, ARTISTS));
        when(settingsMenu.menu(any())).thenReturn(new HomeEntry.Folder(MenuText.token("SETTINGS"),
                List.of(new HomeEntry.Open(MenuText.token("INFORMATION"), HomeEntry.Opens.INFORMATION))));
        return player;
    }

    private static List<String> ids(HomeMenu.Home home) {
        return home.entries().stream().map(HomeMenu.Entry::id).toList();
    }

    @Test
    void theOptionsOfTheSetting_inItsOrder_unknownOnesLeftOut() {
        Player player = player(10, List.of("SETTINGS", "RADIO", "NOW_PLAYING", "BROWSE_MUSIC", "ALARM",
                "GLOBAL_SEARCH", "BROWSE_BY_ALBUM"));
        HomeMenu.Home home = homeMenu.home(new MenuContext(player, false));
        assertThat(ids(home)).containsExactly("SETTINGS", "NOW_PLAYING", "BROWSE_MUSIC", "ALARM", "GLOBAL_SEARCH",
                "BROWSE_BY_ALBUM");
        // a node of My Music on the home menu: its home menu name, its list
        assertThat(home.entries().getLast().item())
                .isEqualTo(new HomeEntry.LibraryNode(MenuText.token("BROWSE_ALBUMS"), ALBUMS.ref()));
        assertThat(home.title()).isEqualTo(MenuText.token("HOMEMENU"));
    }

    @Test
    void theLineIn_onlyOnAPlayerWithALineIn_andWithACableInIt() {
        // Perl: Home::updateMenu — more leakage of the LineIn plugin
        Player boom = player(10, List.of("NOW_PLAYING", "PLUGIN_LINE_IN", "SETTINGS"));
        assertThat(ids(homeMenu.home(new MenuContext(boom, false)))).containsExactly("NOW_PLAYING", "SETTINGS");
        when(boom.lineInConnected()).thenReturn(true);
        assertThat(ids(homeMenu.home(new MenuContext(boom, false))))
                .containsExactly("NOW_PLAYING", "PLUGIN_LINE_IN", "SETTINGS");
        assertThat(homeMenu.option(new MenuContext(boom, false), HomeMenu.LINE_IN))
                .contains(new HomeEntry.Open(MenuText.token("LINE_IN"), HomeEntry.Opens.LINE_IN));
        // a Squeezebox2 has none
        Player sb2 = player(4, List.of("PLUGIN_LINE_IN"));
        when(sb2.lineInConnected()).thenReturn(true);
        assertThat(homeMenu.option(new MenuContext(sb2, false), HomeMenu.LINE_IN)).isEmpty();
    }

    @Test
    void theMusicLibrary_theNodesByWeight() {
        Player player = player(4, List.of("BROWSE_MUSIC"));
        HomeEntry.Folder library = (HomeEntry.Folder) homeMenu.home(new MenuContext(player, false))
                .entries().getFirst().item();
        assertThat(library.items()).containsExactly(
                new HomeEntry.LibraryNode(MenuText.token("BROWSE_BY_ARTIST"), ARTISTS.ref()),
                new HomeEntry.LibraryNode(MenuText.token("BROWSE_BY_ALBUM"), ALBUMS.ref()),
                // Perl: RandomPlay playerMenu BROWSE_MUSIC, weight 60
                new HomeEntry.Open(MenuText.token("RANDOMMIX"), HomeEntry.Opens.RANDOM_MIX));
    }

    @Test
    void randomMixIsAnOptionOfItsOwn() {
        // Perl: Slim::Plugin::Base initPlugin addMenuOption — the setting menuItem can name it
        Player player = player(4, List.of("PLUGIN_RANDOMPLAY"));
        assertThat(homeMenu.home(new MenuContext(player, false)).entries()).containsExactly(new HomeMenu.Entry(
                "PLUGIN_RANDOMPLAY", new HomeEntry.Open(MenuText.token("RANDOMMIX"), HomeEntry.Opens.RANDOM_MIX)));
    }

    @Test
    void anEmptySubmenuIsLeftOut_andNothingLeftIsNowPlaying() {
        // the music library always has Random Mix
        Player player = player(4, List.of("PLUGINS"));
        HomeMenu.Home home = homeMenu.home(new MenuContext(player, false));
        assertThat(ids(home)).containsExactly("NOW_PLAYING");
        assertThat(home.title()).isEqualTo(MenuText.token("SQUEEZEBOX_HOME"));
    }

    @Test
    void theTitle_byTheModel() {
        assertThat(homeMenu.home(new MenuContext(player(3, List.of()), false)).title())
                .isEqualTo(MenuText.token("SOFTSQUEEZE_HOME"));
        assertThat(homeMenu.home(new MenuContext(player(5, List.of()), false)).title())
                .isEqualTo(MenuText.token("TRANSPORTER_HOME"));
    }

    @Test
    void anOptionTheHomeMenuDoesNotShow_canStillBeOpened() {
        Player player = player(4, List.of("NOW_PLAYING"));
        assertThat(homeMenu.option(new MenuContext(player, false), "BROWSE_MUSIC")).isPresent();
        // Perl: the favorites are an option of the home menu (playerMenu HOME); the core has no RADIO
        assertThat(homeMenu.option(new MenuContext(player, false), "FAVORITES"))
                .hasValue(new HomeEntry.Open(MenuText.token("FAVORITES"), HomeEntry.Opens.FAVORITES));
        assertThat(homeMenu.option(new MenuContext(player, false), "RADIO")).isEmpty();
    }

    @Test
    void theMenuOfAPluginStandsOnTheHomeMenuByItsWeight_andOpensItsFeed_readWhenItIsOpened() {
        Player player = player(4, List.of("NOW_PLAYING", "BROWSE_MUSIC", "FAVORITES", "SETTINGS"));
        BrowseNode.Folder stations = new BrowseNode.Folder(MenuText.text("Stations"),
                List.of(new BrowseNode.Text(MenuText.text("SWR3"))));
        AtomicInteger read = new AtomicInteger();
        MenuFeed feed = MenuFeed.home(
                "demo", "demo", "PLUGIN_DEMO", 20, "plugins/Demo/icon.png", context -> {
                    read.incrementAndGet();
                    return stations;
                });
        when(menuFeeds.in(MenuFeed.Node.HOME)).thenReturn(List.of(feed));

        HomeMenu.Home home = homeMenu.home(new MenuContext(player, false));

        // weight 20: after My Music (11), before the favorites (100) — where the LMS has its radio
        assertThat(ids(home)).containsExactly("NOW_PLAYING", "BROWSE_MUSIC", "demo", "FAVORITES", "SETTINGS");
        HomeEntry.PluginFeed demo = (HomeEntry.PluginFeed) home.entries().get(2).item();
        assertThat(demo.title()).isEqualTo(MenuText.token("PLUGIN_DEMO"));
        assertThat(read).hasValue(0);
        assertThat(demo.items().get()).isEqualTo(stations.items());
        assertThat(read).hasValue(1);
        // by its tag also as an option (jumpToMenu)
        assertThat(homeMenu.option(new MenuContext(player, false), "demo")).isPresent();
    }
}
