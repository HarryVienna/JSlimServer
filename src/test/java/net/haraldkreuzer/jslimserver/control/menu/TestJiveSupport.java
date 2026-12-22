package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.player.PlayerBrowse;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The JiveSupport of the renderer tests: the library's default settings with the given touch-to-play mode, players
 * without settings of their own and without a queue.
 */
final class TestJiveSupport {

    private TestJiveSupport() {
    }

    static JiveSupport of(TouchToPlay touchToPlay) {
        SettingsStore settings = mock(SettingsStore.class);
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS.withBrowse(
                LibrarySettings.DEFAULTS.browse().withTouchToPlay(touchToPlay)));
        PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);
        when(playerSettings.get(eq(PlayerSettings.AREA), any())).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        return new JiveSupport(settings, new PlayerBrowse(settings, playerSettings, mock(PlayerQueries.class)));
    }
}
