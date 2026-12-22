package net.haraldkreuzer.jslimserver.core.slimproto;

import java.util.Map;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.DeviceVolume;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Audio;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Hardware;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

import static net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Feature.*;

/**
 * Sends a changed player setting to the device, if the device has it (Perl: the setChange handlers of Player.pm,
 * Squeezebox2.pm, Boom.pm and Utils/Prefs.pm). Runs in the player's mailbox: the
 * settings change there and the event comes at once. At the HELO the same mapping sends the whole state once.
 * <p>
 * The settings a player of the Squeezebox2 family keeps itself ({@link FirmwareSetting}) go by setd only while it is
 * stopped, else when it stops; the player answers by SETD, and its value becomes the setting (Perl:
 * Squeezebox2::setPlayerSetting, playerSettingsFrame).
 * <p>
 * The gain frame goes with the sequence numbers the player keeps (core.player.Player: a SqueezePlay's seq_no, once the
 * controller's; set by PlayerControl around the command).
 */
@Component
public class DeviceSettings implements DeviceVolume {

    private static final Logger LOGGER = LoggerFactory.getLogger(DeviceSettings.class);

    private final Players players;
    private final PlayerSettingsService settings;
    private final SettingsStore store;
    private final PlayerMailboxes mailboxes;

    public DeviceSettings(Players players, PlayerSettingsService settings, SettingsStore store,
                          PlayerMailboxes mailboxes) {
        this.mailboxes = mailboxes;
        this.players = players;
        this.settings = settings;
        this.store = store;
    }

    @EventListener
    public void onSettings(SettingsChanged.PerPlayer<PlayerSettings> change) {
        PlayerId player = change.playerId();
        players.connected(player).ifPresent(device -> {
            send(device, Optional.of(change.before().audio()), change.after().audio());
            if (change.before().power().on() != change.after().power().on())
                sendAudioOutputs(device, change.after().power().on());
            sendHardware(device, player, change.before(), change.after());
            sendBrightness(device, change.before(), change.after(), device.idle());
            // Perl: DateTime::Plugin setChange timeFormat → Boom::setRTCTime
            if (device.profile().has(RTC_ALARM) && !change.before().screenSavers().clock().timeFormat()
                    .equals(change.after().screenSavers().clock().timeFormat()))
                sendClock(device, timeFormat(change.after(), store.get(ServerSettings.AREA)));
        });
    }

    /** Perl: ScreenSaver::screenSaver dims to idleBrightness, ScreenSaver::wakeup restores the level of the state */
    @EventListener
    public void onIdle(PlayerEvent.IdleChanged change) {
        PlayerId player = change.playerId();
        players.connected(player).ifPresent(device -> {
            PlayerSettings now = settings.get(PlayerSettings.AREA, player);
            OptionalInt before = brightness(device, now, !change.idle());
            OptionalInt after = brightness(device, now, change.idle());
            if (!after.equals(before)) after.ifPresent(value -> device.send(DeviceFrames.brightness(value)));
        });
    }

    /** Perl: Squeezebox2::stop — the settings kept back while playing go now */
    @EventListener
    public void onPlayback(PlayerEvent.PlaybackStateChanged change) {
        if (change.state() != PlayerEvent.Playback.STOPPED) return;
        PlayerId player = change.playerId();
        players.connected(player).ifPresent(device -> {
            List<FirmwareSetting> pending = List.copyOf(FirmwareState.of(device).pending);
            FirmwareState.of(device).pending.clear();
            PlayerSettings now = settings.get(PlayerSettings.AREA, player);
            for (FirmwareSetting setting : pending) sendFirmware(device, setting, setting.value(now), true);
        });
    }

    /**
     * Perl: Utils::Prefs setChange timeFormat → Boom::setRTCTime (with the player's format, if it has one) — in each
     * player's mailbox: the change of a server setting comes on the thread that made it
     */
    @EventListener
    public void onServerSettings(SettingsChanged.Global<ServerSettings> change) {
        if (change.before().text().time().equals(change.after().text().time())) return;
        for (Player device : players.all()) {
            mailboxes.of(device.id()).post(() -> {
                if (!device.connected() || !device.profile().has(RTC_ALARM)) return;
                sendClock(device, timeFormat(settings.get(PlayerSettings.AREA, device.id()), change.after()));
            });
        }
    }

