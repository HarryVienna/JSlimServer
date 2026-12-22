package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.PowerOnResume;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Preset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.codes;
import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.emptyAs;

/**
 * The LMS names of the player settings and the alarm's (Perl: the client prefs of Slim::Utils::Prefs). The formats of
 * the clock screensaver have no name here: Perl keeps them in the namespace of the DateTime plugin
 * ({@code plugin.datetime:timeFormat}), which the LMS protocols do not reach yet. A pref the player can leave to the
 * server
 * ({@code playtrackalbum}, {@code defeatDestructiveTouchToPlay}) reads as null while not set; {@link PlayerPrefs}
 * then answers the server's. The names {@code disabled_<node>} are not entries here but parts of one setting
 * ({@link PlayerPrefs}).
 */
public final class PlayerPrefTable {

    private PlayerPrefTable() {
    }

    private static final LmsPrefs<PlayerSettings> PLAYER = LmsPrefs.of(PlayerSettings.AREA);
    private static final LmsPrefs<AlarmSettings> ALARM = LmsPrefs.of(AlarmSettings.AREA);

    /** Perl: the values of powerOnResume */
    private static final Map<PowerOnResume, String> POWER_ON_RESUME = Map.of(
            PowerOnResume.PAUSE_OFF_PLAY_ON, "PauseOff-PlayOn", PowerOnResume.PAUSE_OFF_NONE_ON, "PauseOff-NoneOn",
            PowerOnResume.STOP_OFF_PLAY_ON, "StopOff-PlayOn", PowerOnResume.STOP_OFF_NONE_ON, "StopOff-NoneOn",
            PowerOnResume.STOP_OFF_RESET_PLAY_ON, "StopOff-ResetPlayOn", PowerOnResume.STOP_OFF_RESET_ON, "StopOff-ResetOn");

