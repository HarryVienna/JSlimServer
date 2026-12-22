package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The settings menu of a player with a display and what a change does (Perl: Slim::Buttons::Settings) */
class PlayerSettingsMenuTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final MenuFeeds menuFeeds = mock(MenuFeeds.class);
    private final PlayerSettingsMenu menu = new PlayerSettingsMenu(settings, control, mock(SettingsStore.class),
            mock(SaverChoices.class), TestTexts.MENU_TEXTS, menuFeeds);

    private Player player(int deviceId) {
        DeviceProfile profile = DeviceProfiles.of(deviceId, 100, ID, "");
        Player player = mock(Player.class);
        when(player.id()).thenReturn(ID);
        when(player.profile()).thenReturn(profile);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(profile));
        return player;
    }

    private static List<MenuText> titles(HomeEntry.Folder folder) {
        return folder.items().stream().map(HomeEntry::title).toList();
    }

    private static HomeEntry.Folder folder(HomeEntry.Folder in, String token) {
        return in.items().stream()
                .filter(i -> i instanceof HomeEntry.Folder f && f.title().equals(MenuText.token(token)))
                .map(i -> (HomeEntry.Folder) i).findFirst().orElseThrow();
    }

    @Test
    void theSettings_inPerlsOrder_withoutSynchronize() {
        HomeEntry.Folder boom = menu.menu(new MenuContext(player(10), false));
        assertThat(titles(boom)).containsExactly(MenuText.token("SHUFFLE"), MenuText.token("REPEAT"),
                MenuText.token("ALARM"), MenuText.token("AUDIO_SETTINGS"), MenuText.token("DISPLAY_SETTINGS"),
                MenuText.token("MUSICSOURCE"), MenuText.token("RESCAN_MUSIC_LIBRARY"), MenuText.token("INFORMATION"));
        assertThat(boom.items().get(5))
                .isEqualTo(new HomeEntry.Open(MenuText.token("MUSICSOURCE"), HomeEntry.Opens.MUSIC_SOURCE));
        assertThat(boom.items().get(2)).isEqualTo(new HomeEntry.Open(MenuText.token("ALARM"), HomeEntry.Opens.ALARM));
    }

    @Test
    void eachPlayerHasTheSettingsOfItsDevice() {
        HomeEntry.Folder boom = menu.menu(new MenuContext(player(10), false));
        assertThat(folder(boom, "AUDIO_SETTINGS").items()).contains(new HomeEntry.Setting(PlayerSetting.BASS),
                new HomeEntry.Setting(PlayerSetting.ANALOG_OUT), new HomeEntry.Setting(PlayerSetting.STEREO_XL),
                new HomeEntry.Setting(PlayerSetting.TRANSITION), new HomeEntry.Setting(PlayerSetting.REPLAY_GAIN));
        assertThat(folder(folder(boom, "DISPLAY_SETTINGS"), "SETUP_GROUP_BRIGHTNESS").items())
                .contains(new HomeEntry.Setting(PlayerSetting.MIN_AUTO_BRIGHTNESS));

        // a SoftSqueeze3: a Transporter without bass, treble, analog out or light sensor, with the visualizer
        HomeEntry.Folder softSqueeze = menu.menu(new MenuContext(player(6), false));
        assertThat(folder(softSqueeze, "AUDIO_SETTINGS").items())
                .doesNotContain(new HomeEntry.Setting(PlayerSetting.BASS), new HomeEntry.Setting(PlayerSetting.ANALOG_OUT))
                .contains(new HomeEntry.Setting(PlayerSetting.VOLUME), new HomeEntry.Setting(PlayerSetting.TRANSITION));
        assertThat(folder(softSqueeze, "DISPLAY_SETTINGS").items())
                .contains(new HomeEntry.Setting(PlayerSetting.VISUALIZER));
        assertThat(folder(folder(softSqueeze, "DISPLAY_SETTINGS"), "SETUP_GROUP_BRIGHTNESS").items())
                .doesNotContain(new HomeEntry.Setting(PlayerSetting.MIN_AUTO_BRIGHTNESS));
    }

    @Test
    void aChoice_showsTheOptionInEffect_andChoosingChangesTheSetting() {
        Player player = player(10);
        assertThat(menu.control(player, PlayerSetting.TRANSITION)).isEqualTo(new SettingControl.Choice(
                options("TRANSITION_NONE", "TRANSITION_CROSSFADE", "TRANSITION_FADE_IN", "TRANSITION_FADE_OUT",
                        "TRANSITION_FADE_IN_OUT"), 0, false));

        menu.choose(player, PlayerSetting.TRANSITION, 1);
        assertThat(changed().audio().transition()).isEqualTo(PlayerSettings.Transition.CROSSFADE);
    }

    @Test
    void repeatShuffleAndTheMixer_goThroughThePlayerCommands() {
        Player player = player(10);
        menu.choose(player, PlayerSetting.REPEAT, 2);
        verify(control).execute(ID,new PlayerCommand.SetRepeat(2));
        menu.choose(player, PlayerSetting.SHUFFLE, 1);
        verify(control).execute(ID,new PlayerCommand.SetShuffle(1));
        menu.slide(player, PlayerSetting.BASS, -1);
        verify(control).execute(ID,new PlayerCommand.SetMixer(MixerControl.BASS, -1, true));
        menu.slide(player, PlayerSetting.VOLUME, 1);
        verify(control).execute(ID,new PlayerCommand.SetVolume(1, true));
    }

    @Test
    void theBrightness_theBrightestFirst_anIndexChoosesItsLevel() {
        Player player = player(10);
        // the Boom: levels 0…6, 5 the brightest fixed one, 6 follows the light sensor
        SettingControl.Choice choice = (SettingControl.Choice) menu.control(player, PlayerSetting.BRIGHTNESS_IDLE);
        assertThat(choice.options()).hasSize(7);
        assertThat(choice.options().getFirst()).isEqualTo(new SettingControl.Option("6", MenuText.token("BRIGHTNESS_AMBIENT")));
        assertThat(choice.options().get(1)).isEqualTo(new SettingControl.Option("5", MenuText.join(MenuText.text("5 ("),
                MenuText.token("BRIGHTNESS_BRIGHTEST"), MenuText.text(")"))));
        assertThat(choice.options().getLast()).isEqualTo(new SettingControl.Option("0", MenuText.join(MenuText.text("0 ("),
                MenuText.token("BRIGHTNESS_DARK"), MenuText.text(")"))));

        menu.choose(player, PlayerSetting.BRIGHTNESS_IDLE, 1);
        assertThat(changed().display().brightness().idle()).isEqualTo(5);
    }

    @Test
    void theBrightnessNames_ofASqueezebox2() {
        SettingControl.Choice choice = (SettingControl.Choice) menu.control(player(4),
                PlayerSetting.BRIGHTNESS_POWER_ON);
        assertThat(choice.options().stream().map(o -> TestTexts.MENU_TEXTS.render(o.text(), TextForm.FULL)).toList()).containsExactly(
                "4 (" + TEXTS.text("BRIGHTNESS_BRIGHTEST") + ")", "3", "2",
                "1 (" + TEXTS.text("BRIGHTNESS_DIMMEST") + ")", "0 (" + TEXTS.text("BRIGHTNESS_DARK") + ")");
    }

    @Test
    void theLineIn_onlyOnABoom_afterTheAnalogOut() {
        List<HomeEntry> boom = folder(menu.menu(new MenuContext(player(10), false)), "AUDIO_SETTINGS").items();
        assertThat(boom.subList(boom.size() - 4, boom.size())).containsExactly(
                new HomeEntry.Setting(PlayerSetting.ANALOG_OUT), new HomeEntry.Setting(PlayerSetting.LINE_IN_LEVEL),
                new HomeEntry.Setting(PlayerSetting.LINE_IN_ALWAYS_ON), new HomeEntry.Setting(PlayerSetting.STEREO_XL));

        // a Squeezebox2 has no line in
        assertThat(folder(menu.menu(new MenuContext(player(4), false)), "AUDIO_SETTINGS").items())
                .doesNotContain(new HomeEntry.Setting(PlayerSetting.LINE_IN_LEVEL),
                        new HomeEntry.Setting(PlayerSetting.LINE_IN_ALWAYS_ON));
    }

    @Test
    void theLineInLevel_movesByTheSteps_withinZeroToHundred() {
        Player player = player(10);
        int level = PlayerSettings.defaults(player.profile()).hardware().lineInLevel();
        assertThat(menu.control(player, PlayerSetting.LINE_IN_LEVEL))
                .isEqualTo(new SettingControl.Range(0, 100, 0, null, level, SettingControl.Shown.VALUE));

        menu.slide(player, PlayerSetting.LINE_IN_LEVEL, 3);
        assertThat(changed().hardware().lineInLevel()).isEqualTo(Math.min(level + 3, 100));
    }

    @Test
    void theLineInLevel_staysAtItsLimit() {
        Player player = player(10);
        PlayerSettings full = PlayerSettings.defaults(player.profile());
        full = full.withHardware(full.hardware().withLineInLevel(100));
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(full);

        menu.slide(player, PlayerSetting.LINE_IN_LEVEL, 5);
        assertThat(changed().hardware().lineInLevel()).isEqualTo(100);
    }

    @Test
    void lineInAlwaysOn_offOrOn() {
        Player player = player(10);
        assertThat(menu.control(player, PlayerSetting.LINE_IN_ALWAYS_ON)).isEqualTo(new SettingControl.Choice(
                options("OFF", "ON"), 0, false));

        menu.choose(player, PlayerSetting.LINE_IN_ALWAYS_ON, 1);
        assertThat(changed().hardware().lineInAlwaysOn()).isTrue();
    }

    private record User(String user) {
    }

    private static MenuFeed choiceFeed(String tag, List<HomeEntry.Option> options) {
        return MenuFeed.playerSetting(tag, tag, "PLUGIN_" + tag.toUpperCase(), 100, context -> options);
    }

    @Test
    void theChoiceOfAPlugin_beforeTheInformation_onlyWithOptions() {
        HomeEntry.Option on = new HomeEntry.Option(MenuText.text("harald"), true, "demo", "account", new User("harald"));
        HomeEntry.Option off = new HomeEntry.Option(MenuText.text("off"), false, "demo", "account", new User("0"));
        when(menuFeeds.in(MenuFeed.Node.PLAYER_SETTINGS)).thenReturn(List.of(choiceFeed("demo", List.of(on, off)),
                choiceFeed("empty", List.of())));

        HomeEntry.Folder boom = menu.menu(new MenuContext(player(10), false));
        assertThat(titles(boom)).containsSubsequence(MenuText.token("RESCAN_MUSIC_LIBRARY"),
                MenuText.token("PLUGIN_DEMO"), MenuText.token("INFORMATION")).doesNotContain(MenuText.token("PLUGIN_EMPTY"));
        assertThat(boom.items()).contains(new HomeEntry.Choice(MenuText.token("PLUGIN_DEMO"), List.of(on, off)));
    }

    @Test
    void anOptionOutsideTheChoice_changesNothing() {
        menu.choose(player(10), PlayerSetting.TRANSITION, 9);
        verify(settings, never()).update(any(), any(), any());
    }

    /** The settings after the one change that was made */
    private PlayerSettings changed() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<UnaryOperator<PlayerSettings>> change = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(settings).update(eq(PlayerSettings.AREA), eq(ID), change.capture());
        return change.getValue().apply(settings.get(PlayerSettings.AREA, ID));
    }

    /** the options of a setting that holds the position of the chosen one, by their tokens */
    private static List<SettingControl.Option> options(String... tokens) {
        List<SettingControl.Option> options = new ArrayList<>();
        for (int i = 0; i < tokens.length; i++) {
            options.add(new SettingControl.Option(String.valueOf(i), MenuText.token(tokens[i])));
        }
        return options;
    }
}