    /** Perl: the reconnect of Squeezebox2, Transporter and Boom — at the HELO, after the settings are open */
    public void connected(PlayerId player) {
        players.connected(player).ifPresent(device -> {
            DeviceProfile profile = device.profile();
            PlayerSettings now = settings.get(PlayerSettings.AREA, player);
            if (profile.has(BOOM_DAC)) DeviceFrames.boomWooferTables().forEach(device::send);
            send(device, Optional.empty(), now.audio());
            // Perl: Boom::reconnect — re-initialise some prefs which aren't stored on the player
            if (profile.has(LINE_IN)) device.send(DeviceFrames.boomLineInGain(now.hardware().lineInLevel()));
            // Perl: Player::init — power($prefs power) switches the outputs
            sendAudioOutputs(device, now.power().on());
            // Perl: Squeezebox2::reconnect, Transporter::reconnect — the player tells what it keeps
            if (profile.has(PLAYER_SETTINGS)) {
                device.send(DeviceFrames.setdQuery(FirmwareSetting.PLAYER_NAME));
                device.send(DeviceFrames.setdQuery(FirmwareSetting.DISABLE_DAC));
            }
            if (profile.has(EFFECTS_LOOP)) {
                device.send(DeviceFrames.setdQuery(FirmwareSetting.DIGITAL_OUTPUT));
                device.send(DeviceFrames.setdQuery(FirmwareSetting.WORD_CLOCK_OUTPUT));
                device.send(DeviceFrames.setdQuery(FirmwareSetting.POWER_OFF_DAC));
            }
            sendHardware(device, player, null, now);
            if (profile.has(RTC_ALARM)) sendClock(device, timeFormat(now, store.get(ServerSettings.AREA)));
            sendBrightness(device, null, now, device.idle());
            // Perl: Transporter::reconnect — the network unless a digital input plays
            if (profile.has(DIGITAL_IN) && !device.playsInput()) AudioInputs.setDigitalInput(device, 0);
        });
    }

    /** Perl: Squeezebox2::playerSettingsFrame — the player's answer for one of the settings it keeps */
    public void received(PlayerId player, ClientFrame.Setd frame) {
        Optional<FirmwareSetting> known = FirmwareSetting.of(frame.id());
        Optional<Player> connected = players.connected(player);
        if (known.isEmpty() || connected.isEmpty()) return;
        FirmwareSetting setting = known.get();
        Player device = connected.get();
        FirmwareState.of(device).waiting.remove(setting);

        Object value = decode(setting, frame.value());
        LOGGER.info("{}: the player has {} = {}", player, setting, value);
        if (value == null) {
            // only send the value to the firmware if we actually have one
            sendFirmware(device, setting, setting.value(settings.get(PlayerSettings.AREA, player)), stopped(device));
            return;
        }
        FirmwareState.of(device).inDevice.put(setting, value);
        Map<String, SettingsValues.Problem> refused = settings.tryUpdate(PlayerSettings.AREA, player,
                s -> SettingsValues.converted(setting.name(), value, () -> setting.with(s, value))).errors();
        if (!refused.isEmpty()) LOGGER.warn("{}: the player's {} = {} not taken {}", player, setting, value, refused);
    }

    // =================================================================================================================

    /** What changed of the audio from before (empty: everything) to after */
    private void send(Player device, Optional<Audio> before, Audio after) {
        DeviceProfile profile = device.profile();
        if (profile.has(BOOM_DAC)) {
            // Perl: Boom::bass, Boom::treble, Boom::stereoxl
            if (changed(before, after, Audio::bass) || changed(before, after, Audio::treble))
                device.send(DeviceFrames.boomTone(after.bass(), after.treble(), profile.mixer()));
            if (changed(before, after, Audio::stereoXl))
                device.send(DeviceFrames.boomStereoXl(after.stereoXl()));
        }
        // Perl: setChange volume → Squeezebox2::volume; setChange balance and digitalVolumeControl →
        // $client->volume($client->volume); the preamp is part of the same frame. Not at the HELO: Perl sends the
        // volume with the stream (sendVolume).
        if (before.isPresent() && (changed(before, after, Audio::volume) || profile.has(VOLUME_CONTROL)
                && (changed(before, after, Audio::balance) || changed(before, after, Audio::digitalVolumeControl)
                || changed(before, after, Audio::preampAttenuation))))
            // a stored volume forgets the temporary one of a fade (Perl: Client::volume)
            sendVolume(device, after, changed(before, after, Audio::volume)
                    ? after.volume() : device.tempVolume().orElse((double) after.volume()));
    }

    /**
     * The volume the device should have now: the temporary volume of a fade, if there is one, else the stored one.
     * Perl: Squeezebox::stream — "make sure volume is set" after a stream start; also each step of a fade
     * (core.player VolumeFades) and the input again at a resume (StreamDevice). Who wants the stored volume back,
     * whatever a fade left, calls VolumeFades.restoreStoredVolume (the inputs, Perl: Boom::setLineIn).
     */
    @Override
    public void sendVolume(PlayerId player) {
        players.connected(player).ifPresent(device -> {
            Audio audio = settings.get(PlayerSettings.AREA, player).audio();
            sendVolume(device, audio, device.tempVolume().orElse((double) audio.volume()));
        });
    }

    private static void sendVolume(Player device, Audio audio, double volume) {
        device.send(DeviceFrames.audg(volume, device.profile().volumeCurve(), audio, device.takeSequence()));
    }

    /** Perl: Squeezebox2::audio_outputs_enable — digital out and DAC on or off; the SB1 has none */
    private static void sendAudioOutputs(Player device, boolean on) {
        if (!device.profile().has(AUDIO_OUTPUTS)) return;
        device.send(DeviceFrames.audioOutputs(on));
    }

