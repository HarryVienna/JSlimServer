package net.haraldkreuzer.jslimserver.core.device;

import lombok.With;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What a player device can do: device types as capabilities instead of a class hierarchy.
 * Perl: the has…/max…/min…/model/formats subs of Slim::Player::Client and its subclasses, resolved for one device,
 * its firmware revision and the capabilities of its HELO.
 *
 * @param model         Perl: $client->model ("squeezebox2", "boom", "baby" …)
 * @param exactModel    Perl: $client->model(1) — the exact type where one class covers two devices: "squeezebox3"
 *                      for a Squeezebox Classic, which is a Squeezebox2 to everything else; else the model
 * @param modelName     Perl: $client->modelName, null if the class has none
 * @param formats       what the player decodes, in its order of preference (Perl: $client->formats)
 * @param maxSampleRate Perl: maxSupportedSamplerate
 * @param maxSampleSize the bits per sample the player decodes at most (no Perl equivalent: the LMS sends any depth,
 *                      the SoftSqueeze does not play 24 bit)
 * @param display       the kind of its display (Perl: the class of $client->display)
 * @param home          the title and the default options of its home menu (Perl: homeheader, the menuItem default)
 */
public record DeviceProfile(String model, String exactModel, String modelName, List<String> formats, int maxSampleRate,
                            int maxSampleSize, Set<Feature> features, Mixer mixer, VolumeCurve volumeCurve,
                            @With Display display, Home home) {

    /**
     * The home menu of the player's class (Perl: Slim::Buttons::Home homeheader by the class; the menuItem default of
     * Player.pm, Boom.pm adds the line-in and the alarm, Transporter.pm the digital input). Unlike Perl: without RADIO —
     * the core has no radio; the menus of plugins come in by their weight (HomeMenu)
     */
    public enum Home {
        SQUEEZEBOX("SQUEEZEBOX_HOME", List.of("NOW_PLAYING", "BROWSE_MUSIC", "PLUGIN_MY_APPS_MODULE_NAME",
                "PLUGIN_APP_GALLERY_MODULE_NAME", "FAVORITES", "GLOBAL_SEARCH", "PLUGINS", "SETTINGS",
                "SQUEEZENETWORK_CONNECT")),
        BOOM("HOMEMENU", List.of("NOW_PLAYING", "BROWSE_MUSIC", "PLUGIN_MY_APPS_MODULE_NAME",
                "PLUGIN_APP_GALLERY_MODULE_NAME", "FAVORITES", "GLOBAL_SEARCH", "PLUGIN_LINE_IN", "PLUGINS", "ALARM",
                "SETTINGS", "SQUEEZENETWORK_CONNECT")),
        TRANSPORTER("TRANSPORTER_HOME", Lists.TRANSPORTER),
        /** Perl: a SoftSqueeze is a Transporter with its own title */
        SOFTSQUEEZE("SOFTSQUEEZE_HOME", Lists.TRANSPORTER);

        private final String title;
        private final List<String> menu;

        Home(String title, List<String> menu) {
            this.title = title;
            this.menu = menu;
        }

        /** Perl: homeheader — the string token of the home menu's title */
        public String title() {
            return title;
        }

        /** Perl: the menuItem default — the options of the home menu, in their order */
        public List<String> menu() {
            return menu;
        }

        private static final class Lists {
            static final List<String> TRANSPORTER = List.of("NOW_PLAYING", "BROWSE_MUSIC",
                    "PLUGIN_MY_APPS_MODULE_NAME", "PLUGIN_APP_GALLERY_MODULE_NAME", "FAVORITES", "GLOBAL_SEARCH",
                    "PLUGIN_DIGITAL_INPUT", "PLUGINS", "SETTINGS", "SQUEEZENETWORK_CONNECT");
        }
    }

    /**
     * Perl: the display classes — their defaults differ (fonts, display modes, brightness). NONE for the players
     * without a display of the server (SqueezePlay, Receiver).
     */
    public enum Display {
        /** Perl: NoDisplay has no maxBrightness; getBrightnessOptions then lists 0–4 */
        NONE(4, 4, false, false),
        TEXT(4, 4, false, false),
        SQUEEZEBOX_G(4, 4, false, true),
        SQUEEZEBOX2(4, 4, false, true),
        /** the Boom's level 6 follows the light sensor; its 160 pixels are narrow */
        BOOM(6, 5, true, true),
        TRANSPORTER(4, 4, false, true);

        private final int maxBrightness;
        private final int brightest;
        private final boolean narrow;
        private final boolean graphic;

        Display(int maxBrightness, int brightest, boolean narrow, boolean graphic) {
            this.maxBrightness = maxBrightness;
            this.brightest = brightest;
            this.narrow = narrow;
            this.graphic = graphic;
        }

        /**
         * A display of pixels with fonts, display modes and the visualizer (Perl: the display classes under
         * Slim::Display::Graphics)
         */
        public boolean graphic() {
            return graphic;
        }

        /**
         * Too narrow for more than the line itself: the texts in their short form where they have one (Perl:
         * Slim::Display::Boom::string), a short date on the clock and no alarm time beside the bell (Perl:
         * Plugin::DateTime — $client->display->isa('Slim::Display::Boom'))
         */
        public boolean narrow() {
            return narrow;
        }

        /** The highest brightness level (Perl: maxBrightness, the last index of brightnessMap) */
        public int maxBrightness() {
            return maxBrightness;
        }

        /**
         * The brightest fixed level; the levels above it follow the light sensor (Perl: getBrightnessOptions — a value
         * of brightnessMap over 255 is an ambient level)
         */
        public int brightest() {
            return brightest;
        }
    }

    /** Perl: the has… subs (and canHTTPS, playerManagesTZ) that answer 1 */
    public enum Feature {
        VOLUME_CONTROL, DIGITAL_OUT, HEAD_SUB_OUT, EFFECTS_LOOP, PRE_AMP, EXTERNAL_CLOCK, DIGITAL_IN, AESBEU,
        POWER_CONTROL, DISABLE_DAC, POLARITY_INVERSION, FRONT_PANEL, SERV, RTC_ALARM, LINE_IN, IR, OUTPUT_CHANNELS,
        BALANCE, ROLLOFF, COMPRESSION, SCROLLING, HTTPS,
        /** Perl: SqueezePlay::playerManagesTZ — the player keeps its own time zone */
        MANAGES_TIME_ZONE,
        /**
         * Perl: SqueezePlay::fade_volume — the player fades pause, unpause and mute itself, so a short fade (up to a
         * second) sets the volume at once (Radio, Touch)
         */
        LOCAL_AUDIO_CONTROL,
        /**
         * The player sounds a fallback alarm itself when the server's alarm does not play (Perl: Slim::Utils::Alarm
         * sound — "a squeezeplay-based player on or after r8312"), so the server does not check after the alarm
         */
        ALARM_FALLBACK,
        /**
         * The player keeps some settings itself (name, digital output, DAC, effects loop) and exchanges them by setd
         * (Perl: Squeezebox2::setPlayerSetting; Client::setPlayerSetting does nothing)
         */
        PLAYER_SETTINGS,
        /** Perl: Squeezebox2 and its subclasses — transitions between tracks (crossfade, fades) */
        TRANSITIONS,
        /** Perl: Squeezebox2 canDoReplayGain — the player applies a replay gain */
        REPLAY_GAIN,
        /** Perl: Boom — the light sensor the brightness follows (auto brightness) */
        AMBIENT_LIGHT,
        /** Perl: Transporter (and SoftSqueeze, a Transporter in software) — the knob, told its list (updateKnob) */
        KNOB,
        /**
         * A player that comes back stopped and without its stream is told to stop (Perl: Squeezebox::reconnect —
         * "Ensure that a new client is stopped, but only on sb2s")
         */
        STOP_ON_PSEUDO_RECONNECT,
        /** Perl: Squeezebox2::audio_outputs_enable — power switches the outputs (aude); Player.pm does nothing */
        AUDIO_OUTPUTS,
        /** Perl: Prefs::maxRate — no bitrate limit by default (a Squeezebox2), else only wired */
        UNLIMITED_BITRATE,
        /** Perl: Squeezebox1::requestStatus — a STAT is asked for by i2cc, not by strm 't' */
        STATUS_BY_I2C,
        /**
         * Perl: Squeezebox1::statHandler — the STAT events of the first Squeezebox, without the STMc of
         * Squeezebox2::statHandler.
         */
        SQUEEZEBOX1_EVENTS,
        /**
         * Perl: _stat_handler, model 'squeezebox' before revision 20 — the STAT tells the read and write pointers of a
         * buffer of 256 KB, not its size and fullness
         */
        READ_WRITE_POINTERS,
        /** Perl: Squeezebox::reconnect — vers whatever the revision (a SoftSqueeze; the others after revision 39) */
        SERVER_VERSION,
        /** Perl: SqueezePlay::init — sequenceNumber(0): the player numbers its volume changes */
        SEQUENCE_NUMBERS,
        /** Perl: Squeezebox::signalStrength from the STAT; SoftSqueeze answers undef */
        SIGNAL_STRENGTH,
        /** Perl: Boom::sendBDACFrame — tone, StereoXL and the woofer tables go to its DAC (bdac) */
        BOOM_DAC,
        /** Perl: Boom::welcomeScreen — the logo instead of "Welcome to …" */
        WELCOME_LOGO,
        /**
         * Perl: Squeezebox::needsUpgrade — the server updates the firmware by SlimProto (ureq, upda, updn); SoftSqueeze,
         * SqueezeSlave and SqueezePlay answer 0 (a SqueezePlay asks by firmwareupgrade and loads the file itself)
         */
        FIRMWARE_UPGRADE,
        /**
         * Perl: PLAYER_NEEDS_UPGRADE_2 — "Hold BRIGHTNESS to begin" under "needs upgrade"; not on the Boom
         * ($client->isa('Slim::Player::Boom'))
         */
        HOLD_BRIGHTNESS_TO_UPGRADE
    }

    public record Range(int min, int max) {

        public boolean contains(int value) {
            return value >= min && value <= max;
        }

        /** Perl: Client::_mixerPrefs — a value beyond the range becomes its end */
        public int clamp(int value) {
            return Math.max(min, Math.min(max, value));
        }

        /** The device has the control: it can be set to more than one value */
        public boolean adjustable() {
            return max > min;
        }
    }

    /** Perl: max…/min… of volume, bass, treble, pitch and XL (Boom) */
    @With
    public record Mixer(Range volume, Range bass, Range treble, Range pitch, Range xl) {

        /**
         * Perl: Client.pm — treble and bass 50…50 (no tone control), pitch 100. Perl's minVolume answers 100 (a bug
         * no client notices: nothing asks a non-player); 0 here.
         */
        public static final Mixer CLIENT = new Mixer(new Range(0, 100), new Range(50, 50), new Range(50, 50),
                new Range(100, 100), new Range(0, 0));

        public Range range(MixerControl control) {
            return switch (control) {
                case BASS -> bass;
                case TREBLE -> treble;
                case PITCH -> pitch;
                case STEREO_XL -> xl;
            };
        }

    }

    /** A client before its HELO: Perl's Client.pm defaults, an HTTP player that decodes MP3 */
    public static final DeviceProfile CLIENT = new DeviceProfile("unknown", "unknown", null, List.of("mp3"), 48000, 24,
            EnumSet.noneOf(Feature.class), Mixer.CLIENT, VolumeCurve.SQUEEZEBOX2, Display.NONE, Home.SQUEEZEBOX);

    public DeviceProfile {
        formats = List.copyOf(formats);
        features = features.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(features));
    }

    public boolean has(Feature feature) {
        return features.contains(feature);
    }

    /** Perl: Boom::hasLineIn, Transporter::hasDigitalIn — the device has inputs of its own (the Boom, the Transporter) */
    public boolean hasInputs() {
        return has(Feature.LINE_IN) || has(Feature.DIGITAL_IN);
    }
}
