package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ModeFunctions;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.menu.settings.SleepMenu;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.favorites.Favorite;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritePath;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteFiles;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.haraldkreuzer.jslimserver.core.randommix.MixType;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.DoubleStream;

/**
 * The functions of the buttons that every screen shares (Perl: Slim::Buttons::Common %functions, mixer): the button
 * maps' [common] section and what a screen does not handle itself. The functions that lead into the home menu
 * (home, menu_*, browse, search, globalsearch, favorites) are {@link HomeScreens#function}.
 * <p>
 * As in Perl, there is no common 'play' (only the modes have one), pause and stop do nothing on an empty queue, and
 * rew and power behave as there.
 */
@Component
public class CommonFunctions implements Buttons.FallbackButtons {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommonFunctions.class);

    /** Perl: the functions whose name has a "_" of its own */
    private static final Set<String> EXACT = Set.of("menu_pop", "song_scanner");
    /** The functions that lead into the home menu ({@link HomeScreens#function}) */
    private static final Set<String> MENUS = Set.of("home", "menu", "browse", "search", "globalsearch");
    /** Perl: jumpinsong's argument fwd_<seconds>_<…> or rew_<seconds>_<…> */
    private static final Pattern JUMP_IN_SONG = Pattern.compile("(.+?)_(\\d+)_(\\d+)");
    /** Perl: mixer — Hz/sec and Hz of the repeat count */
    private static final int MIXER_ACCEL = 8;
    private static final int MIXER_RATE = 50;
    /** Perl: mixerConstant increment and scale of bass and treble (pitch: 1) */
    private static final double TONE_INCREMENT = 2.5;
    private static final double TONE_SCALE = 0.4;
    /** Perl: the sleep choices in minutes — off, then the sleep times */
    private static final double[] SLEEP_CHOICES = DoubleStream.concat(DoubleStream.of(0),
            SleepMenu.MINUTES.stream().mapToDouble(Integer::doubleValue)).toArray();

    private final PlayerControl control;
    private final PlayerSettingsService settings;
    private final NowPlaying nowPlaying;
    private final VolumeScreen volumeScreen;
    private final Clock clock;
    private final AlarmClock alarmClock;
    private final BlockScreen blockScreen;
    private final RemoteFiles remoteFiles;
    private final Buttons buttons;
    private final Presets presets;
    private final HomeScreens homeScreens;
    private final Translations translations;
    private final Favorites favorites;
    private final SongScanner songScanner;
    private final RandomMix randomMix;
    private final ModeFunctions modeFunctions;

    public CommonFunctions(PlayerControl control, PlayerSettingsService settings, NowPlaying nowPlaying,
                           VolumeScreen volumeScreen, Clock clock, AlarmClock alarmClock,
                           BlockScreen blockScreen, RemoteFiles remoteFiles, Buttons buttons, Presets presets,
                           HomeScreens homeScreens, Translations translations, Favorites favorites,
                           SongScanner songScanner, RandomMix randomMix, ModeFunctions modeFunctions) {
        this.modeFunctions = modeFunctions;
        this.songScanner = songScanner;
        this.randomMix = randomMix;
        this.favorites = favorites;
        this.translations = translations;
        this.control = control;
        this.settings = settings;
        this.nowPlaying = nowPlaying;
        this.volumeScreen = volumeScreen;
        this.clock = clock;
        this.alarmClock = alarmClock;
        this.blockScreen = blockScreen;
        this.remoteFiles = remoteFiles;
        this.buttons = buttons;
        this.presets = presets;
        this.homeScreens = homeScreens;
    }

    /**
     * Runs the common function, also one with an argument after "_" (Perl: getFunction); false if there is none.
     * The button is the whole function name, as Perl passes it (power_on, shuffle_off, menu_playlist).
     */
    public boolean run(Player player, String function) {
        // Perl: the whole name first ('menu_pop'), then the name before the first "_" with the rest as argument
        int underscore = EXACT.contains(function) ? -1 : function.indexOf('_');
        String base = underscore > 0 ? function.substring(0, underscore) : function;
        String arg = underscore > 0 ? function.substring(underscore + 1) : null;
        if (MENUS.contains(base) || base.equals("favorites") && arg == null) {
            return homeScreens.function(player, function);
        }
        switch (base) {
            case "dead" -> { }
            case "fwd" -> fwd(player);
            case "rew" -> rew(player);
            case "jump" -> jump(player, arg);
            case "jumpinsong" -> jumpInSong(player, arg);
            case "pause" -> pause(player);
            case "stop" -> stop(player);
            case "menu_pop" -> ScreenStack.of(player).goBack();
            case "modefunction" -> modeFunctions.run(player, arg);
            case "song_scanner" -> songScanner.open(player);
            case "brightness" -> brightness(player, arg);
            case "playdisp" -> playdisp(player, arg);
            case "visual" -> visual(player, arg);
            case "favorites" -> favorites(player, arg);
            case "playPreset" -> {
                if (arg == null || !arg.matches("[0-9]{1,2}")) return false;
                presets.play(player, Integer.parseInt(arg));
            }
            case "preset" -> {
                if (arg == null || !arg.matches("(release)?([0-9]{1,2})?")) return false;
                presets.hold(player, arg);
            }
            case "repeat" -> repeat(player, arg);
            case "volumemode" -> volumeMode(player);
            case "volume" -> volume(player, arg);
            case "pitch" -> mixer(player, MixerControl.PITCH, arg);
            case "bass" -> mixer(player, MixerControl.BASS, arg);
            case "treble" -> mixer(player, MixerControl.TREBLE, arg);
            case "muting" -> muting(player);
            case "snooze" -> snooze(player);
            case "sleep" -> sleep(player);
            case "power" -> power(player, function);
            case "shuffle" -> shuffle(player, function);
            case "titleFormat" -> titleFormat(player);
            case "datetime" -> clock.showTimeOrAlarm(player);
            case "textsize" -> textSize(player, function);
            case "clearPlaylist" -> clearPlaylist(player);
            case "zap" -> zap(player);
            case "changeMap" -> changeMap(player, arg);
            // Perl: RandomPlay buttonStart — the mix that goes on starts anew, else a track mix, with the genres of
            // the setting (clearClientGenres)
            case "randomPlay" -> randomMix.start(player.id(),
                    randomMix.active(player.id()).orElse(MixType.TRACK), null, null);
            default -> {
                return false;
            }
        }
        return true;
    }

    // =================================================================================================================
    // Playing
    // =================================================================================================================

    /** Perl: 'fwd' — ignore if we aren't playing anything */
    private void fwd(Player player) {
        if (count(player) == 0) return;
        execute(player, new PlayerCommand.Jump(1, true, false));
    }

    /**
     * Perl: 'rew' — less than a second after the last button the previous song, otherwise this song from the start
     * (the button itself counts as the last one, as in Perl)
     */
    private void rew(Player player) {
        if (count(player) == 0) return;
        boolean back = System.currentTimeMillis() / 1000.0 - IrState.of(player).getLastActivity() < 1.0;
        execute(player, new PlayerCommand.Jump(back ? -1 : 0, true, false));
    }

    /** Perl: 'jump' — rew: the previous song if stopped or in its first 5 seconds, else from the start; fwd: next */
    private void jump(Player player, String arg) {
        if (count(player) == 0) return;
        int to = 0;
        if ("rew".equals(arg)) {
            boolean stopped = player.playback().map(Playback::isStopped).orElse(true);
            if (songTime(player) < 5 || stopped) to = -1;
        } else if ("fwd".equals(arg)) {
            to = 1;
        }
        execute(player, new PlayerCommand.Jump(to, true, false));
    }

    /** Perl: 'jumpinsong' — gototime by a second (fwd, rew) or by the seconds of fwd_N_M / rew_N_M */
    private void jumpInSong(Player player, String arg) {
        if (arg == null) return;
        int seconds;
        Matcher m = JUMP_IN_SONG.matcher(arg);
        if (m.matches()) seconds = (m.group(1).equals("fwd") ? 1 : -1) * Integer.parseInt(m.group(2));
        else if (arg.equals("fwd")) seconds = 1;
        else if (arg.equals("rew")) seconds = -1;
        else return;
        execute(player, new PlayerCommand.Seek(seconds, true));
    }

    /** Perl: 'pause' — "try to avoid toggle commands, they make life difficult for listeners" */
    private void pause(Player player) {
        if (count(player) == 0) return;
        boolean paused = player.playback().map(Playback::isPaused).orElse(false);
        execute(player, new PlayerCommand.Pause(!paused));
    }

    /**
     * Perl: 'stop' — on an empty queue the message only; else stop, Now Playing unless shown, the message unless
     * screen 2 of the Transporter shows Now Playing (suppressStatus)
     */
    private void stop(Player player) {
        if (count(player) == 0) {
            brief(player, line(translations.text(player.profile(), "PLAYLIST_EMPTY"), false));
            return;
        }
        execute(player, new PlayerCommand.Stop());
        if (!NowPlaying.NAME.equals(ScreenStack.of(player).mode())) ScreenStack.of(player).push(nowPlaying.screen(player));
        if (!ScreenStack.of(player).screen2ShowsNowPlaying()) brief(player, line(translations.text(player.profile(),
                "STOPPING"), true));
    }

    /**
     * Perl: 'visual' — the next visualizer mode of the Transporter (visual_toggle), or the one of the argument; screen
     * 2 follows (updateScreen2Mode), then the screen is drawn again
     */
    private void visual(Player player, String arg) {
        PlayerSettings.Display.Modes visualizer = settings(player).display().visualizer();
        int modes = visualizer.available().size();
        if (modes == 0) return;
        int mode = visualizer.current();
        if (mode > modes) mode = 0;
        String buttonArg = arg != null ? arg : "toggle";
        if (buttonArg.equals("toggle")) {
            mode = (mode + 1) % modes;
        } else if (buttonArg.matches("\\d+") && Integer.parseInt(buttonArg) < modes) {
            mode = Integer.parseInt(buttonArg);
        }
        int chosen = mode;
        settings.update(PlayerSettings.AREA, player.id(),
                s -> s.withDisplay(s.display().withVisualizer(s.display().visualizer().withCurrent(chosen))));
        ScreenStack.of(player).updateScreen2Mode();
        ScreenStack.of(player).refresh();
    }

    /** Perl: 'repeat' — repeat_0…2 sets it, else the next one; the message with the icon for SqueezePlay */
    private void repeat(Player player, String arg) {
        Integer mode = arg != null && arg.matches("[0-2]") ? Integer.valueOf(arg) : null;
        execute(player, new PlayerCommand.SetRepeat(mode));
        int now = player.playback().map(Playback::repeat).orElse(0);
        String line = translations.text(player.profile(), switch (now) {
            case 1 -> "REPEAT_ONE";
            case 2 -> "REPEAT_ALL";
            default -> "REPEAT_OFF";
        });
        brief(player, icon(line, new Popup.Repeat(PlayerSettings.Repeat.values()[now], line)));
    }

    /** Perl: 'shuffle' — shuffle_on, shuffle_off, else the next one; the message with the icon for SqueezePlay */
    private void shuffle(Player player, String button) {
        Integer mode = switch (button) {
            case "shuffle_on" -> 1;
            case "shuffle_off" -> 0;
            default -> null;
        };
        execute(player, new PlayerCommand.SetShuffle(mode));
        int now = player.playback().map(Playback::shuffle).orElse(0);
        String line = translations.text(player.profile(), switch (now) {
            case 2 -> "SHUFFLE_ON_ALBUMS";
            case 1 -> "SHUFFLE_ON_SONGS";
            default -> "SHUFFLE_OFF";
        });
        brief(player, icon(line, new Popup.Shuffle(PlayerSettings.Shuffle.values()[now], line)));
    }

    /** Perl: 'clearPlaylist' */
    private void clearPlaylist(Player player) {
        brief(player, line(translations.text(player.profile(), "CLEARING_PLAYLIST"), false));
        execute(player, new PlayerCommand.Clear());
    }

    /**
     * Perl: 'zap' — the entry shown on the Now Playing screen, on any other screen the playing one, moves from the
     * queue to the saved playlist Zapped Songs; the message comes first
     */
    private void zap(Player player) {
        if (count(player) == 0) return;
        int index = nowPlaying.shownIndex(player);
        brief(player, DisplayParts.ofLines(translations.text(player.profile(), "ZAPPING_FROM_PLAYLIST"),
                player.playback().map(playback -> playback.standardTitle(index)).orElse(null)));
        execute(player, new PlayerCommand.Zap(index, translations.text(player.profile(), "ZAPPED_SONGS")));
    }

    /** Perl: 'power' — power_on, power_off, else the opposite of now ("try to avoid toggle commands") */
    private void power(Player player, String button) {
        boolean on = switch (button) {
            case "power_on" -> true;
            case "power_off" -> false;
            default -> !settings(player).power().on();
        };
        execute(player, new PlayerCommand.SetPower(on, false));
    }

    // =================================================================================================================
    // Now Playing and the display
    // =================================================================================================================

    /**
     * Perl: 'playdisp' — in Now Playing back to the playing song; toggle: home, then Now Playing; a digit 0–5 sets
     * the playing display mode
     */
    private void playdisp(Player player, String arg) {
        if (NowPlaying.NAME.equals(ScreenStack.of(player).mode())) {
            nowPlaying.jump(player, null);
            return;
        }
        if (arg == null || arg.equals("toggle")) {
            // Perl: Home::jump($client, 'playlist') — no home item has that name, so the first one is selected
            homeScreens.show(player, "playlist");
            ScreenStack.of(player).push(nowPlaying.screen(player));
        } else if (arg.matches("[0-5]")) {
            int mode = Integer.parseInt(arg);
            settings.update(PlayerSettings.AREA, player.id(),
                    s -> s.withDisplay(s.display().withPlaying(s.display().playing().withCurrent(mode))));
        }
    }

    /**
     * Perl: 'brightness' — up and down by one within the levels of the display, toggle downwards and round; changes
     * the level of the state (on, off, while on and idle — not in the block mode); nothing during a firmware upgrade
     * (the block named 'upgrade')
     */
    private void brightness(Player player, String arg) {
        if (arg == null || blockScreen.blockName(player).filter("upgrade"::equals).isPresent()) return;
        int max = player.profile().display().maxBrightness();
        boolean idle = player.idle() && !BlockScreen.NAME.equals(ScreenStack.of(player).mode());
        settings.update(PlayerSettings.AREA, player.id(), s -> {
            PlayerSettings.Display.Brightness brightness = s.display().brightness();
            boolean on = s.power().on();
            int level = brightness.level(on, idle);
            int next = switch (arg) {
                case "toggle" -> level - 1 < 0 ? max : level - 1;
                case "down" -> level - 1;
                default -> level + 1;
            };
            return s.withDisplay(s.display().withBrightness(brightness.withLevel(on, idle, Math.clamp(next, 0, max))));
        });
    }

    /** Perl: 'titleFormat' — the next of the player's title formats */
    private void titleFormat(Player player) {
        settings.update(PlayerSettings.AREA, player.id(), s -> {
            PlayerSettings.Display.TitleFormats formats = s.display().titleFormats();
            if (formats.formats().isEmpty()) return s;
            return s.withDisplay(s.display().withTitleFormats(
                    formats.withCurrent((formats.current() + 1) % formats.formats().size())));
        });
        ScreenStack.of(player).refresh();
    }

    /**
     * Perl: 'textsize' — textsize_large, _medium, _small, _toggle (the next, round): the font size of the state (on,
     * off) on a graphic display, double size on a text display; the renderer draws with those fonts.
     */
    private void textSize(Player player, String button) {
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        PlayerSettings now = settings(player);
        boolean on = now.power().on();
        boolean graphic = player.profile().display().graphic();
        PlayerSettings.Display.Fonts fonts = now.display().fonts();
        PlayerSettings.Display.Text text = now.display().text();
        int size = graphic ? (on ? fonts.activeCurrent() : fonts.idleCurrent())
                : (on ? text.doubleSize() : text.offDoubleSize()) ? 1 : 0;
        int max = graphic ? (on ? fonts.active() : fonts.idle()).size() - 1 : 1;
        switch (button) {
            case "textsize_large" -> size = max;
            case "textsize_medium" -> size = 1;
            case "textsize_small" -> size = 0;
            case "textsize_toggle" -> size++;
            default -> { }
        }
        if (size > max) size = 0;
        int chosen = Math.max(size, 0);
        settings.update(PlayerSettings.AREA, player.id(), s -> s.withDisplay(graphic
                ? s.display().withFonts(on ? s.display().fonts().withActiveCurrent(chosen)
                        : s.display().fonts().withIdleCurrent(chosen))
                : s.display().withText(on ? s.display().text().withDoubleSize(chosen == 1)
                        : s.display().text().withOffDoubleSize(chosen == 1))));
        // Perl: a showBriefly ends, then the screen is drawn again
        if (display.showingBriefly()) display.killAnimation();
        ScreenStack.of(player).refresh();
    }

    /** Perl: 'changeMap' — the button map of that name for the player, with a message */
    private void changeMap(Player player, String name) {
        if (name == null) return;
        remoteFiles.mapFile(name).ifPresent(file -> {
            settings.update(PlayerSettings.AREA, player.id(), s -> s.withRemote(s.remote().withIrMap(file)));
            buttons.connected(player);
            brief(player, DisplayParts.ofLines(translations.text(player.profile(), "SETUP_IRMAP") + ":", name));
        });
    }

    // =================================================================================================================
    // Volume and the mixer
    // =================================================================================================================

    /** Perl: 'volume' — the volume screen unless shown; 1 s after the last button, 3 s from the front panel */
    private void volume(Player player, String arg) {
        if (!player.profile().has(DeviceProfile.Feature.VOLUME_CONTROL)) return;
        Duration timeout = Duration.ofSeconds("front".equals(arg) ? 3 : 1);
        if (!VolumeScreen.NAME.equals(ScreenStack.of(player).mode())) volumeScreen.open(player, timeout);
    }

    /**
     * Perl: 'volumemode' — the front panel's volume button: the volume screen for 3 s without passing the button on,
     * or back if it is shown. TODO Perl: the push transition (pushModeLeft)
     */
    private void volumeMode(Player player) {
        if (!player.profile().has(DeviceProfile.Feature.VOLUME_CONTROL)) return;
        if (VolumeScreen.NAME.equals(ScreenStack.of(player).mode())) ScreenStack.of(player).popRight();
        else volumeScreen.open(player, Duration.ofSeconds(3), false);
    }

    /** Perl: 'muting' — the opposite of the stored state */
    private void muting(Player player) {
        execute(player, new PlayerCommand.SetMuting(!settings(player).playback().muted()));
    }

    /**
     * Perl: mixer — bass, treble and pitch up or down (faster while held, the midpoint sticky), to a value, or only
     * shown; then mixerDisplay
     */
    private void mixer(Player player, MixerControl control, String setting) {
        DeviceProfile.Range range = player.profile().mixer().range(control);
        double midpoint = (range.max() + range.min()) / 2.0;
        int inc;
        if (IrState.of(player).holdTime() > 0) inc = buttons.repeatCount(player, MIXER_RATE, MIXER_ACCEL);
        else inc = (int) (control == MixerControl.PITCH ? 1 : TONE_INCREMENT);
        if (inc == 0 && setting != null && setting.matches("up|down")) return;
        int current = value(player, control);
        PlayerCommand command;
        if ("up".equals(setting)) {
            command = new PlayerCommand.SetMixer(control, inc, true);
            if (current < midpoint - 1.5 && current + inc >= midpoint - 1.5) {
                // make the midpoint sticky by resetting the start of the hold
                command = new PlayerCommand.SetMixer(control, (int) midpoint, false);
                buttons.resetHoldStart(player);
            }
        } else if ("down".equals(setting)) {
            command = new PlayerCommand.SetMixer(control, -inc, true);
            if (current > midpoint + 1.5 && current - inc <= midpoint + 1.5) {
                command = new PlayerCommand.SetMixer(control, (int) midpoint, false);
                buttons.resetHoldStart(player);
            }
        } else if (setting != null && setting.matches("\\d+")) {
            command = new PlayerCommand.SetMixer(control, Integer.parseInt(setting), false);
        } else {
            // just display current value
            mixerDisplay(player, control);
            return;
        }
        execute(player, command);
        mixerDisplay(player, control);
    }

    /**
     * Perl: Player::mixerDisplay — briefly the name with the value and a bar from min to max around the midpoint;
     * nothing to SqueezePlay (jive undef). TODO Perl: the visualizer off while shown (visu [0])
     */
    private void mixerDisplay(Player player, MixerControl control) {
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        DeviceProfile.Range range = player.profile().mixer().range(control);
        int value = value(player, control);
        double mid = (range.max() + range.min()) / 2.0;
        String header = translations.text(player.profile(), control.name()) + switch (control) {
            case PITCH -> " (" + value + ")%";
            default -> " (" + (int) ((value - mid) * TONE_SCALE + 0.5) + ")";
        };
        double span = range.max() - range.min();
        double percent = span == 0 ? 0 : (value - range.min()) * 100 / span;
        double midpoint = span == 0 ? 0 : (mid - range.min()) * 100 / span;
        Lines lines = Lines.builder().line0(header)
                .line1(display.sliderBar(display.displayWidth(), percent, midpoint, true, false, null))
                .transition(Transition.CUT).build();
        display.showBriefly(lines, Brief.of(Duration.ofSeconds(1)).withPopup(Popup.NONE));
    }

    private int value(Player player, MixerControl control) {
        PlayerSettings.Audio audio = settings(player).audio();
        return switch (control) {
            case BASS -> audio.bass();
            case TREBLE -> audio.treble();
            case PITCH -> audio.pitch();
            case STEREO_XL -> audio.stereoXl();
        };
    }

    // =================================================================================================================
    // Sleep, snooze, favorites
    // =================================================================================================================

    /**
     * Perl: 'snooze' — right after the sleep button another sleep step (Bug 8860); while the alarm sounds it snoozes,
     * else the time or the next alarm
     */
    private void snooze(Player player) {
        if (SleepMessage.of(player).until > System.currentTimeMillis() / 1000.0) {
            buttons.press(player, "sleep", null, null, true);
            return;
        }
        if (sounding(player)) alarmClock.snooze(player.id());
        else clock.showTimeOrAlarm(player);
    }

    /**
     * Perl: 'sleep' — each press the next sleep time (15, 30, 45, 60, 90 minutes, then off), with the end of the
     * playing song as one more choice; shows it briefly, not to SqueezePlay. While the alarm sounds it snoozes.
     */
    private void sleep(Player player) {
        // sleep function is overridden when alarm activates
        if (sounding(player)) {
            LOGGER.info("Alarm Active: sleep function override for snooze");
            alarmClock.snooze(player.id());
            return;
        }
        // Bug: 2151 some extra stuff to add the option to sleep after the current song.
        double remaining = 0;
        if (player.playback().map(Playback::isPlaying).orElse(false)) {
            remaining = player.playback().map(Playback::playingSongLeft).orElse(0.0) / 60;
        }
        double minutes = nextSleepMinutes(player.sleepMinutes(), remaining);
        execute(player, new PlayerCommand.Sleep(Duration.ofSeconds(Math.round(minutes * 60))));

        // the snooze button adjusts the sleep time again while the message shows (Perl: modeParam sleepMode, cleared
        // in the showBriefly's callback; the message shows a second)
        SleepMessage.of(player).until = System.currentTimeMillis() / 1000.0 + 1;
        String line = minutes == 0 ? translations.text(player.profile(), "CANCEL_SLEEP") : SleepText.of(player,
                translations);
        brief(player, line(line, true));
    }

    /**
     * Perl: the choice of the sleep key — the next sleep time in minutes after the current one; what is left of the
     * playing song (remaining, 0 if none) replaces a default close to it, fits in between, or follows the highest
     */
    static double nextSleepMinutes(double current, double remaining) {
        double[] sleepChoices = SLEEP_CHOICES.clone();
        int i;
        // find the next value for the sleep timer
        for (i = 0; i < sleepChoices.length; i++) {
            // if remaining time is close to a default value, replace the default.
            if ((int) (remaining + 0.5) == sleepChoices[i]) sleepChoices[i] = remaining;
            if (sleepChoices[i] > current) break;
        }
        if (i == sleepChoices.length) {
            // set to remaining time if it's longer than the highest sleep option,
            // and not already set at a time longer than the highest sleep option.
            double highest = sleepChoices[sleepChoices.length - 1];
            return remaining > highest && current <= highest ? remaining : 0;
        }
        // case of remaining time being in between the current sleep time and the next default option.
        if (remaining > current && remaining < sleepChoices[i]) return remaining;
        // all else fails, go with the default next option
        return sleepChoices[i];
    }

    /** Perl: 'favorites' with addN — the preset N; with add — what the screen has selected becomes a favorite */
    private void favorites(Player player, String arg) {
        if (arg.matches("add[0-9]+")) {
            presets.save(player, Integer.parseInt(arg.substring("add".length())));
        } else if (arg.equals("add")) {
            favoritesAdd(player);
        } else {
            LOGGER.info("{}: 'favorites_{}' is no function", player.id(), arg);
        }
    }

    /**
     * Perl: 'favorites' add — the url, title, type and parser of what the screen has selected (Utils::Favorites add:
     * once per url, at the end), with a message
     */
    private void favoritesAdd(Player player) {
        Optional<Playable> item = ScreenStack.of(player).top().flatMap(Screen::item)
                .filter(p -> p.url() != null && p.title() != null);
        if (item.isEmpty()) {
            LOGGER.error("Error: No valid url found, not adding favorite!");
            return;
        }
        Playable playable = item.get();
        FavoritePath path = favorites.add(playable);
        String savedTitle = favorites.at(path).map(Favorite::title).orElse(playable.title());
        // Perl: showBriefly({line => [FAVORITES_ADDING, $title]})
        brief(player, DisplayParts.ofLines(translations.text(player.profile(), "FAVORITES_ADDING"), savedTitle));
    }

    // =================================================================================================================

    private void execute(Player player, PlayerCommand command) {
        control.execute(player.id(), command);
    }

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    private static int count(Player player) {
        return player.playback().map(Playback::count).orElse(0);
    }

    /** Perl: Source::songTime */
    private static double songTime(Player player) {
        return player.playback().map(Playback::playingSongElapsed).orElse(0.0);
    }

    private static boolean sounding(Player player) {
        return AlarmState.of(player).current().isPresent();
    }

    /** Perl: { line => [ "", $line ] }, with jive => undef where Perl keeps it from SqueezePlay */
    private static DisplayParts line(String line, boolean notToJive) {
        DisplayParts parts = new DisplayParts();
        parts.line = Arrays.asList("", line);
        parts.popup = notToJive ? Popup.NONE : Popup.FROM_LINES;
        return parts;
    }

    /** Perl: { line => [ "", $line ], jive => { text => [ "", $line ], type => 'icon', style => … } } */
    private static DisplayParts icon(String line, Popup.Icon icon) {
        DisplayParts parts = new DisplayParts();
        parts.line = Arrays.asList("", line);
        parts.popup = icon;
        return parts;
    }

    private static void brief(Player player, DisplayParts parts) {
        Display.of(player).ifPresent(display -> display.showBriefly(parts, 0));
    }

    /**
     * Perl: modeParam sleepMode — until when the sleep message of a player shows; the snooze button then sets the next
     * sleep time instead of snoozing
     */
    static final class SleepMessage {
        private static final Player.Key<SleepMessage> KEY =
                Player.Key.perPlayer("sleep message", player -> new SleepMessage());

        volatile double until;

        static SleepMessage of(Player player) {
            return player.get(KEY);
        }
    }
}
