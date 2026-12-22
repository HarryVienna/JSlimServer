package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.home.HomeMenu;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The home menu on a player's display and the buttons that lead into it (Perl: Slim::Buttons::Home, Common) */
class HomeScreensTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:03");

    private static final HomeEntry.Folder BROWSE = new HomeEntry.Folder(MenuText.token("BROWSE_MUSIC"), List.of(
            new HomeEntry.LibraryNode(MenuText.token("BROWSE_BY_ARTIST"), new LibraryRef.Artists(LibraryFilter.NONE, null)),
            new HomeEntry.LibraryNode(MenuText.token("BROWSE_BY_ALBUM"), new LibraryRef.Albums(LibraryFilter.NONE, null, null))));
    private static final List<HomeMenu.Entry> ENTRIES = List.of(
            new HomeMenu.Entry(HomeMenu.NOW_PLAYING, new HomeEntry.Open(MenuText.token("NOW_PLAYING"), HomeEntry.Opens.NOW_PLAYING)),
            new HomeMenu.Entry(HomeMenu.BROWSE_MUSIC, BROWSE),
            new HomeMenu.Entry(HomeMenu.FAVORITES, new HomeEntry.Open(MenuText.token("FAVORITES"), HomeEntry.Opens.FAVORITES)),
            new HomeMenu.Entry(HomeMenu.SETTINGS, new HomeEntry.Folder(MenuText.token("SETTINGS"), List.of())));

    private final HomeMenu homeMenu = mock(HomeMenu.class);
    private final MenuScreens menuScreens = mock(MenuScreens.class);
    private final NowPlaying nowPlaying = mock(NowPlaying.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final Player player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
    private final HomeScreens home;

    HomeScreensTest() {
        PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
        when(settingsService.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        Widgets widgets = new Widgets(mock(Buttons.class), settingsService, mock(PlayerMailboxes.class), store,
                TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        home = new HomeScreens(homeMenu, widgets, menuScreens, mock(SettingScreens.class), mock(AlarmMenu.class),
                mock(RescanScreens.class), mock(RandomMixMenu.class), nowPlaying, control, TestTexts.TRANSLATIONS,
                TestTexts.MENU_TEXTS, mock(LineIn.class), mock(DigitalInput.class), new Players(),
                mock(MusicSourceMenu.class));

        when(homeMenu.home(any())).thenReturn(new HomeMenu.Home(MenuText.text("Squeezebox Home"), ENTRIES));
        when(homeMenu.option(any(), eq(HomeMenu.BROWSE_MUSIC))).thenReturn(Optional.of(BROWSE));
        when(nowPlaying.screen(player)).thenAnswer(call -> named("nowplaying"));
        when(menuScreens.favorites(player)).thenAnswer(call -> named("favorites"));
        when(menuScreens.globalSearch(player)).thenAnswer(call -> named("search"));
        when(menuScreens.node(eq(player), any(), anyString())).thenAnswer(call -> named("node " + call.getArgument(2)));

        Display display = mock(Display.class);
        TestDisplays.attach(player, display);
        when(display.symbols(anyString())).thenReturn(">");
        when(display.displayWidth()).thenReturn(320);
        when(display.measureText(anyString(), anyInt())).thenReturn(10);
    }

    private static Screen named(String name) {
        return new Screen() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        };
    }

    private Screen top() {
        return ScreenStack.of(player).top().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private <T> ChoiceList<T> list() {
        return (ChoiceList<T>) top();
    }

    /** The mode "home" under the lists of the home menu */
    private Screen homeMode() {
        return ScreenStack.of(player).all().stream().filter(screen -> screen.name().equals(HomeScreens.NAME))
                .findFirst().orElseThrow();
    }

    private Object selected() {
        Object selected = list().selected();
        return selected instanceof HomeMenu.Entry entry ? entry.id() : selected;
    }

    @Test
    void theHomeMenuAloneOnTheStack_atTheEntryOfTheId() {
        home.show(player, HomeMenu.SETTINGS);

        assertThat(ScreenStack.of(player).all()).hasSize(2);
        assertThat(homeMode()).isNotNull();
        assertThat(list().items()).isEqualTo(ENTRIES);
        assertThat(selected()).isEqualTo(HomeMenu.SETTINGS);

        // an id it does not have: the first entry
        home.show(player, "UNKNOWN");
        assertThat(selected()).isEqualTo(HomeMenu.NOW_PLAYING);
    }

    @Test
    void rightOpensASubmenu_andANodeOfTheLibrary() {
        home.show(player, HomeMenu.BROWSE_MUSIC);

        list().button("exit_right");
        assertThat(list().items()).isEqualTo(BROWSE.items());

        list().button("down");
        list().button("exit_right");
        assertThat(top().name()).isEqualTo("node Albums");
        verify(menuScreens).node(player, new LibraryRef.Albums(LibraryFilter.NONE, null, null), "Albums");
    }

    @Test
    void addOnNowPlayingClearsTheQueue_playGoesRight() {
        home.show(player, HomeMenu.NOW_PLAYING);
        Screen homeMode = homeMode();

        homeMode.button("add");
        verify(control).execute(ID, new PlayerCommand.Clear());
        assertThat(top()).isInstanceOf(ChoiceList.class);

        list().button("down");
        list().button("down");   // Favorites
        homeMode.button("play");
        assertThat(top().name()).isEqualTo("favorites");
        verify(control, never()).execute(ID, new PlayerCommand.Stop());
    }

    @Test
    void homeGoesToTheHomeMenu_andFromThereToNowPlaying() {
        ScreenStack.of(player).push(Screen.NONE);
        ScreenStack.of(player).push(named("somewhere"));

        assertThat(home.function(player, "home")).isTrue();
        assertThat(ScreenStack.of(player).all()).hasSize(2);
        assertThat(list().items()).isEqualTo(ENTRIES);

        home.function(player, "home");
        assertThat(top().name()).isEqualTo("nowplaying");
    }

    @Test
    void aMenuButtonOfTheRemoteOpensItsListOfTheLibrary() {
        home.function(player, "menu_browse_album");
        assertThat(top().name()).isEqualTo("node Albums");

        home.function(player, "menu_playlist");
        assertThat(top().name()).isEqualTo("nowplaying");

        home.function(player, "menu_settings");
        assertThat(selected()).isEqualTo(HomeMenu.SETTINGS);
    }

    @Test
    void browseOpensTheMusicLibrary_againStepsThroughIt() {
        home.function(player, "browse");
        assertThat(list().items()).isEqualTo(BROWSE.items());
        assertThat(list().index()).isZero();

        home.function(player, "browse");
        assertThat(list().index()).isEqualTo(1);
    }

    @Test
    void favoritesAndTheSearchOnceEach_otherFunctionsAreNotHomes() {
        home.function(player, "favorites");
        assertThat(top().name()).isEqualTo("favorites");
        int depth = ScreenStack.of(player).all().size();
        home.function(player, "favorites");
        assertThat(ScreenStack.of(player).all()).hasSize(depth);

        home.function(player, "globalsearch");
        assertThat(top().name()).isEqualTo("search");

        assertThat(home.function(player, "volup")).isFalse();
    }
}
