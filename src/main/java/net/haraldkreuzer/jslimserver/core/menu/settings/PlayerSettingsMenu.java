package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingControl.Choice;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingControl.Option;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingControl.Range;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingControl.Shown;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Feature;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static net.haraldkreuzer.jslimserver.core.menu.PlayerSetting.*;

/**
 * The settings of a player: the settings menu of a player with a display (Perl: Slim::Buttons::Settings, %menuParams
 * with settingsMenu and the init of each list), which settings the player has, what each one offers and what a change
 * does. Read and changed typed ({@link PlayerSettings}, {@link PlayerCommand}), not by the LMS names of the prefs.
 * <p>
 * Not here: Synchronize (not in scope).
 */
@Component
public class PlayerSettingsMenu {

    private final PlayerSettingsService settings;
    private final PlayerControl control;
    private final SettingsStore store;
    private final SaverChoices saverChoices;
    private final MenuTexts menuTexts;
    private final MenuFeeds menuFeeds;

    public PlayerSettingsMenu(PlayerSettingsService settings, PlayerControl control, SettingsStore store,
                              SaverChoices saverChoices, MenuTexts menuTexts, MenuFeeds menuFeeds) {
        this.menuTexts = menuTexts;
        this.menuFeeds = menuFeeds;
        this.settings = settings;
        this.control = control;
        this.store = store;
        this.saverChoices = saverChoices;
    }

    // =================================================================================================================
    // the menu
    // =================================================================================================================

    /**
     * Perl: $menuParams{'SETTINGS'} with settingsMenu — @defaultSettingsChoices (shuffle, repeat, alarm, audio,
     * display), then the other entries in Perl's hash order: the music source, the rescan, the information
     */
    public HomeEntry.Folder menu(MenuContext context) {
        Player player = context.player();
        List<HomeEntry> items = new ArrayList<>();
        items.add(new HomeEntry.Setting(SHUFFLE));
        items.add(new HomeEntry.Setting(REPEAT));
        items.add(new HomeEntry.Open(MenuText.token("ALARM"), HomeEntry.Opens.ALARM));
        items.add(folder("AUDIO_SETTINGS", player, BASS, TREBLE, PITCH, TRANSITION, VOLUME, REPLAY_GAIN, ANALOG_OUT,
                LINE_IN_LEVEL, LINE_IN_ALWAYS_ON, STEREO_XL));
        List<HomeEntry> display = new ArrayList<>();
        display.add(folder("SETUP_GROUP_BRIGHTNESS", player, BRIGHTNESS_POWER_ON, BRIGHTNESS_POWER_OFF, BRIGHTNESS_IDLE,
                MIN_AUTO_BRIGHTNESS, AUTO_BRIGHTNESS_SENSITIVITY));
        display.addAll(settings(player, TEXT_SIZE, TITLE_FORMAT, VISUALIZER));
        display.add(folder("SCREENSAVERS", player, SAVER_PLAYING, SAVER_STOPPED, SAVER_OFF, SAVER_ALARM));
        display.addAll(settings(player, PLAYING_DISPLAY, SHOW_COUNT));
        items.add(new HomeEntry.Folder(MenuText.token("DISPLAY_SETTINGS"), display));
        // Perl: MUSICSOURCE with the condition hasServ
        if (player.profile().has(Feature.SERV)) {
            items.add(new HomeEntry.Open(MenuText.token("MUSICSOURCE"), HomeEntry.Opens.MUSIC_SOURCE));
        }
        // Perl: Slim::Plugin::Rescan (playerMenu SETTINGS) — in Perl's hash order before the information
        items.add(new HomeEntry.Open(MenuText.token("RESCAN_MUSIC_LIBRARY"), HomeEntry.Opens.RESCAN));
        pluginSettings(context).forEach(setting -> items.add(setting.choice()));
        items.add(new HomeEntry.Open(MenuText.token("INFORMATION"), HomeEntry.Opens.INFORMATION));
        return new HomeEntry.Folder(MenuText.token("SETTINGS"), items);
    }

    /**
     * A setting of a plugin for a player: the menu it comes from and the choice with its options
     */
    public record PluginSetting(MenuFeed feed, HomeEntry.Choice choice) {
    }