    public static final List<LmsPref<?>> ALL = List.of(
            PLAYER.pref("playername", "name"),
            // audio
            PLAYER.pref("bass", "audio.bass"),
            PLAYER.pref("treble", "audio.treble"),
            PLAYER.pref("pitch", "audio.pitch"),
            PLAYER.pref("balance", "audio.balance"),
            PLAYER.pref("stereoxl", "audio.stereoXl"),
            PLAYER.pref("digitalVolumeControl", "audio.digitalVolumeControl"),
            PLAYER.pref("preampVolumeControl", "audio.preampAttenuation"),
            PLAYER.pref("transitionType", "audio.transition"),
            PLAYER.pref("transitionDuration", "audio.transitionDuration"),
            PLAYER.pref("transitionSmart", "audio.smartTransition"),
            PLAYER.pref("fadeInDuration", "audio.fadeIn"),
            PLAYER.pref("replayGainMode", "audio.replayGain"),
            PLAYER.pref("remoteReplayGain", "audio.remoteReplayGain"),
            PLAYER.pref("outputChannels", "audio.outputChannels"),
            PLAYER.pref("mp3SilencePrelude", "audio.mp3SilencePrelude"),
            // power
            PLAYER.pref("powerOnResume", "power.onResume", codes(POWER_ON_RESUME)),
            // browse: the player's values of server settings — null while not set
            PLAYER.pref("playtrackalbum", "browse.playWholeAlbum", emptyAs(null)),
            PLAYER.pref("defeatDestructiveTouchToPlay", "browse.touchToPlay", emptyAs(null)),
            // streaming
            PLAYER.pref("maxBitrate", "streaming.maxBitrate", emptyAs(0)),
            PLAYER.pref("bufferThreshold", "streaming.bufferThreshold"),
            // hardware
            PLAYER.pref("digitalOutputEncoding", "hardware.digitalOutput"),
            PLAYER.pref("wordClockOutput", "hardware.wordClockOutput"),
            PLAYER.pref("clockSource", "hardware.clockSource"),
            PLAYER.pref("powerOffDac", "hardware.powerOffDac"),
            PLAYER.pref("disableDac", "hardware.disableDac"),
            polarityInversion(),
            PLAYER.pref("fxloopSource", "hardware.fxLoopSource"),
            PLAYER.pref("fxloopClock", "hardware.fxLoopClock"),
            PLAYER.pref("rolloffSlow", "hardware.rolloffSlow"),
            // Perl: -1 while the user has not chosen
            PLAYER.pref("analogOutMode", "hardware.analogOut", emptyAs(-1)),
            PLAYER.pref("lineInLevel", "hardware.lineInLevel"),
            PLAYER.pref("lineInAlwaysOn", "hardware.lineInAlwaysOn"),
            presets(),
            // what the player remembers
            PLAYER.pref("volume", "audio.volume"),
            PLAYER.pref("power", "power.on"),
            PLAYER.pref("mute", "playback.muted"),
            PLAYER.pref("repeat", "playback.repeat"),
            PLAYER.pref("shuffle", "playback.shuffle"),
            PLAYER.pref("playingAtPowerOff", "playback.playingAtPowerOff"),
            PLAYER.pref("positionAtDisconnect", "playback.positionAtDisconnect"),
            // the alarm
            ALARM.pref("alarmsEnabled", "enabled"),
            ALARM.pref("alarmDefaultVolume", "defaultVolume"),
            ALARM.pref("alarmSnoozeSeconds", "snooze"),
            // Perl: 0 = the alarm never ends by itself
            ALARM.pref("alarmTimeoutSeconds", "timeout", emptyAs(0)),
            ALARM.pref("alarmfadeseconds", "fadeIn"),
            new LmsPref<>("alarms", AlarmSettings.AREA, a -> LmsAlarms.toLms(a.alarms()),
                    (a, v) -> a.withAlarmsKeepingImages(LmsAlarms.fromLms(v))),
            // the display
            PLAYER.pref("powerOnBrightness", "display.brightness.powerOn"),
            PLAYER.pref("powerOffBrightness", "display.brightness.powerOff"),
            PLAYER.pref("idleBrightness", "display.brightness.idle"),
            PLAYER.pref("minAutoBrightness", "display.brightness.minAuto"),
            PLAYER.pref("sensAutoBrightness", "display.brightness.autoSensitivity"),
            PLAYER.pref("activeFont", "display.fonts.active"),
            PLAYER.pref("activeFont_curr", "display.fonts.activeCurrent"),
            PLAYER.pref("idleFont", "display.fonts.idle"),
            PLAYER.pref("idleFont_curr", "display.fonts.idleCurrent"),
            PLAYER.pref("scrollMode", "display.scrolling.mode"),
            PLAYER.pref("scrollPause", "display.scrolling.pause"),
            PLAYER.pref("scrollPauseDouble", "display.scrolling.pauseDouble"),
            PLAYER.pref("scrollRate", "display.scrolling.rate"),
            PLAYER.pref("scrollRateDouble", "display.scrolling.rateDouble"),
            PLAYER.pref("scrollPixels", "display.scrolling.pixels"),
            PLAYER.pref("scrollPixelsDouble", "display.scrolling.pixelsDouble"),
            PLAYER.pref("alwaysShowCount", "display.alwaysShowCount"),
            PLAYER.pref("playingDisplayMode", "display.playing.current"),
            PLAYER.pref("playingDisplayModes", "display.playing.available"),
            PLAYER.pref("visualMode", "display.visualizer.current"),
            PLAYER.pref("visualModes", "display.visualizer.available"),
            PLAYER.pref("titleFormat", "display.titleFormats.formats"),
            PLAYER.pref("titleFormatCurr", "display.titleFormats.current"),
            PLAYER.pref("doublesize", "display.text.doubleSize"),
            PLAYER.pref("offDisplaySize", "display.text.offDoubleSize"),
            PLAYER.pref("largeTextFont", "display.text.largeFont"),
            // screensavers
            PLAYER.pref("screensaver", "screenSavers.playing"),
            PLAYER.pref("idlesaver", "screenSavers.stopped"),
            PLAYER.pref("offsaver", "screenSavers.off"),
            PLAYER.pref("alarmsaver", "screenSavers.alarm"),
            PLAYER.pref("screensavertimeout", "screenSavers.timeout"),
            // remote, home menu
            PLAYER.pref("irmap", "remote.irMap"),
            PLAYER.pref("disabledirsets", "remote.disabledIrSets"),
            PLAYER.pref("menuItem", "homeMenu"));

