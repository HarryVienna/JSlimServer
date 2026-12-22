package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.TestPlugins;
import net.haraldkreuzer.jslimserver.TestDevice;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.library.LibraryTotals;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Folder;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerPlugin;
import net.haraldkreuzer.jslimserver.plugins.radiobrowser.RadioBrowserPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The system information (Perl: Slim::Menu::SystemInfo): the folders and the plugins */
class SystemInfoMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");

    @TempDir
    Path data;

    private SettingsStore store;
    private SystemInfoMenu menu;
    private Player player;

    @BeforeEach
    void setUp() {
        store = new SettingsStore(data.resolve("prefs"), Validation.buildDefaultValidatorFactory().getValidator(),
                e -> { });
        // a plugin that is off, its name between the two of the server, its id after them
        PluginDescriptor demo = new PluginDescriptor("zdemo", "INFORMATION_PREFSDIR", "DESCRIPTION", "2.1",
                Optional.empty(), List.of(), false);
        store.update(ServerSettings.AREA, s -> s.withPlugins(new ServerSettings.Plugins(Set.of(), Set.of("radiobrowser"))));
        Plugins plugins = TestPlugins.of(List.of(new AudioScrobblerPlugin().audioScrobblerDescriptor(),
                new RadioBrowserPlugin().radioBrowserDescriptor(), demo), List.of(), store);

        LibraryTotals totals = mock(LibraryTotals.class);
        when(totals.totals()).thenReturn(new LibraryTotals.Totals(0, 0, 0, 0));
        Players players = new Players();
        player = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(10, 60, ID, ""), "60");
        menu = new SystemInfoMenu(totals, store, new ServerHost(store, "", 9000, Optional.empty()), players, plugins,
                data.resolve("db"), TestTexts.TRANSLATIONS, TestTexts.MENU_TEXTS);
    }

    private static String text(MenuText text) {
        return TestTexts.MENU_TEXTS.render(text, TextForm.FULL);
    }

    /** the items of a section of the top level, as the clients read them */
    private List<String> section(MenuContext context, String token) {
        Folder section = menu.menu(context, null).items().stream()
                .map(Folder.class::cast)
                .filter(folder -> text(folder.title()).equals(TestTexts.TRANSLATIONS.text(token)))
                .findFirst().orElseThrow();
        return section.items().stream().map(item -> text(((DisplayEntry.Text) item).title())).toList();
    }

    /** Perl: infoServer, "$::VERSION - $::REVISION @ $::BUILDDATE" and the HTTP port, from ServerHost */
    @Test
    void theServerShowsVersionRevisionBuildDateAndPort() {
        List<String> server = section(new MenuContext(player, true), "SQUEEZEBOX_SERVER");
        assertThat(server.getFirst()).isEqualTo("Logitech Media Server Version: 8.3.0 - TRUNK @ UNKNOWN");
        assertThat(server).contains("Server HTTP Port Number: 9000");
    }

    /** Perl: Slim::Utils::Prefs::dir(), the folder of the settings, not the working directory */
    @Test
    void theFoldersShowTheFolderOfTheSettings() {
        assertThat(section(new MenuContext(player, true), "FOLDERS")).contains(
                "Preferences Folder: " + data.resolve("prefs").toAbsolutePath().normalize());
    }

    /** Perl: infoPlugins, all plugins, on or off, as "name - vVERSION" sorted by that text */
    @Test
    void thePluginModulesAreAllPlugins_byName() {
        assertThat(section(new MenuContext(player, true), "INFORMATION_MENU_MODULE")).containsExactly(
                "Last.fm Audioscrobbler - v1.0",
                "Preferences Folder - v2.1",
                "Radio Browser - v1.0");
    }

    /** Perl: infoPlugins — my $client = shift || return */
    @Test
    void withoutAPlayerThereAreNoPluginModules() {
        assertThat(menu.menu(new MenuContext(null, true), null).items()).map(item -> text(((Folder) item).title()))
                .doesNotContain(TestTexts.TRANSLATIONS.text("INFORMATION_MENU_MODULE"));
    }
}
