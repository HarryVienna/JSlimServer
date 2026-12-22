package net.haraldkreuzer.jslimserver.core.menu.home;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.search.RecentSearches;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.menu.settings.SaverChoices;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.util.List;

import static net.haraldkreuzer.jslimserver.core.menu.PlayerSetting.*;
import static net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Dialog;
import static net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Entry;
import static net.haraldkreuzer.jslimserver.core.menu.home.ControllerMenu.Place;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The home menu of a controller (Perl: Slim::Control::Jive mainMenu, playerSettingsMenu, recentSearchMenu) */
class ControllerMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final PlayerSettingsMenu settingsMenu = new PlayerSettingsMenu(settings, null, mock(SettingsStore.class),
            mock(SaverChoices.class), TestTexts.MENU_TEXTS, mock(MenuFeeds.class));
    private final MyMusic myMusic = mock(MyMusic.class);
    private final RecentSearches recentSearches = new RecentSearches();
    private final ControllerMenu menu = new ControllerMenu(settingsMenu, settings, myMusic, recentSearches,
            mock(MenuFeeds.class));

    private Player player(int deviceId, String capabilities) {
        DeviceProfile profile = DeviceProfiles.of(deviceId, 100, ID, capabilities);
        Player player = mock(Player.class);
        when(player.id()).thenReturn(ID);
        when(player.profile()).thenReturn(profile);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(profile).withName("Kitchen"));
        when(myMusic.nodes(any())).thenReturn(List.of());
        return player;
    }

    @Test
    void theEntriesInPerlsOrder_forARadio() {
        Player radio = player(12, "Model=baby,ModelName=Squeezebox Radio,ogg,flc,pcm,mp3");
        List<Entry> entries = menu.entries(new MenuContext(radio, true));
        assertThat(entries).containsExactly(
                new Entry.MyMusicNode(), new Entry.Favorites(), new Entry.RandomMix(),
                new Entry.Opens(Dialog.RESCAN, Place.ADVANCED),
                new Entry.Power("Kitchen", true),
                new Entry.AudioSettings(), new Entry.Setting(REPEAT, Place.SETTINGS),
                new Entry.Setting(SHUFFLE, Place.SETTINGS), new Entry.Opens(Dialog.ALARM, Place.SETTINGS),
                new Entry.Opens(Dialog.SLEEP, Place.SETTINGS), new Entry.Opens(Dialog.INFORMATION, Place.ADVANCED),
                new Entry.PlayerName("Kitchen"), new Entry.Setting(TRANSITION, Place.AUDIO),
                new Entry.Setting(REPLAY_GAIN, Place.AUDIO), new Entry.Opens(Dialog.ALBUM_SORT, Place.ADVANCED),
                new Entry.LibraryNodes(List.of()), new Entry.GlobalSearch());
    }

    @Test
    void aBoom_hasItsToneAndOutputSettings_andItsDisplay() {
        List<Entry> settingsEntries = menu.settings(player(10, ""));
        assertThat(settingsEntries).contains(new Entry.Setting(BASS, Place.AUDIO),
                new Entry.Setting(TREBLE, Place.AUDIO), new Entry.Setting(STEREO_XL, Place.AUDIO),
                new Entry.Setting(ANALOG_OUT, Place.AUDIO), new Entry.DisplaySettings(),
                new Entry.Opens(Dialog.BRIGHTNESS, Place.PLAYER_DISPLAY),
                new Entry.Setting(TEXT_SIZE, Place.PLAYER_DISPLAY), new Entry.Setting(TEXT_SIZE_OFF, Place.PLAYER_DISPLAY))
                .doesNotContain(new Entry.Setting(FIXED_VOLUME, Place.AUDIO));
        // a Squeezebox2 has a digital out: the fixed volume
        assertThat(menu.settings(player(4, ""))).contains(new Entry.Setting(FIXED_VOLUME, Place.AUDIO));
    }

    @Test
    void theLineInOfABoom_itsSettingsAlways_itselfWithACable() {
        // Perl: LineIn::Plugin::lineInItem($client, 0) after playerSettingsMenu
        Player boom = player(10, "");
        assertThat(menu.lineIn(boom)).containsExactly(new Entry.LineInLevel(), new Entry.LineInAlwaysOn(false));
        when(boom.lineInConnected()).thenReturn(true);
        assertThat(menu.lineIn(boom)).containsExactly(new Entry.LineIn(), new Entry.LineInLevel(),
                new Entry.LineInAlwaysOn(false));
        List<Entry> entries = menu.entries(new MenuContext(boom, true));
        assertThat(entries.indexOf(new Entry.LineIn()))
                .isGreaterThan(entries.indexOf(new Entry.PlayerName("Kitchen")))
                .isLessThan(entries.indexOf(new Entry.Opens(Dialog.ALBUM_SORT, Place.ADVANCED)));
        // a player without a line in: nothing
        assertThat(menu.lineIn(player(4, ""))).isEmpty();
    }

    @Test
    void thePowerEntry_turnsOffWhileOn() {
        Player player = player(4, "");
        PlayerSettings off = PlayerSettings.defaults(DeviceProfiles.of(4, 100, ID, "")).withName("Kitchen")
                .withPower(new PlayerSettings.Power(false, null));
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(off);
        assertThat(menu.power(player)).isEqualTo(new Entry.Power("Kitchen", false));
    }

    @Test
    void theRecentSearches_inTheWholeMenu_onlyWhileThereIsExactlyOne() {
        Player player = player(4, "");
        LibraryRef artists = new LibraryRef.Artists(LibraryFilter.NONE, "abba");
        assertThat(menu.recentSearchEntries()).isEmpty();
        recentSearches.remember("ARTISTS", "abba", artists);
        assertThat(menu.entries(new MenuContext(player, true))).contains(new Entry.RecentSearches());
        recentSearches.remember("ALBUMS", "the", artists);
        assertThat(menu.recentSearchEntries()).isEmpty();
    }

    @Test
    void aRecentSearch_isTitledWithItsKind_theNewestFirst() {
        LibraryRef ref = new LibraryRef.Artists(LibraryFilter.NONE, "abba");
        recentSearches.remember("ARTISTS", "abba", ref);
        recentSearches.remember("my kind", "the", ref);
        recentSearches.remember(null, "x", ref);
        assertThat(recentSearches.remember("ALBUMS", "", ref)).isNull();
        assertThat(recentSearches.all()).extracting(RecentSearches.Search::title).containsExactly(
                MenuText.text("x"),
                MenuText.join(MenuText.text("my kind"), MenuText.text(": the")),
                MenuText.join(MenuText.token("ARTISTS"), MenuText.text(": abba")));
    }
}
