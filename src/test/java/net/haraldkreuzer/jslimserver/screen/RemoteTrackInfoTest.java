package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The info screen of a station on a player's display (Perl: Slim::Buttons::RemoteTrackInfo) */
class RemoteTrackInfoTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:05");

    private final Favorites favorites = mock(Favorites.class);
    private final Display display = mock(Display.class);
    private final Player player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
    private final RemoteTrackInfo info;

    RemoteTrackInfoTest() {
        PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
        when(playerSettings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        Widgets widgets = new Widgets(mock(Buttons.class), playerSettings, mock(PlayerMailboxes.class), store,
                TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        info = new RemoteTrackInfo(widgets, favorites, mock(LibraryPlays.class), mock(PlayerControl.class),
                TestTexts.TRANSLATIONS);
        TestDisplays.attach(player, display);
        when(display.symbols(anyString())).thenAnswer(call -> call.getArgument(0));
        when(display.displayWidth()).thenReturn(100);
        when(display.measureText(anyString(), anyInt())).thenAnswer(call -> ((String) call.getArgument(0)).length() * 10);
        ScreenStack.of(player).push(Screen.NONE);
    }

    /** Perl: $favorites->add($url, $title, undef, undef, undef, $icon) — the station keeps its logo */
    @Test
    void saveToFavorites_keepsTheLogoOfTheStation() {
        BrowseNode.UrlEntry station = new BrowseNode.UrlEntry(MenuText.text("SWR3"), "http://swr3/stream", UrlKind.AUDIO,
                new Image.Url("http://swr3/logo.png"));
        Playable swr3 = Playable.audio("http://swr3/stream", "SWR3", Optional.of("http://swr3/logo.png"));
        Screen screen = info.screen(player, station, "SWR3");
        ScreenStack.of(player).push(screen);

        when(favorites.add(swr3)).thenReturn(net.haraldkreuzer.jslimserver.core.favorites.FavoritePath.of(0));
        assertThat(screen.item()).hasValue(swr3);
        screen.button("exit_right");

        verify(favorites).add(swr3);
    }
}
