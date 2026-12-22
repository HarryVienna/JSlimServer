package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Hidden;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The settings of one player, with what it remembers — power, volume, muting, repeat, shuffle (Perl: the client prefs
 * of Slim::Utils::Prefs; the LMS names are control's). Stored in {@code players/<player>/player.yaml}. Every player
 * has all of them; one acts only where the device has what it is for — the hardware's, the display's, the
 * screensavers', the remote's, the home menu's.
 *
 * @param homeMenu the entries of the home menu on the player's display, string tokens (Perl: menuItem)
 */
@With
public record PlayerSettings(@Label("SETTINGS_PLAYER_NAME") @NotBlank String name,
                             @Label("SETTINGS_AUDIO") @Help("SETTINGS_AUDIO_DESC") @Valid Audio audio,
                             @Label("SETTINGS_POWER") @Help("SETTINGS_POWER_DESC") @Valid Power power,
                             @Hidden @Valid Playback playback,
                             @Label("SETTINGS_PLAYER_BROWSE") @Help("SETTINGS_PLAYER_BROWSE_DESC") @Valid Browse browse,
                             @Label("SETTINGS_PLAYER_STREAMING") @Help("SETTINGS_PLAYER_STREAMING_DESC")
                             @Valid Streaming streaming,
                             @Label("SETTINGS_HARDWARE") @Help("SETTINGS_HARDWARE_DESC") @Valid Hardware hardware,
                             @Label("SETTINGS_DISPLAY") @Help("SETTINGS_DISPLAY_DESC") @Valid Display display,
                             @Label("SETTINGS_SCREENSAVERS") @Help("SETTINGS_SCREENSAVERS_DESC")
                             @Valid ScreenSavers screenSavers,
                             @Valid Remote remote, List<String> homeMenu, List<@Valid Preset> presets) {

    public PlayerSettings {
        homeMenu = List.copyOf(homeMenu);
        presets = List.copyOf(presets);
    }

    @AssertTrue(message = "SETTINGS_ERROR_PRESET_SLOT")
    boolean isEachPresetSlotOnce() {
        return presets.stream().map(Preset::slot).distinct().count() == presets.size();
    }

    public static final SettingsArea.PerPlayer<PlayerSettings> AREA =
            new SettingsArea.PerPlayer<>("player", PlayerSettings.class, PlayerSettings::defaults);

    /**
     * Perl: the initPrefs of Client, Player, Squeezebox2, Boom and Transporter, resolved for one device: bass and
     * treble in the middle of its range (Boom 0, the others 50), StereoXL at its lowest. Perl's default name numbers
     * a second player of the same model ("Squeezebox Boom 2"); here it is the model name. A new player starts at
     * volume 20, not at Perl's 50, which is too loud for a first start. The display's by its kind ({@link Display#defaults}), the
     * home menu by the model.
     */
    public static PlayerSettings defaults(DeviceProfile device) {
        DeviceProfile.Mixer mixer = device.mixer();
        return new PlayerSettings(
                device.modelName() != null ? device.modelName() : "Squeezebox",
                new Audio(20, middle(mixer.bass()), middle(mixer.treble()), 100, 0, mixer.xl().min(), true, 0,
                        Transition.NONE, Duration.ofSeconds(10), true, Duration.ZERO, ReplayGain.OFF, -5,
                        OutputChannels.STEREO, Duration.ZERO),
                new Power(true, PowerOnResume.PAUSE_OFF_PLAY_ON),
                new Playback(false, Repeat.OFF, Shuffle.OFF, false, 0),
                new Browse(Optional.empty(), Optional.empty(), Set.of()),
                new Streaming(OptionalInt.empty(), 255),
                new Hardware(DigitalOutput.SPDIF, false, ClockSource.INTERNAL, false, false, false,
                        FxLoopSource.DISABLED, FxLoopClock.SYNCHRONOUS, false, Optional.empty(), 50, false),
                Display.defaults(device.display()),
                new ScreenSavers("screensaver", "nosaver", "SCREENSAVER.datetime", "SCREENSAVER.datetime",
                        Duration.ofSeconds(30), new ScreenSavers.Clock(Optional.empty(), Optional.empty())),
                new Remote(Remote.DEFAULT_IR_MAP, List.of()),
                device.home().menu(),
                List.of());
    }


    private static int middle(DeviceProfile.Range range) {
        return (range.min() + range.max()) / 2;
    }

    /**
     * @param volume                −100…100; negative while muted (Perl: volume — the muted volume is the negative one)
     * @param bass                  within the range of the device's mixer (Perl: bass)
     * @param treble                within the range of the device's mixer (Perl: treble)
     * @param pitch                 in percent (Perl: pitch)
     * @param balance               −25 (left) … 25 (right) (Perl: balance, Squeezebox2 family)
     * @param stereoXl              Perl: stereoxl (Boom)
     * @param digitalVolumeControl  off = a fixed volume at the digital output
     * @param preampAttenuation     dB at the analog outputs, 0 to 63 in steps of 0.5 (Perl: preampVolumeControl,
     *                              devices with a preamp)
     * @param transition            Perl: transitionType
     * @param transitionDuration    Perl: transitionDuration
     * @param smartTransition       no transition between tracks of one album (Perl: transitionSmart)
     * @param fadeIn                when playback resumes (Perl: fadeInDuration)
     * @param replayGain            Perl: replayGainMode
     * @param remoteReplayGain      the gain of remote streams in dB (Perl: remoteReplayGain)
     * @param outputChannels        Perl: outputChannels
     * @param mp3SilencePrelude     Perl: mp3SilencePrelude
     */
    @With
    public record Audio(@Hidden @Min(-100) @Max(100) int volume,
                        @Label("SETTINGS_AUDIO_BASS") int bass,
                        @Label("SETTINGS_AUDIO_TREBLE") int treble,
                        int pitch,
                        @Label("SETTINGS_AUDIO_BALANCE") @Min(-25) @Max(25) int balance,
                        @Label("SETTINGS_AUDIO_STEREOXL") int stereoXl,
                        @Label("SETTINGS_AUDIO_DIGITAL_VOLUME") @Help("SETTINGS_AUDIO_DIGITAL_VOLUME_DESC")
                        boolean digitalVolumeControl,
                        @Label("SETTINGS_AUDIO_PREAMP") @Help("SETTINGS_AUDIO_PREAMP_DESC")
                        @DecimalMin("0") @DecimalMax("63") double preampAttenuation,
                        @Label("SETTINGS_AUDIO_TRANSITION") Transition transition,
                        @Label("SETTINGS_AUDIO_TRANSITION_DURATION")
                        @DurationMin(seconds = 0) @DurationMax(seconds = 10) Duration transitionDuration,
                        @Label("SETTINGS_AUDIO_SMART_TRANSITION") boolean smartTransition,
                        @Label("SETTINGS_AUDIO_FADE_IN") @Help("SETTINGS_AUDIO_FADE_IN_DESC")
                        @DurationMin(seconds = 0) @DurationMax(seconds = 10) Duration fadeIn,
                        @Label("SETTINGS_AUDIO_REPLAY_GAIN") ReplayGain replayGain,
                        @Label("SETTINGS_AUDIO_REMOTE_REPLAY_GAIN") @Help("SETTINGS_AUDIO_REMOTE_REPLAY_GAIN_DESC")
                        @Min(-20) @Max(20) double remoteReplayGain,
                        @Label("SETTINGS_AUDIO_OUTPUT_CHANNELS") OutputChannels outputChannels,
                        @Label("SETTINGS_AUDIO_MP3_SILENCE") @Help("SETTINGS_AUDIO_MP3_SILENCE_DESC")
                        @DurationMin(seconds = 0) Duration mp3SilencePrelude) {

        /** the key of the field of a tone control in the settings (audio.bass) */
        public static String key(MixerControl control) {
            return "audio." + switch (control) {
                case BASS -> "bass";
                case TREBLE -> "treble";
                case PITCH -> "pitch";
                case STEREO_XL -> "stereoXl";
            };
        }

        public int mixer(MixerControl control) {
            return switch (control) {
                case BASS -> bass;
                case TREBLE -> treble;
                case PITCH -> pitch;
                case STEREO_XL -> stereoXl;
            };
        }

        public Audio withMixer(MixerControl control, int value) {
            return switch (control) {
                case BASS -> withBass(value);
                case TREBLE -> withTreble(value);
                case PITCH -> withPitch(value);
                case STEREO_XL -> withStereoXl(value);
            };
        }

        /** A tone control beyond the range of the device's mixer gets the device's default */
        public Audio withinRange(DeviceProfile.Mixer mixer, Audio defaults) {
            Audio audio = this;
            for (MixerControl control : MixerControl.values())
                if (!mixer.range(control).contains(mixer(control)))
                    audio = audio.withMixer(control, defaults.mixer(control));
            return audio;
        }
    }

    /**
     * @param on       Perl: power
     * @param onResume what power off and power on do with the playback (Perl: powerOnResume)
     */
    @With
    public record Power(@Hidden boolean on, @Label("SETTINGS_POWER_ON_RESUME") PowerOnResume onResume) {
    }

    /**
     * @param muted             Perl: mute
     * @param repeat            Perl: playlist repeat
     * @param shuffle           Perl: playlist shuffle
     * @param playingAtPowerOff for powerOnResume (Perl: playingAtPowerOff)
     * @param positionAtDisconnect seconds into the song when a playing player was forgotten, where it resumes when it
     *                          comes back (Perl: positionAtDisconnect)
     */
    @With
    public record Playback(boolean muted, Repeat repeat, Shuffle shuffle, boolean playingAtPowerOff,
                           double positionAtDisconnect) {
    }

    /** Perl: playlist repeat 0–2 */
    public enum Repeat { OFF, SONG, PLAYLIST }

    /** Perl: playlist shuffle 0–2 */
    public enum Shuffle { OFF, TRACKS, ALBUMS }

    /**
     * The player's own values of server settings — empty: as the server.
     *
     * @param playWholeAlbum  Perl: playtrackalbum
     * @param touchToPlay     Perl: defeatDestructiveTouchToPlay
     * @param hiddenMenuNodes the nodes of "My Music" the player does not show (Perl: disabled_<node>)
     */
    @With
    public record Browse(@Label("SETTINGS_PLAY_WHOLE_ALBUM") @Help("SETTINGS_PLAY_WHOLE_ALBUM_DESC")
                         Optional<Boolean> playWholeAlbum,
                         @Label("SETTINGS_TOUCH_TO_PLAY") @Help("SETTINGS_TOUCH_TO_PLAY_DESC")
                         Optional<TouchToPlay> touchToPlay,
                         Set<String> hiddenMenuNodes) {
        public Browse {
            hiddenMenuNodes = Set.copyOf(hiddenMenuNodes);
        }
    }

    /**
     * @param maxBitrate      kbps, empty: as the device allows (Perl: maxBitrate)
     * @param bufferThreshold KB in the player's buffer before playback starts (Perl: bufferThreshold)
     */
    @With
    public record Streaming(@Label("SETTINGS_PLAYER_MAX_BITRATE") @Help("SETTINGS_PLAYER_MAX_BITRATE_DESC")
                            @Min(1) OptionalInt maxBitrate,
                            @Min(1) @Max(255) int bufferThreshold) {
    }

    /**
     * Acts only where the device has it.
     *
     * @param digitalOutput     Perl: digitalOutputEncoding (DIGITAL_OUT)
     * @param wordClockOutput   Perl: wordClockOutput (Transporter)
     * @param clockSource       Perl: clockSource (Transporter)
     * @param powerOffDac       the DAC is off while the player is off (Perl: powerOffDac, Transporter)
     * @param disableDac        the same for the Squeezebox2/3 (Perl: disableDac)
     * @param polarityInversion Perl: polarityInversion
     * @param fxLoopSource      Perl: fxloopSource (Transporter)
     * @param fxLoopClock       Perl: fxloopClock (Transporter)
     * @param rolloffSlow       Perl: rolloffSlow (Transporter)
     * @param analogOut         empty while the user has not chosen yet (Perl: analogOutMode −1; Boom)
     * @param lineInLevel       Perl: lineInLevel (Boom)
     * @param lineInAlwaysOn    Perl: lineInAlwaysOn (Boom)
     */
    @With
    public record Hardware(@Label("SETTINGS_HARDWARE_DIGITAL_OUTPUT") DigitalOutput digitalOutput,
                           @Label("SETTINGS_HARDWARE_WORD_CLOCK") boolean wordClockOutput,
                           @Label("SETTINGS_HARDWARE_CLOCK_SOURCE") ClockSource clockSource,
                           @Label("SETTINGS_HARDWARE_DAC_OFF") boolean powerOffDac,
                           @Label("SETTINGS_HARDWARE_DAC_OFF") boolean disableDac,
                           @Label("SETTINGS_HARDWARE_POLARITY") boolean polarityInversion,
                           @Label("SETTINGS_HARDWARE_FX_LOOP_SOURCE") FxLoopSource fxLoopSource,
                           @Label("SETTINGS_HARDWARE_FX_LOOP_CLOCK") FxLoopClock fxLoopClock,
                           @Label("SETTINGS_HARDWARE_ROLLOFF") boolean rolloffSlow,
                           @Label("SETTINGS_HARDWARE_ANALOG_OUT") Optional<AnalogOut> analogOut,
                           @Label("SETTINGS_HARDWARE_LINE_IN_LEVEL") @Min(0) @Max(100) int lineInLevel,
                           @Label("SETTINGS_HARDWARE_LINE_IN_ALWAYS_ON") boolean lineInAlwaysOn) {
    }

    /**
     * What the display shows and how; acts where the server draws the device's display.
     *
     * @param brightness      Perl: powerOnBrightness, powerOffBrightness, idleBrightness, minAutoBrightness,
     *                        sensAutoBrightness
     * @param fonts           Perl: activeFont, activeFont_curr, idleFont, idleFont_curr
     * @param scrolling       Perl: scrollMode, scrollPause(Double), scrollRate(Double), scrollPixels(Double)
     * @param alwaysShowCount the position in a list ("3 of 10") also when it does not change (Perl: alwaysShowCount)
     * @param playing         the display while playing: the current and the ones to choose (Perl: playingDisplayMode,
     *                        playingDisplayModes)
     * @param visualizer      the visualizer of the Transporter's second display (Perl: visualMode, visualModes)
     * @param titleFormats    the player's formats: positions in the server's list (Perl: titleFormat,
     *                        titleFormatCurr)
     * @param text            the prefs of a text display only (Perl: Display::Text)
     */
    @With
    public record Display(@Label("SETTINGS_DISPLAY_BRIGHTNESS") @Valid Brightness brightness,
                          @Label("SETTINGS_DISPLAY_FONTS") @Valid Fonts fonts,
                          @Label("SETTINGS_DISPLAY_SCROLLING") @Valid Scrolling scrolling,
                          @Label("SETTINGS_DISPLAY_SHOW_COUNT") boolean alwaysShowCount,
                          @Valid Modes playing, @Valid Modes visualizer, @Valid TitleFormats titleFormats,
                          @Label("SETTINGS_DISPLAY_TEXT") @Valid Text text) {

        /**
         * Perl: initPrefs of the display class over Graphics.pm and Display.pm (the subclass first, then what it
         * leaves unset); a device without a display the server draws gets those of Display.pm and never uses them
         */
        public static Display defaults(DeviceProfile.Display kind) {
            boolean graphic = kind.graphic();
            Brightness brightness = graphic || kind == DeviceProfile.Display.TEXT
                    ? new Brightness(4, 1, 2, 2, 10) : new Brightness(4, 1, 1, 2, 10);
            Scrolling scrolling = new Scrolling(0, 3.6, 3.6, 0.033, 0.033, 2, 3);
            Fonts fonts = Fonts.NONE;
            Modes playing = new Modes(0, range(0, 5));
            Modes visualizer = new Modes(0, List.of());
            boolean alwaysShowCount = true;
            switch (kind) {
                case SQUEEZEBOX_G -> {
                    fonts = new Fonts(List.of("small", "medium", "large", "huge"), 1,
                            List.of("small", "medium", "large", "huge"), 1);
                    scrolling = new Scrolling(0, 3.6, 3.6, 0.15, 0.1, 7, 7);
                }
                case SQUEEZEBOX2 -> {
                    fonts = new Fonts(List.of("light", "standard", "full"), 1, List.of("light", "standard", "full"), 1);
                    playing = new Modes(5, range(0, 11));
                }
                case BOOM -> {
                    fonts = new Fonts(List.of("light_n", "standard_n", "full_n"), 1,
                            List.of("light_n", "standard_n", "full_n"), 2);
                    playing = new Modes(1, range(0, 10));
                    brightness = new Brightness(6, 6, 6, 2, 10);
                    scrolling = scrolling.withPause(1.5).withPauseDouble(1.5);
                    alwaysShowCount = false;
                }
                case TRANSPORTER -> {
                    fonts = new Fonts(List.of("light", "standard", "full"), 1, List.of("light", "standard", "full"), 1);
                    playing = new Modes(5, range(0, 5));
                    visualizer = new Modes(2, range(0, 5));
                }
                case TEXT -> scrolling = scrolling.withRate(0.15).withRateDouble(0.1);
                case NONE -> { }
            }
            return new Display(brightness, fonts, scrolling, alwaysShowCount, playing, visualizer,
                    new TitleFormats(List.of(5, 1, 3, 6, 0), 4), new Text(false, false, true));
        }

        private static List<Integer> range(int from, int to) {
            return IntStream.rangeClosed(from, to).boxed().toList();
        }

        /**
         * The levels of the display, 0 (dark) to the brightest of the device; the Boom's 6 follows the light sensor
         * (Perl: getBrightnessOptions, Display::Boom brightnessMap). The level of the state goes to the device
         * (slimproto DeviceSettings).
         *
         * @param powerOn         Perl: powerOnBrightness
         * @param powerOff        Perl: powerOffBrightness
         * @param idle            Perl: idleBrightness
         * @param minAuto         the least level of the light sensor's mode (Perl: minAutoBrightness, Boom).
         *                        1–5 as every settings page and menu of the LMS offers it
         *                        (settings/player/display.html, Jive minAutoBrightness, Buttons/Settings.pm); Perl's
         *                        validator also stores 6 and 7 (Player/Boom.pm), which no client sends
         * @param autoSensitivity how strongly the light sensor dims (Perl: sensAutoBrightness, 1–20, Boom)
         */
        @With
        public record Brightness(@Label("SETTINGS_BRIGHTNESS_ON") @Min(0) @Max(7) int powerOn,
                                 @Label("SETTINGS_BRIGHTNESS_OFF") @Min(0) @Max(7) int powerOff,
                                 @Label("SETTINGS_BRIGHTNESS_IDLE") @Min(0) @Max(7) int idle,
                                 @Label("SETTINGS_BRIGHTNESS_MIN_AUTO") @Min(1) @Max(5) int minAuto,
                                 @Label("SETTINGS_BRIGHTNESS_SENSITIVITY") @Min(1) @Max(20) int autoSensitivity) {

            /**
             * The level of the state: while off, while on, while on and idle (Perl: Player::power,
             * ScreenSaver::screenSaver — idle dims only a player that is on)
             */
            public int level(boolean on, boolean idle) {
                return !on ? powerOff : idle ? this.idle : powerOn;
            }

            /** Perl: Buttons::Common brightness — the level of the state set */
            public Brightness withLevel(boolean on, boolean idle, int level) {
                return !on ? withPowerOff(level) : idle ? withIdle(level) : withPowerOn(level);
            }

            /** Perl: Player::power — turning on restores the saved level, unless it is completely dark */
            public Brightness poweredOn() {
                return powerOn < 1 ? withPowerOn(1) : this;
            }
        }

        /**
         * The font sizes to choose and the chosen one, as a position in the list (Perl: activeFont and
         * activeFont_curr while on, idleFont and idleFont_curr while off or idle) — the font family the display
         * renders with (GraphicsDisplay.fonts).
         */
        @With
        public record Fonts(List<String> active, @Label("SETTINGS_FONT_ACTIVE") @Min(0) int activeCurrent,
                            List<String> idle, @Label("SETTINGS_FONT_IDLE") @Min(0) int idleCurrent) {
            public static final Fonts NONE = new Fonts(List.of(), 0, List.of(), 0);
        }

        /**
         * How a line too long for the display scrolls (Squeezebox2Display, Scroller).
         *
         * @param mode   Perl: scrollMode — 0 always, 1 once and stop, 2 none
         * @param pause  seconds before the text scrolls again (Perl: scrollPause; Double: the large font)
         * @param rate   seconds per step (Perl: scrollRate)
         * @param pixels pixels per step of a graphic display (Perl: scrollPixels, 1–20)
         */
        @With
        public record Scrolling(@Label("SETTINGS_SCROLL_MODE") @Min(0) @Max(2) int mode,
                                @Label("SETTINGS_SCROLL_PAUSE") double pause,
                                @Label("SETTINGS_SCROLL_PAUSE_DOUBLE") double pauseDouble,
                                @Label("SETTINGS_SCROLL_RATE") double rate,
                                @Label("SETTINGS_SCROLL_RATE_DOUBLE") double rateDouble,
                                @Label("SETTINGS_SCROLL_PIXELS") @Min(1) @Max(20) int pixels,
                                @Label("SETTINGS_SCROLL_PIXELS_DOUBLE") @Min(1) @Max(20) int pixelsDouble) {
        }

        /** A mode out of a list of modes to choose: the current one is a position in the list */
        @With
        public record Modes(@Min(0) int current, List<Integer> available) {
        }

        /** @param formats positions in the server's title formats; current a position in formats */
        @With
        public record TitleFormats(List<Integer> formats,
                                   @Label("SETTINGS_TITLE_FORMAT_PLAYER") @Help("SETTINGS_TITLE_FORMAT_PLAYER_DESC")
                                   @Min(0) int current) {

            /**
             * Perl: Slim::Music::Info::standardTitleFormat($client) — the chosen format out of the server's; null if
             * a position points to none
             */
            public String format(List<String> serverFormats) {
                if (current >= formats.size()) return null;
                int index = formats.get(current);
                return index >= 0 && index < serverFormats.size() ? serverFormats.get(index) : null;
            }
        }

        /** Perl: Display::Text — doublesize, offDisplaySize, largeTextFont */
        @With
        public record Text(@Label("SETTINGS_TEXT_DOUBLE_SIZE") boolean doubleSize,
                           @Label("SETTINGS_TEXT_OFF_DOUBLE_SIZE") boolean offDoubleSize,
                           @Label("SETTINGS_TEXT_LARGE_FONT") boolean largeFont) {
        }
    }

    /**
     * The screensavers by their mode names (Perl: screensaver — while playing, idlesaver — stopped, offsaver — off,
     * alarmsaver — while an alarm sounds; screensavertimeout — the idle time before one starts).
     *
     * @param clock the formats of the clock screensaver (Perl: plugin.datetime; core.screen Clock)
     */
    @With
    public record ScreenSavers(@Label("SETTINGS_SAVER_PLAYING") @NotBlank String playing,
                               @Label("SETTINGS_SAVER_STOPPED") @NotBlank String stopped,
                               @Label("SETTINGS_SAVER_OFF") @NotBlank String off,
                               @Label("SETTINGS_SAVER_ALARM") @NotBlank String alarm,
                               @Label("SETTINGS_SAVER_TIMEOUT") @DurationMin(seconds = 0) Duration timeout,
                               @Valid Clock clock) {

        /**
         * Perl: plugin.datetime timeFormat, dateFormat — empty: the server's; the date of a narrow display then is a
         * short long date (core.screen Clock)
         */
        @With
        public record Clock(Optional<String> timeFormat, Optional<String> dateFormat) {
        }
    }

    /** @param irMap the map file of the remote; disabledIrSets the IR code sets the player ignores */
    @With
    public record Remote(@NotBlank String irMap, List<String> disabledIrSets) {

        /** The map file of the remote the server brings (Perl: Slim::Hardware::IR::defaultMapFile) */
        public static final String DEFAULT_IR_MAP = "ir/Default.map";
    }

    /**
     * One of the player's ten preset buttons (Perl: Client setPreset — an entry of the client pref presets).
     *
     * @param slot   1–10 (Perl: the position in the list, which may have gaps)
     * @param title  what it shows
     * @param kind   Perl: the type of the preset — audio, playlist or link. player.yaml writes the name (AUDIO) and
     *               still reads the LMS type (audio); another type of the LMS (opml …) reads as LINK (UrlKind.ofType).
     * @param parser Perl: the XMLBrowser parser, if any
     * @param image  the picture of what was saved, e.g. a station's logo (an external URL or a path of the server's
     *               files): the preset plays with it. Unlike Perl, which keeps no picture in a preset and finds the
     *               logo of a station only in its cache of the URLs seen lately.
     */
    public record Preset(@Min(1) @Max(10) int slot, @NotBlank String url, @NotBlank String title,
                         @NotNull UrlKind kind, Optional<String> parser, Optional<String> image) {

        /**
         * Perl: Client::setPreset — a preset only with a slot, a URL and a title (Perl truth: not empty, not "0"); the
         * parser and the image only if given. Empty: nothing is saved.
         * Unlike Perl: only the ten slots 1–10; Perl also keeps a slot beyond (no controller sends one).
         */
        public static Optional<Preset> of(int slot, Playable playable) {
            if (slot < 1 || slot > 10 || !present(playable.url()) || !present(playable.title())) return Optional.empty();
            return Optional.of(new Preset(slot, playable.url(), playable.title(), playable.kind(),
                    playable.parser().filter(Preset::present), playable.image().filter(Preset::present)));
        }

        private static boolean present(String value) {
            return value != null && !value.isEmpty() && !value.equals("0");
        }
    }

    /** the preset in a slot (1–10), if one is set */
    public Optional<Preset> preset(int slot) {
        return presets.stream().filter(p -> p.slot() == slot).findFirst();
    }

    /** Perl: Client::setPreset — the preset in its slot, replacing the one there; the presets in slot order */
    public PlayerSettings withPreset(Preset preset) {
        return withPresets(Stream.concat(presets.stream().filter(p -> p.slot() != preset.slot()), Stream.of(preset))
                .sorted(Comparator.comparingInt(Preset::slot)).toList());
    }

    /**
     * All presets at once, as a client sets them that knows no picture (the LMS keeps none): a preset without a
     * picture that keeps the slot and URL it had keeps its picture
     */
    public PlayerSettings withPresetsKeepingImages(List<Preset> presets) {
        return withPresets(presets.stream().map(preset -> preset.image().isPresent() ? preset : this.presets.stream()
                .filter(before -> before.slot() == preset.slot() && before.url().equals(preset.url()))
                .findFirst().map(before -> new Preset(preset.slot(), preset.url(), preset.title(), preset.kind(),
                        preset.parser(), before.image()))
                .orElse(preset)).toList());
    }

    /** Perl: transitionType 0–4 */
    public enum Transition {
        @Label("SETTINGS_TRANSITION_NONE") NONE,
        @Label("SETTINGS_TRANSITION_CROSSFADE") CROSSFADE,
        @Label("SETTINGS_TRANSITION_FADE_IN") FADE_IN,
        @Label("SETTINGS_TRANSITION_FADE_OUT") FADE_OUT,
        @Label("SETTINGS_TRANSITION_FADE_IN_OUT") FADE_IN_OUT
    }

    /** Perl: replayGainMode 0–3 */
    public enum ReplayGain {
        @Label("SETTINGS_REPLAY_GAIN_OFF") OFF,
        @Label("SETTINGS_REPLAY_GAIN_TRACK") TRACK,
        @Label("SETTINGS_REPLAY_GAIN_ALBUM") ALBUM,
        @Label("SETTINGS_REPLAY_GAIN_SMART") SMART
    }

    /** Perl: outputChannels 0–3 */
    public enum OutputChannels {
        @Label("SETTINGS_CHANNELS_STEREO") STEREO,
        @Label("SETTINGS_CHANNELS_LEFT") LEFT,
        @Label("SETTINGS_CHANNELS_RIGHT") RIGHT,
        @Label("SETTINGS_CHANNELS_COMBINED") COMBINED
    }

    /** Perl: powerOnResume — "<what power off does>Off-<what power on does>On" */
    public enum PowerOnResume {
        @Label("SETTINGS_RESUME_PAUSE_PLAY") PAUSE_OFF_PLAY_ON(false, false, true),
        @Label("SETTINGS_RESUME_PAUSE_NONE") PAUSE_OFF_NONE_ON(false, false, false),
        @Label("SETTINGS_RESUME_STOP_PLAY") STOP_OFF_PLAY_ON(true, false, true),
        @Label("SETTINGS_RESUME_STOP_NONE") STOP_OFF_NONE_ON(true, false, false),
        @Label("SETTINGS_RESUME_STOP_RESET_PLAY") STOP_OFF_RESET_PLAY_ON(true, true, true),
        @Label("SETTINGS_RESUME_STOP_RESET") STOP_OFF_RESET_ON(true, true, false);

        private final boolean stopsOnPowerOff;
        private final boolean resetsOnPowerOn;
        private final boolean playsOnPowerOn;

        PowerOnResume(boolean stopsOnPowerOff, boolean resetsOnPowerOn, boolean playsOnPowerOn) {
            this.stopsOnPowerOff = stopsOnPowerOff;
            this.resetsOnPowerOn = resetsOnPowerOn;
            this.playsOnPowerOn = playsOnPowerOn;
        }

        /** Power off stops instead of pausing */
        public boolean stopsOnPowerOff() {
            return stopsOnPowerOff;
        }

        /** Power on goes back to the first track */
        public boolean resetsOnPowerOn() {
            return resetsOnPowerOn;
        }

        /** Power on plays again what played at power off */
        public boolean playsOnPowerOn() {
            return playsOnPowerOn;
        }
    }

    /** Perl: digitalOutputEncoding 0–1 */
    public enum DigitalOutput {
        @Label("SETTINGS_SOURCE_SPDIF") SPDIF,
        @Label("SETTINGS_SOURCE_AES_EBU") AES_EBU
    }

    /** Perl: clockSource 0–5 */
    public enum ClockSource {
        @Label("SETTINGS_CLOCK_INTERNAL") INTERNAL,
        @Label("SETTINGS_CLOCK_WORD_CLOCK") WORD_CLOCK,
        @Label("SETTINGS_SOURCE_BALANCED_AES") BALANCED_AES,
        @Label("SETTINGS_SOURCE_BNC_SPDIF") BNC_SPDIF,
        @Label("SETTINGS_SOURCE_RCA_SPDIF") RCA_SPDIF,
        @Label("SETTINGS_SOURCE_OPTICAL_SPDIF") OPTICAL_SPDIF
    }

    /** Perl: fxloopSource 0–4 */
    public enum FxLoopSource {
        @Label("SETTINGS_FX_LOOP_OFF") DISABLED,
        @Label("SETTINGS_SOURCE_BALANCED_AES") BALANCED_AES,
        @Label("SETTINGS_SOURCE_BNC_SPDIF") BNC_SPDIF,
        @Label("SETTINGS_SOURCE_RCA_SPDIF") RCA_SPDIF,
        @Label("SETTINGS_SOURCE_OPTICAL_SPDIF") OPTICAL_SPDIF
    }

    /** Perl: fxloopClock 0–1 */
    public enum FxLoopClock {
        @Label("SETTINGS_FX_LOOP_SYNCHRONOUS") SYNCHRONOUS,
        @Label("SETTINGS_FX_LOOP_ASYNCHRONOUS") ASYNCHRONOUS
    }

    /** Perl: analogOutMode 0–3 (Boom) */
    public enum AnalogOut {
        @Label("SETTINGS_LINE_OUT_HEADPHONES") HEADPHONES,
        @Label("SETTINGS_LINE_OUT_SUBWOOFER") SUB_OUT,
        @Label("SETTINGS_LINE_OUT_ALWAYS_ON") ALWAYS_ON,
        @Label("SETTINGS_LINE_OUT_ALWAYS_OFF") ALWAYS_OFF
    }
}