    /**
     * The settings of the plugins (Perl: addSubMenu SETTINGS of a plugin with setMode, shown under its condition;
     * jiveSettings): each a choice under the plugin's title, only if it has options for the player
     */
    public List<PluginSetting> pluginSettings(MenuContext context) {
        List<PluginSetting> settings = new ArrayList<>();
        for (MenuFeed feed : menuFeeds.in(MenuFeed.Node.PLAYER_SETTINGS)) {
            List<HomeEntry.Option> options = feed.playerOptions(context);
            if (!options.isEmpty()) {
                settings.add(new PluginSetting(feed, new HomeEntry.Choice(MenuText.token(feed.titleToken()), options)));
            }
        }
        return settings;
    }

    /** Perl: a list with init — the settings of the list the player has */
    private HomeEntry.Folder folder(String title, Player player, PlayerSetting... of) {
        return new HomeEntry.Folder(MenuText.token(title), settings(player, of));
    }

    private List<HomeEntry> settings(Player player, PlayerSetting... of) {
        List<HomeEntry> items = new ArrayList<>();
        for (PlayerSetting setting : of) if (has(player, setting)) items.add(new HomeEntry.Setting(setting));
        return items;
    }

    /** Perl: the condition of each setting — whether the player has it */
    public boolean has(Player player, PlayerSetting setting) {
        DeviceProfile profile = profile(player);
        DeviceProfile.Mixer mixer = profile.mixer();
        return switch (setting) {
            case BASS -> mixer.bass().adjustable();
            case TREBLE -> mixer.treble().adjustable();
            case PITCH -> mixer.pitch().adjustable();
            case STEREO_XL -> mixer.xl().adjustable();
            case ANALOG_OUT -> profile.has(Feature.HEAD_SUB_OUT);
            // Perl: $client->can('setLineIn') and the LineIn plugin enabled. Unlike Perl, the line in is no plugin here
            case LINE_IN_LEVEL, LINE_IN_ALWAYS_ON -> profile.has(Feature.LINE_IN);
            // Perl: an option for fixed 100% volume for any player that has a digital out
            case FIXED_VOLUME -> profile.has(Feature.DIGITAL_OUT);
            case TRANSITION -> profile.has(Feature.TRANSITIONS);
            case REPLAY_GAIN -> profile.has(Feature.REPLAY_GAIN);
            case TEXT_SIZE, TEXT_SIZE_OFF -> profile.display().graphic();
            case VISUALIZER -> profile.display() == DeviceProfile.Display.TRANSPORTER;
            case MIN_AUTO_BRIGHTNESS, AUTO_BRIGHTNESS_SENSITIVITY -> profile.has(Feature.AMBIENT_LIGHT);
            default -> true;
        };
    }

    // =================================================================================================================
    // what a setting offers
    // =================================================================================================================