    private static final Map<String, LmsPref<?>> BY_NAME =
            ALL.stream().collect(Collectors.toUnmodifiableMap(LmsPref::name, Function.identity()));

    public static Optional<LmsPref<?>> named(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    // =================================================================================================================
    // The names that are no single component
    // =================================================================================================================

    /** Perl: 0 normal, 3 inverted (both channels — the bits of the strm flags); any other number counts as inverted */
    private static LmsPref<PlayerSettings> polarityInversion() {
        return LmsPref.number("polarityInversion", PlayerSettings.AREA, s -> s.hardware().polarityInversion() ? 3 : 0,
                (s, v) -> s.withHardware(s.hardware().withPolarityInversion(v != 0)));
    }

    /**
     * Perl: a list of ten slots, an empty slot is undef; a preset is a hash URL, text, type (, parser). The image of a
     * preset is not in the LMS hash: a slot set again with the same URL keeps it (the rule of the core).
     */
    private static LmsPref<PlayerSettings> presets() {
        return new LmsPref<>("presets", PlayerSettings.AREA, s -> presetSlots(s.presets()),
                (s, v) -> s.withPresetsKeepingImages(presets(v)));
    }

    private static List<Map<String, Object>> presetSlots(List<Preset> presets) {
        List<Map<String, Object>> slots = new ArrayList<>();
        int last = presets.stream().mapToInt(Preset::slot).max().orElse(0);
        for (int slot = 1; slot <= last; slot++) slots.add(null);
        for (Preset preset : presets) slots.set(preset.slot() - 1, presetHash(preset));
        return slots;
    }

    /** A preset as the LMS keeps it (Perl: Client setPreset — URL, text, type and the parser if any; no picture) */
    public static Map<String, Object> presetHash(Preset preset) {
        Map<String, Object> hash = new LinkedHashMap<>();
        hash.put("URL", preset.url());
        hash.put("text", preset.title());
        hash.put("type", preset.kind().type());
        preset.parser().ifPresent(parser -> hash.put("parser", parser));
        return hash;
    }

    static List<Preset> presets(Object value) {
        if (!(value instanceof List<?> slots)) throw new IllegalArgumentException("not a list: " + value);
        List<Preset> presets = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) {
            if (!(slots.get(i) instanceof Map<?, ?> hash)) continue;
            Object url = hash.get("URL");
            Object text = hash.get("text");
            Object type = hash.get("type");
            if (url == null || text == null) throw new IllegalArgumentException("a preset without URL or text");
            presets.add(new Preset(i + 1, url.toString(), text.toString(),
                    UrlKind.ofType(type != null ? type.toString() : null),
                    Optional.ofNullable(hash.get("parser")).map(Object::toString), Optional.empty()));
        }
        return presets;
    }

    /** The menu nodes of "My Music" the player hides, from the names disabled_<node> (PlayerPrefs) */
    static PlayerSettings withHidden(PlayerSettings s, String node, boolean hidden) {
        Set<String> nodes = new HashSet<>(s.browse().hiddenMenuNodes());
        if (hidden) nodes.add(node);
        else nodes.remove(node);
        return s.withBrowse(s.browse().withHiddenMenuNodes(nodes));
    }
}
