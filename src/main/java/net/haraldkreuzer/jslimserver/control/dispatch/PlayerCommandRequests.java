package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * The LMS forms of the player commands of group A (transport, mixer, power, sleep): the parameters of the dispatch
 * entries become a {@link PlayerCommand} for the core (Perl: Slim::Control::Commands playcontrolCommand, timeCommand,
 * mixerCommand, powerCommand, sleepCommand — the parameter handling; the logic is in {@link PlayerControl}).
 */
@Component
public class PlayerCommandRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerCommandRequests.class);

    private final RequestCommands commands;
    private final Translations translations;

    public PlayerCommandRequests(RequestCommands commands, Translations translations) {
        this.commands = commands;
        this.translations = translations;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("mixer", "volume", "_newvalue"), 1, 0, 1, this::mixerVolume);
        registry.addDispatch(List.of("mixer", "muting", "_newvalue"), 1, 0, 1, this::mixerMuting);
        registry.addDispatch(List.of("mixer", "bass", "_newvalue"), 1, 0, 1, this::mixerControl);
        registry.addDispatch(List.of("mixer", "treble", "_newvalue"), 1, 0, 1, this::mixerControl);
        registry.addDispatch(List.of("mixer", "pitch", "_newvalue"), 1, 0, 1, this::mixerControl);
        registry.addDispatch(List.of("mixer", "stereoxl", "_newvalue"), 1, 0, 1, this::mixerControl);
        registry.addDispatch(List.of("pause", "_newvalue", "_fadein", "_suppressShowBriefly"), 1, 0, 0, this::pause);
        registry.addDispatch(List.of("play", "_fadein"), 1, 0, 0, this::play);
        registry.addDispatch(List.of("playlist", "jump", "_index", "_fadein", "_noplay", "_seekdata"), 1, 0, 0, this::playlistJump);
        registry.addDispatch(List.of("playlist", "index", "_index", "_fadein", "_noplay", "_seekdata"), 1, 0, 0, this::playlistJump);
        registry.addDispatch(List.of("playlist", "clear"), 1, 0, 0, this::playlistClear);
        registry.addDispatch(List.of("playlist", "delete", "_index"), 1, 0, 0, this::playlistDelete);
        registry.addDispatch(List.of("playlist", "zap", "_index"), 1, 0, 0, this::playlistZap);
        registry.addDispatch(List.of("playlist", "move", "_fromindex", "_toindex"), 1, 0, 0, this::playlistMove);
        registry.addDispatch(List.of("playlist", "repeat", "_newvalue"), 1, 0, 0, this::playlistRepeat);
        registry.addDispatch(List.of("playlist", "shuffle", "_newvalue"), 1, 0, 0, this::playlistShuffle);
        registry.addDispatch(List.of("name", "_newvalue"), 1, 0, 0, this::name);
        registry.addDispatch(List.of("sleep", "_newvalue"), 1, 0, 0, this::sleep);
        registry.addDispatch(List.of("power", "_newvalue", "_noplay"), 1, 0, 1, this::power);
        registry.addDispatch(List.of("stop"), 1, 0, 0, this::stop);
        registry.addDispatch(List.of("mode", "pause"), 1, 0, 0, this::mode);
        registry.addDispatch(List.of("mode", "play"), 1, 0, 0, this::mode);
        registry.addDispatch(List.of("mode", "stop"), 1, 0, 0, this::mode);
        registry.addDispatch(List.of("time", "_newvalue"), 1, 0, 0, this::time);
    }

    /**
     * Perl: Commands nameCommand — ['name', _newvalue]: the player gets the name ("0" changes nothing); the Jive menus
     * with the name follow (Perl: playerSettingsMenu($client); playerPower($client))
     */
    public void name(Request request) {
        Player player = request.getPlayer();
        String newValue = request.getParam("_newvalue");
        if (newValue == null || player == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        if (!"0".equals(newValue)) {
            commands.execute(request, new PlayerCommand.SetName(newValue));
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** ['play', _fadein] — the volume fades in over _fadein seconds */
    public void play(Request request) {
        execute(request, new PlayerCommand.Play(fadeIn(request)));
    }

    /**
     * ['pause', _newvalue, _fadein, _suppressShowBriefly] — _newvalue 1 pauses, 0 resumes, missing toggles; resuming,
     * the volume fades in over _fadein seconds
     */
    public void pause(Request request) {
        execute(request, new PlayerCommand.Pause(flag(request.getParam("_newvalue")), fadeIn(request)));
    }

    /** Perl: $request->getParam('_fadein') — seconds, only above 0 (StreamingController play, resume) */
    static Double fadeIn(Request request) {
        double seconds = PerlUtils.toNumber(request.getParams().get("_fadein"));
        return seconds > 0 ? seconds : null;
    }

    /** ['stop'] */
    public void stop(Request request) {
        execute(request, new PlayerCommand.Stop());
    }

    /**
     * ['mode', 'play'|'pause'|'stop'] — deprecated in Perl, but SqueezePlay sends ['mode', 'play'] for its play key
     * (resumes a paused player). Perl: playcontrolCommand — like play, pause 1, stop.
     */
    public void mode(Request request) {
        switch (request.getRequest(1)) {
            case "play" -> execute(request, new PlayerCommand.Play());
            case "pause" -> execute(request, new PlayerCommand.Pause(true));
            case "stop" -> execute(request, new PlayerCommand.Stop());
            default -> request.setStatus(RequestStatus.BAD_DISPATCH);
        }
    }

    /** ['time', _newvalue] — seconds, "+10"/"-10" relative */
    public void time(Request request) {
        String value = text(request.getParams().get("_newvalue"));
        try {
            double seconds = Double.parseDouble(value);
            execute(request, new PlayerCommand.Seek(seconds, isRelative(value)));
        } catch (NumberFormatException e) {
            request.setStatus(RequestStatus.BAD_PARAMS);
        }
    }

    /**
     * ['mixer', 'volume', _newvalue] — 0..100, "+5"/"-5" relative. Perl takes a fraction too (33.5); the core has
     * whole steps, so it is rounded.
     */
    public void mixerVolume(Request request) {
        // _newvalue is set if the command comes as key:value; _index is the positional fallback
        String value = request.getParam("_newvalue");
        if (value == null) value = request.getParam("_index");
        value = text(value);
        if (value.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Integer volume = level(value);
        if (volume == null) {
            LOGGER.warn("mixer volume: invalid value '{}' for {}", value, request.getPlayer().id().value());
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        mixer(request, new PlayerCommand.SetVolume(volume, isRelative(value)));
    }

    /**
     * ['mixer', 'bass'|'treble'|'pitch'|'stereoxl', _newvalue] — a value, "+2"/"-2" relative; the core keeps it within
     * the range of the device
     */
    public void mixerControl(Request request) {
        MixerControl control = switch (request.getRequest(1)) {
            case "bass" -> MixerControl.BASS;
            case "treble" -> MixerControl.TREBLE;
            case "pitch" -> MixerControl.PITCH;
            default -> MixerControl.STEREO_XL;
        };
        String value = text(request.getParam("_newvalue"));
        Integer number = level(value);
        if (number == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        mixer(request, new PlayerCommand.SetMixer(control, number, isRelative(value)));
    }

    /** ['mixer', 'muting', _newvalue] — 1 mutes, 0 unmutes, missing or 'toggle' toggles */
    public void mixerMuting(Request request) {
        String value = request.getParam("_newvalue");
        mixer(request, new PlayerCommand.SetMuting("toggle".equals(value) ? null : flag(value)));
    }

    /**
     * ['power', _newvalue, _noplay] — 1 on, 0 off, missing toggles. SqueezePlay is the master of its power state and
     * compares the seq_no of the player status with its own (Perl: $client->sequenceNumber).
     */
    public void power(Request request) {
        execute(request, new PlayerCommand.FromController(new PlayerCommand.SetPower(flag(request.getParam("_newvalue")),
                PerlUtils.isTrue(request.getParams().get("_noplay"))), integer(request.getParam("seq_no")), null, null));
    }

    /** ['sleep', _newvalue] — seconds until power off, 0 cancels */
    public void sleep(Request request) {
        Object value = request.getParams().get("_newvalue");
        if (value == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        double seconds = PerlUtils.toNumber(value);
        execute(request, new PlayerCommand.Sleep(seconds > 0 ? Duration.ofMillis((long) (seconds * 1000)) : Duration.ZERO));
    }

    /**
     * ['playlist', 'index'|'jump', _index, _fadein, _noplay, _seekdata] — a position, "+1"/"-1" relative, missing 0;
     * the new entry fades in over _fadein seconds. TODO Perl: _seekdata is not ported.
     */
    public void playlistJump(Request request) {
        String text = text(request.getParams().get("_index"));
        // Perl: $index =~ /[+-]/ — a sign makes it relative, also in a number of JSON-RPC (-1)
        boolean relative = isRelative(text);
        int index;
        try {
            index = text.isEmpty() ? 0 : Integer.parseInt(text.startsWith("+") ? text.substring(1) : text);
        } catch (NumberFormatException e) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        execute(request, new PlayerCommand.Jump(index, relative, PerlUtils.isTrue(request.getParams().get("_noplay")),
                fadeIn(request)));
    }

    /** ['playlist', 'delete', _index] */
    public void playlistDelete(Request request) {
        Integer index = number(request.getParams().get("_index"));
        if (index == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        execute(request, new PlayerCommand.Delete(index));
    }

    /**
     * ['playlist', 'zap', _index] — without _index the playing entry; the saved playlist is Zapped Songs in the
     * language of the player (Perl: $client->string('ZAPPED_SONGS'))
     */
    public void playlistZap(Request request) {
        Object value = request.getParams().get("_index");
        Integer index = number(value);
        Player player = request.getPlayer();
        if ((value != null && index == null) || player == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        execute(request, new PlayerCommand.Zap(index, translations.text(player.profile(), "ZAPPED_SONGS")));
    }

    /** ['playlist', 'move', _fromindex, _toindex] — _toindex "+n"/"-n" relative to _fromindex (Perl: moveSong) */
    public void playlistMove(Request request) {
        Integer from = number(request.getParams().get("_fromindex"));
        String to = text(request.getParams().get("_toindex"));
        Integer toIndex = number(to);
        if (from == null || toIndex == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        execute(request, new PlayerCommand.Move(from, isRelative(to) ? from + toIndex : toIndex));
    }

    /** ['playlist', 'clear'] */
    public void playlistClear(Request request) {
        execute(request, new PlayerCommand.Clear());
    }

    /** ['playlist', 'shuffle', _newvalue] — 0, 1, 2; missing goes to the next mode */
    public void playlistShuffle(Request request) {
        execute(request, new PlayerCommand.SetShuffle(number(request.getParams().get("_newvalue"))));
    }

    /** ['playlist', 'repeat', _newvalue] — 0, 1, 2; missing goes to the next mode */
    public void playlistRepeat(Request request) {
        execute(request, new PlayerCommand.SetRepeat(number(request.getParams().get("_newvalue"))));
    }

    /**
     * Perl: mixerCommand — seq_no for SqueezePlay (the Radio recognises its own volume change and skips the
     * mute/unmute), controllerSequenceId/Number for the UDAP out-of-band sync, cleared after the command.
     */
    private void mixer(Request request, PlayerCommand command) {
        execute(request, new PlayerCommand.FromController(command, integer(request.getParam("seq_no")),
                request.getParam("controllerSequenceId"), integer(request.getParam("controllerSequenceNumber"))));
    }

    private void execute(Request request, PlayerCommand command) {
        commands.execute(request, command);
        request.setStatus(RequestStatus.DONE);
    }

    /** A Perl number as a flag: missing or empty → null (toggle), else true unless 0 */
    private static Boolean flag(Object value) {
        String text = text(value);
        return text.isEmpty() ? null : PerlUtils.toNumber(text) != 0;
    }

    /** A mixer value as Perl reads a number ("+2", "-2.5", "33.6"), to the whole step; null if it is none */
    private static Integer level(String value) {
        try {
            double number = Double.parseDouble(value.startsWith("+") ? value.substring(1) : value);
            // half away from zero: -2.5 is as far a step as +2.5
            return Double.isFinite(number) ? (int) (Math.signum(number) * Math.round(Math.abs(number))) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isRelative(String value) {
        return value.startsWith("+") || value.startsWith("-");
    }

    private static String text(Object value) {
        return value != null ? value.toString().trim() : "";
    }

    /** A Perl number given as number or string ("+2" too), null if missing or not a number */
    private static Integer number(Object value) {
        if (value instanceof Number n) return n.intValue();
        String text = text(value);
        return integer(text.startsWith("+") ? text.substring(1) : text);
    }

    private static Integer integer(String value) {
        try {
            return value != null ? Integer.valueOf(value.trim()) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