    /** The options and the chosen one, or the range and the value, as they are now */
    public SettingControl control(Player player, PlayerSetting setting) {
        PlayerSettings s = settings.get(PlayerSettings.AREA, player.id());
        PlayerSettings.Audio audio = s.audio();
        PlayerSettings.Display display = s.display();
        PlayerSettings.Display.Brightness brightness = display.brightness();
        DeviceProfile.Mixer mixer = profile(player).mixer();
        return switch (setting) {
            case REPEAT -> choice(s.playback().repeat().ordinal(), "REPEAT_OFF", "REPEAT_ONE", "REPEAT_ALL");
            // Perl: initialValue Playlist::shuffle($client) — 0 while Random Mix runs
            case SHUFFLE -> choice(player.playback().map(Playback::shuffle).orElse(s.playback().shuffle().ordinal()),
                    "SHUFFLE_OFF", "SHUFFLE_ON_SONGS",
                    "SHUFFLE_ON_ALBUMS");
            case VOLUME -> new Range(0, 100, 0, null, audio.volume(), Shown.VOLUME);
            case FIXED_VOLUME -> new SettingControl.Switch(!audio.digitalVolumeControl());
            case BASS -> new Range(mixer.bass().min(), mixer.bass().max(), 0, 0, audio.bass(), Shown.VALUE);
            case TREBLE -> new Range(mixer.treble().min(), mixer.treble().max(), 0, 0, audio.treble(), Shown.VALUE);
            case PITCH -> new Range(80, 120, 100, null, audio.pitch(), Shown.PERCENT);
            case STEREO_XL -> choice(audio.stereoXl(), "CHOICE_OFF", "LOW", "MEDIUM", "HIGH");
            case ANALOG_OUT -> choice(s.hardware().analogOut().map(Enum::ordinal).orElse(-1),
                    "ANALOGOUTMODE_HEADPHONE", "ANALOGOUTMODE_SUBOUT", "ANALOGOUTMODE_ALWAYS_ON",
                    "ANALOGOUTMODE_ALWAYS_OFF");
            case LINE_IN_LEVEL -> new Range(0, 100, 0, null, s.hardware().lineInLevel(), Shown.VALUE);
            case LINE_IN_ALWAYS_ON -> choice(s.hardware().lineInAlwaysOn() ? 1 : 0, "OFF", "ON");
            case TRANSITION -> choice(audio.transition().ordinal(), "TRANSITION_NONE", "TRANSITION_CROSSFADE",
                    "TRANSITION_FADE_IN", "TRANSITION_FADE_OUT", "TRANSITION_FADE_IN_OUT");
            case REPLAY_GAIN -> choice(audio.replayGain().ordinal(), "REPLAYGAIN_DISABLED", "REPLAYGAIN_TRACK_GAIN",
                    "REPLAYGAIN_ALBUM_GAIN", "REPLAYGAIN_SMART_GAIN");
            case TITLE_FORMAT -> new Choice(positions(titleFormats(display)), display.titleFormats().current(), false);
            // Perl: the fonts of the pref activeFont, by their names (the token is the name of the font in upper case;
            // unlike Perl, the display shows that name too, not the name of the font's file)
            case TEXT_SIZE -> new Choice(fonts(display.fonts().active()), display.fonts().activeCurrent(), true);
            case TEXT_SIZE_OFF -> new Choice(fonts(display.fonts().idle()), display.fonts().idleCurrent(), false);
            case BRIGHTNESS_POWER_ON -> brightness(player, brightness.powerOn());
            case BRIGHTNESS_POWER_OFF -> brightness(player, brightness.powerOff());
            case BRIGHTNESS_IDLE -> brightness(player, brightness.idle());
            case MIN_AUTO_BRIGHTNESS -> declared("display.brightness.minAuto", brightness.minAuto());
            case AUTO_BRIGHTNESS_SENSITIVITY -> declared("display.brightness.autoSensitivity",
                    brightness.autoSensitivity());
            case SAVER_PLAYING, SAVER_STOPPED, SAVER_OFF, SAVER_ALARM -> {
                List<SaverChoices.Saver> savers = savers(player, setting);
                String current = saver(s.screenSavers(), setting);
                yield new Choice(savers.stream().map(saver -> new Option(saver.id(), MenuText.token(saver.nameToken())))
                        .toList(), savers.stream().map(SaverChoices.Saver::id).toList().indexOf(current), false);
            }
            case PLAYING_DISPLAY -> new Choice(positions(modes(display.playing(), Display.of(player)
                    .map(d -> d.modes().stream().map(DisplayMode::desc).toList()).orElse(List.of()))),
                    display.playing().current(), false);
            case VISUALIZER -> new Choice(positions(modes(display.visualizer(), Display.of(player)
                    .map(Display::visualizerModes).orElse(List.of()))), display.visualizer().current(), false);
            case SHOW_COUNT -> choice(display.alwaysShowCount() ? 1 : 0, "SETUP_SHOWCOUNT_TEMP",
                    "SETUP_SHOWCOUNT_ALWAYS");
        };
    }

    /** a range within the limits the record of the settings declares for the value (one place for them) */
    private static Range declared(String path, int value) {
        SettingsSchema.FieldType.Number number = (SettingsSchema.FieldType.Number) SettingsSchema.of(PlayerSettings.class)
                .field(path).orElseThrow().type();
        return new Range(number.min().orElseThrow().intValue(), number.max().orElseThrow().intValue(), 0, null, value,
                Shown.VALUE);
    }

    private static Choice choice(int chosen, String... tokens) {
        List<MenuText> options = new ArrayList<>();
        for (String token : tokens) options.add(MenuText.token(token));
        return new Choice(positions(options), chosen, false);
    }

