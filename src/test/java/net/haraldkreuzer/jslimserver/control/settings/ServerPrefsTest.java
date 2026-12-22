package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** The server prefs under their LMS names: the names without a setting behind them. */
class ServerPrefsTest {

    private final SettingsStore settings = mock(SettingsStore.class);
    private final ServerPrefs prefs = new ServerPrefs(settings, mock(ServerHost.class), Path.of("db"));

    @Test
    void theIgnoreListsAreEmpty_andSettingThemChangesNothing() {
        // only music, no folder options per media type; LMS 8.3.0: "_p2":[] for its default
        for (String name : List.of("ignoreInAudioScan", "ignoreInVideoScan", "ignoreInImageScan")) {
            assertThat(prefs.read(name)).as(name).contains(List.of());

            prefs.write(name, List.of("C:\\Users\\Harald\\Music"));     // JSON-RPC: a list
            prefs.write(name, "foo");                                  // CLI: a text, which the LMS refuses

            assertThat(prefs.read(name)).as(name).contains(List.of());
        }
        verifyNoInteractions(settings);
    }
}