    /** The hardware settings that changed from before (null: at the HELO) to after */
    private void sendHardware(Player device, PlayerId player, PlayerSettings before, PlayerSettings after) {
        DeviceProfile profile = device.profile();
        if (before != null && profile.has(PLAYER_SETTINGS)) {
            for (FirmwareSetting setting : FirmwareSetting.values()) {
                Object value = setting.value(after);
                if (value.equals(setting.value(before))) continue;
                // the value came from the device: it has it already
                if (value.equals(FirmwareState.of(device).inDevice.get(setting))) continue;
                sendFirmware(device, setting, value, stopped(device));
            }
        }
        Hardware was = before != null ? before.hardware() : null;
        Hardware now = after.hardware();
        // Perl: Transporter::updateClockSource, updateEffectsLoop, updateRolloff (reconnect, setChange in
        // Utils/Prefs.pm) — for the Transporter and the SoftSqueeze, its subclass, also without an external clock
        if (profile.has(EFFECTS_LOOP) && (was == null || was.clockSource() != now.clockSource()))
            device.send(DeviceFrames.clockSource(now.clockSource()));
        if (profile.has(EFFECTS_LOOP) && (was == null || was.fxLoopSource() != now.fxLoopSource()
                || was.fxLoopClock() != now.fxLoopClock()))
            device.send(DeviceFrames.effectsLoop(now.fxLoopSource(), now.fxLoopClock()));
        if (profile.has(ROLLOFF) && (was == null || was.rolloffSlow() != now.rolloffSlow()))
            device.send(DeviceFrames.rolloff(now.rolloffSlow()));
        // Perl: setChange lineInLevel → Boom::setLineInLevel (at the HELO in connected)
        if (was != null && profile.has(LINE_IN) && was.lineInLevel() != now.lineInLevel())
            device.send(DeviceFrames.boomLineInGain(now.lineInLevel()));
        // Perl: setChange analogOutMode → Boom::setAnalogOutMode; not at the HELO
        if (was != null && profile.has(HEAD_SUB_OUT) && !was.analogOut().equals(now.analogOut()))
            now.analogOut().ifPresent(mode -> device.send(DeviceFrames.analogOut(mode)));
    }

    /**
     * The brightness of the state, if its value changed from before (null: at the HELO) — Perl: Squeezebox::reconnect
     * and Player::power set it; a changed level takes effect within a second (ScreenSaver::screenSaver compares every
     * second), here at once; a new minAutoBrightness or sensAutoBrightness sends the Boom's sensor level again
     * (setChange in Player/Boom.pm). Idle comes from the screensaver's timer (Player.idle).
     */
    private static void sendBrightness(Player device, PlayerSettings before, PlayerSettings after,
                                       boolean idle) {
        OptionalInt now = brightness(device, after, idle);
        if (before == null || !now.equals(brightness(device, before, idle)))
            now.ifPresent(value -> device.send(DeviceFrames.brightness(value)));
    }

    private static OptionalInt brightness(Player device, PlayerSettings settings, boolean idle) {
        PlayerSettings.Display.Brightness brightness = settings.display().brightness();
        return DeviceFrames.brightnessValue(device.profile().display(), brightness,
                brightness.level(settings.power().on(), idle));
    }

    /**
     * Perl: Squeezebox2::setPlayerSetting — sent only while the player is stopped and no answer is awaited for the
     * setting; else kept back until it stops
     */
    private void sendFirmware(Player device, FirmwareSetting setting, Object value, boolean stopped) {
        FirmwareState state = FirmwareState.of(device);
        if (stopped && !state.waiting.contains(setting)) {
            device.send(DeviceFrames.setd(setting, value));
            state.waiting.add(setting);
            state.inDevice.put(setting, value);
        } else {
            LOGGER.info("Pending change for {}", setting);
            state.pending.add(setting);
        }
    }

    /**
     * Perl: $client->isStopped — the playback is stopped, whatever the power; false before the player has its
     * playback
     */
    private static boolean stopped(Player device) {
        return device.playback().map(Playback::isStopped).orElse(false);
    }

    /** Perl: Boom::setRTCTime — the clock's time format of the player (plugin.datetime timeFormat), else the server's */
    private static String timeFormat(PlayerSettings player, ServerSettings server) {
        return player.screenSavers().clock().timeFormat().filter(format -> !format.isEmpty())
                .orElse(server.text().time());
    }

    /** Perl: Boom::setRTCTime — the format of the display (12 hours if the time format has %p), the time */
    private void sendClock(Player device, String timeFormat) {
        DeviceFrames.rtcTime(timeFormat.contains("%p"), LocalTime.now()).forEach(device::send);
    }

    /** The value of the SETD after the id: the name up to its zero byte, else a byte; null if there is none */
    private static Object decode(FirmwareSetting setting, byte[] value) {
        if (setting.isText()) {
            int end = 0;
            while (end < value.length && value[end] != 0) end++;
            return end == 0 ? null : new String(value, 0, end, StandardCharsets.UTF_8);
        }
        return value.length == 0 ? null : value[0] & 0xFF;
    }

    private static boolean changed(Optional<Audio> before, Audio after, Function<Audio, Object> part) {
        return before.map(b -> !Objects.equals(part.apply(b), part.apply(after))).orElse(true);
    }
}