    /** the options of a setting that holds the position of the chosen one */
    private static List<Option> positions(List<MenuText> texts) {
        List<Option> options = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) options.add(new Option(String.valueOf(i), texts.get(i)));
        return options;
    }

    /** the fonts by their names: the token is the name of the font in upper case (Perl Jive: $client->string(uc)) */
    private static List<Option> fonts(List<String> fonts) {
        return positions(fonts.stream().map(font -> (MenuText) MenuText.token(font.toUpperCase(Locale.ROOT))).toList());
    }

    /** Perl: the init of TITLEFORMAT — the title formats of the player, indexes into the server's list */
    private List<MenuText> titleFormats(PlayerSettings.Display display) {
        List<String> formats = store.get(ServerSettings.AREA).text().titleFormats();
        List<MenuText> options = new ArrayList<>();
        for (int format : display.titleFormats().formats()) {
            options.add(MenuText.text(format >= 0 && format < formats.size() ? formats.get(format) : ""));
        }
        return options;
    }

    /** Perl: brightnessInit — the brightness options of the display, the brightest first */
    private static Choice brightness(Player player, int level) {
        DeviceProfile.Display kind = profile(player).display();
        List<Option> options = new ArrayList<>();
        // the levels of the display, the brightest first (Perl: the keys of getBrightnessOptions)
        for (int l = kind.maxBrightness(); l >= 0; l--) options.add(new Option(String.valueOf(l), brightnessName(kind, l)));
        // none chosen (-1) for a level the display does not have
        return new Choice(options, level >= 0 && level <= kind.maxBrightness() ? kind.maxBrightness() - level : -1,
                false);
    }

    /**
     * Perl: Display::getBrightnessOptions — the name of a level: dark, dimmest, the brightest fixed level, and the
     * levels above it, which follow the light sensor
     */
    private static MenuText brightnessName(DeviceProfile.Display kind, int level) {
        if (level > kind.brightest()) return MenuText.token("BRIGHTNESS_AMBIENT");
        String token = level == 0 ? "BRIGHTNESS_DARK" : level == 1 ? "BRIGHTNESS_DIMMEST"
                : level == kind.brightest() ? "BRIGHTNESS_BRIGHTEST" : null;
        return token == null ? MenuText.text(String.valueOf(level))
                : MenuText.join(MenuText.text(level + " ("), MenuText.token(token), MenuText.text(")"));
    }

    /** Perl: screensaverInit — the valid savers of the kind, sorted by their names */
    private List<SaverChoices.Saver> savers(Player player, PlayerSetting setting) {
        return saverChoices.choices(player, setting).stream()
                .sorted(Comparator.comparing(saver -> menuTexts.render(MenuText.token(saver.nameToken()), TextForm.FULL)))
                .toList();
    }

    private static String saver(PlayerSettings.ScreenSavers savers, PlayerSetting setting) {
        return switch (setting) {
            case SAVER_PLAYING -> savers.playing();
            case SAVER_STOPPED -> savers.stopped();
            case SAVER_OFF -> savers.off();
            default -> savers.alarm();
        };
    }

    /** Perl: playingDisplayModeInit, visualInit — the modes of the player with the description of the display */
    private static List<MenuText> modes(PlayerSettings.Display.Modes modes, List<List<String>> descriptions) {
        List<MenuText> options = new ArrayList<>();
        for (int mode : modes.available()) {
            List<MenuText> parts = new ArrayList<>();
            if (mode >= 0 && mode < descriptions.size()) {
                for (String token : descriptions.get(mode)) {
                    if (!parts.isEmpty()) parts.add(MenuText.text(" "));
                    parts.add(MenuText.token(token));
                }
            }
            options.add(new MenuText.Joined(parts));
        }
        return options;
    }

    // =================================================================================================================
    // what a change does
    // =================================================================================================================

    /**
     * The option of this index is chosen (Perl: setPref, executeCommand of repeat and shuffle, updateVisualMode;
     * TEXTSIZE's activeFont_curr)
     */
    public void choose(Player player, PlayerSetting setting, int index) {
        if (!(control(player, setting) instanceof Choice choice) || index < 0 || index >= choice.options().size()) {
            return;
        }
        switch (setting) {
            case REPEAT -> control.execute(player.id(), new PlayerCommand.SetRepeat(index));
            case SHUFFLE -> control.execute(player.id(), new PlayerCommand.SetShuffle(index));
            case STEREO_XL -> control.execute(player.id(),
                    new PlayerCommand.SetMixer(MixerControl.STEREO_XL, index, false));
            case ANALOG_OUT -> update(player, s -> s.withHardware(s.hardware()
                    .withAnalogOut(Optional.of(PlayerSettings.AnalogOut.values()[index]))));
            case LINE_IN_ALWAYS_ON -> update(player, s -> s.withHardware(s.hardware().withLineInAlwaysOn(index == 1)));
            case TRANSITION -> update(player, s -> s.withAudio(s.audio()
                    .withTransition(PlayerSettings.Transition.values()[index])));
            case REPLAY_GAIN -> update(player, s -> s.withAudio(s.audio()
                    .withReplayGain(PlayerSettings.ReplayGain.values()[index])));
            case TITLE_FORMAT -> display(player, d -> d.withTitleFormats(d.titleFormats().withCurrent(index)));
            case TEXT_SIZE -> display(player, d -> d.withFonts(d.fonts().withActiveCurrent(index)));
            case TEXT_SIZE_OFF -> display(player, d -> d.withFonts(d.fonts().withIdleCurrent(index)));
            case BRIGHTNESS_POWER_ON -> {
                int level = Integer.parseInt(choice.options().get(index).value());
                display(player, d -> d.withBrightness(d.brightness().withPowerOn(level)));
            }
            case BRIGHTNESS_POWER_OFF -> {
                int level = Integer.parseInt(choice.options().get(index).value());
                display(player, d -> d.withBrightness(d.brightness().withPowerOff(level)));
            }
            case BRIGHTNESS_IDLE -> {
                int level = Integer.parseInt(choice.options().get(index).value());
                display(player, d -> d.withBrightness(d.brightness().withIdle(level)));
            }
            case SAVER_PLAYING, SAVER_STOPPED, SAVER_OFF, SAVER_ALARM -> {
                String id = choice.options().get(index).value();
                update(player, s -> s.withScreenSavers(switch (setting) {
                    case SAVER_PLAYING -> s.screenSavers().withPlaying(id);
                    case SAVER_STOPPED -> s.screenSavers().withStopped(id);
                    case SAVER_OFF -> s.screenSavers().withOff(id);
                    default -> s.screenSavers().withAlarm(id);
                }));
            }
            case PLAYING_DISPLAY -> display(player, d -> d.withPlaying(d.playing().withCurrent(index)));
            case VISUALIZER -> display(player, d -> d.withVisualizer(d.visualizer().withCurrent(index)));
            case SHOW_COUNT -> display(player, d -> d.withAlwaysShowCount(index == 1));
            default -> { }
        }
    }

    /** The setting is switched on or off (Perl: the on and off actions of a checkbox) */
    public void turn(Player player, PlayerSetting setting, boolean on) {
        if (setting == FIXED_VOLUME) update(player, s -> s.withAudio(s.audio().withDigitalVolumeControl(!on)));
    }

    /**
     * The value moves by this many steps (Perl: the onChange of the bars — executeCommand mixer … +n/-n, addToPref of
     * the auto brightness)
     */
    public void slide(Player player, PlayerSetting setting, int delta) {
        if (!(control(player, setting) instanceof Range range)) return;
        PlayerId id = player.id();
        switch (setting) {
            case VOLUME -> control.execute(id, new PlayerCommand.SetVolume(delta, true));
            case BASS -> control.execute(id, new PlayerCommand.SetMixer(MixerControl.BASS, delta, true));
            case TREBLE -> control.execute(id, new PlayerCommand.SetMixer(MixerControl.TREBLE, delta, true));
            case PITCH -> control.execute(id, new PlayerCommand.SetMixer(MixerControl.PITCH, delta, true));
            case LINE_IN_LEVEL -> update(player, s -> s.withHardware(s.hardware()
                    .withLineInLevel(Math.clamp(s.hardware().lineInLevel() + delta, range.min(), range.max()))));
            case MIN_AUTO_BRIGHTNESS -> display(player, d -> d.withBrightness(d.brightness()
                    .withMinAuto(Math.clamp(d.brightness().minAuto() + delta, range.min(), range.max()))));
            case AUTO_BRIGHTNESS_SENSITIVITY -> display(player, d -> d.withBrightness(d.brightness()
                    .withAutoSensitivity(Math.clamp(d.brightness().autoSensitivity() + delta, range.min(),
                            range.max()))));
            default -> { }
        }
    }

    private void update(Player player, UnaryOperator<PlayerSettings> change) {
        settings.update(PlayerSettings.AREA, player.id(), change);
    }

    private void display(Player player, UnaryOperator<PlayerSettings.Display> change) {
        update(player, s -> s.withDisplay(change.apply(s.display())));
    }

    private static DeviceProfile profile(Player player) {
        return player != null ? player.profile() : DeviceProfile.CLIENT;
    }
}
