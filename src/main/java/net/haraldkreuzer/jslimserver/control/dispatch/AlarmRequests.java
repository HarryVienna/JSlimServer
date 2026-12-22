package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings.Alarm;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSoundPreview;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmTexts;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Shuffle;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The LMS forms of the alarms (Perl: Slim::Control::Commands alarmCommand, Slim::Control::Queries alarmsQuery and
 * alarmPlaylistsQuery): the parameters and results; the alarms are the player's core.alarm AlarmSettings, which the
 * AlarmClock plans when they change. An alarm's time is seconds since midnight, or an epoch value for an alarm on
 * one date; its days are 0=Sun … 6=Sat.
 */
@Component
public class AlarmRequests implements CommandRegistrar {

    private static final int SECONDS_OF_A_DAY = 86400;

    private final PlayerSettingsService settings;
    private final AlarmSounds alarmSounds;
    private final AlarmClock alarmClock;

    private final AlarmSoundPreview preview;

    public AlarmRequests(PlayerSettingsService settings, AlarmSounds alarmSounds,
                         AlarmClock alarmClock, AlarmSoundPreview preview) {
        this.settings = settings;
        this.alarmSounds = alarmSounds;
        this.alarmClock = alarmClock;
        this.preview = preview;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("alarm", "_cmd"), 1, 0, 1, this::alarm);
        registry.addDispatch(List.of("alarm", "playlists", "_index", "_quantity"), 0, 1, 1, this::alarmPlaylists);
        registry.addDispatch(List.of("alarms", "_index", "_quantity"), 1, 1, 1, this::alarms);
        registry.addDispatch(List.of("playlist", "preview"), 1, 0, 1, this::preview);
        registry.addDispatch(List.of("jivealarm"), 1, 0, 1, this::jiveAlarmCommand);
        // Perl: Request.pm — notifications (no function)
        registry.addDispatch(List.of("alarm", "sound", "_id"), 1, 0, 0, null);
        registry.addDispatch(List.of("alarm", "end", "_id"), 1, 0, 0, null);
        registry.addDispatch(List.of("alarm", "snooze", "_id"), 1, 0, 0, null);
        registry.addDispatch(List.of("alarm", "snooze_end", "_id"), 1, 0, 0, null);
    }

    /**
     * ['playlist', 'preview'] url:… title:… fadein:… | cmd:stop — Perl: playlistPreviewCommand, the preview of an
     * alarm sound (the action "preview" of the sounds in {@link #alarmPlaylists})
     */
    public void preview(Request request) {
        PlayerId player = request.getPlayer().id();
        if ("stop".equals(request.getParam("cmd"))) {
            preview.stop(player);
        } else {
            // if we're not stopping, we're previewing. first check for correct params
            String url = request.getParam("url");
            if (url == null) {
                request.setStatus(RequestStatus.BAD_DISPATCH);
                return;
            }
            String title = PerlUtils.isTrue(request.getParam("title")) ? request.getParam("title") : "";
            double fadeIn = PerlUtils.toNumber(request.getParams().get("fadein"));
            preview.play(player, url, title, fadeIn > 0 ? fadeIn : null);
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['jivealarm'] snooze:1 | stop:1 | fadein:0/1 — Perl: Jive.pm jiveAlarmCommand: snoozes or stops the sounding
     * alarm; fadein sets whether the alarms fade in (Perl: the client pref alarmfadeseconds)
     */
    public void jiveAlarmCommand(Request request) {
        PlayerId player = request.getPlayer().id();
        if (PerlUtils.isTrue(request.getParam("snooze"))) {
            alarmClock.snooze(player);
        } else if (PerlUtils.isTrue(request.getParam("stop"))) {
            alarmClock.stop(player);
        }
        Object fadeIn = request.getParams().get("fadein");
        if (fadeIn != null) {
            settings.update(AlarmSettings.AREA, player, alarms -> alarms.withFadeIn(PerlUtils.isTrue(fadeIn)));
        }
        request.setStatus(RequestStatus.DONE);
    }

    // =================================================================================================================
    // alarm add|delete|update|enableall|disableall|defaultvolume
    // =================================================================================================================

    /** Perl: Commands.pm alarmCommand */
    public void alarm(Request request) {
        // check this is the correct command.
        if (!request.isCommand(List.of(List.of("alarm")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }

        Player client = request.getPlayer();
        String cmd = request.getParam("_cmd");

        List<String> tags = List.of("id", "dow", "dowAdd", "dowDel", "enabled", "repeat", "time", "volume",
                "shufflemode", "playlisturl", "url", "cmd");

        // legacy support for "bare" alarm cli command (i.e., sending all tagged params)
        Map<String, Object> params = new LinkedHashMap<>();
        String skip;
        if (cmd != null && cmd.contains(":")) {
            String[] split = cmd.split(":", -1);
            params.put(split[0], split.length > 1 ? split[1] : null);
            skip = split[0];
        } else {
            params.put("cmd", cmd);
            skip = "cmd";
        }
        for (String tag : tags) {
            // skip this if we already got it from the _cmd param in the first slot of the command
            if (!tag.equals(skip)) params.put(tag, request.getParams().get(tag));
        }

        String command = params.get("cmd") != null ? params.get("cmd").toString() : null;

        // command needs to be one of 6 different things
        if (request.paramUndefinedOrNotOneOf(command, List.of("add", "delete", "update", "enableall", "disableall",
                "defaultvolume"))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        // required param for 'defaultvolume' is volume
        if (command.equals("defaultvolume") && params.get("volume") == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        // required param for 'add' is time, given as numbers only; client needs to be given; dow properly formatted
        if (command.equals("add") && (params.get("time") == null
                || params.get("time").toString().matches("(?s).*\\D.*") || client == null
                || (params.get("dow") != null && !params.get("dow").toString().matches("^[0-6](?:,[0-6])*$")))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        // required param for 'delete' and 'update' is id, and needs a client
        if ((command.equals("delete") || command.equals("update"))
                && (!PerlUtils.isTrue(params.get("id")) || client == null)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        PlayerId player = client.id();
        switch (command) {
            case "enableall" -> update(player, s -> s.withEnabled(true));
            case "disableall" -> update(player, s -> s.withEnabled(false));
            case "defaultvolume" -> update(player, s -> s.withDefaultVolume(
                    Math.max(0, Math.min(100, (int) PerlUtils.toNumber(params.get("volume"))))));
            case "add" -> {
                Alarm alarm = changed(Alarm.newDaily(Alarm.newId(), LocalTime.MIDNIGHT, Instant.now()),
                        params);
                update(player, s -> s.save(alarm));
                request.addResult("id", alarm.id());
            }
            default -> {
                Optional<Alarm> alarm = alarms(player).alarm(params.get("id").toString());
                if (alarm.isPresent()) {
                    if (command.equals("delete")) {
                        update(player, s -> s.delete(alarm.get().id()));
                    } else {
                        Alarm updated = changed(alarm.get(), params);
                        update(player, s -> s.save(updated));
                    }
                    // we add a result for the benefit of the caller (in this case, most likely the CLI)
                    request.addResult("id", alarm.get().id());
                }
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: alarmCommand add/update — the alarm with the given tags */
    private Alarm changed(Alarm alarm, Map<String, Object> params) {
        Object time = params.get("time");
        if (time != null) {
            long seconds = (long) PerlUtils.toNumber(time);
            if (seconds >= SECONDS_OF_A_DAY) {
                // Perl: time($time) — an epoch value converts the alarm to a calendar alarm
                LocalDateTime at = LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), ZoneId.systemDefault());
                alarm = alarm.withTime(at.toLocalTime()).withDate(Optional.of(at.toLocalDate())).withDays(Set.of());
            } else {
                alarm = alarm.withTime(LocalTime.ofSecondOfDay(seconds));
            }
        }

        // the playlisturl param is supported for backwards compatability but url is preferred
        Object url = params.get("url") != null ? params.get("url") : params.get("playlisturl");
        if (url != null) {
            // special case for sending 0 for url/playlisturl (needed for proper jive support for selecting
            // "Current Playlist"); the title and picture of the sound with the URL are kept with it
            Optional<String> playlist = url.toString().equals("0") ? Optional.empty() : Optional.of(url.toString());
            Optional<AlarmSounds.Sound> sound = playlist.flatMap(alarmSounds::find);
            alarm = sound.isPresent() ? alarm.withSound(sound.get()) : alarm.withUrl(playlist);
        }

        if (params.get("volume") != null) {
            alarm = alarm.withVolume(OptionalInt.of(Math.max(0, Math.min(100,
                    (int) PerlUtils.toNumber(params.get("volume"))))));
        }
        if (params.get("shufflemode") != null) {
            int mode = Math.max(0, Math.min(Shuffle.values().length - 1, (int) PerlUtils.toNumber(params.get("shufflemode"))));
            alarm = alarm.withShuffle(Optional.of(Shuffle.values()[mode]));
        }
        if (params.get("enabled") != null) alarm = alarm.withEnabled(PerlUtils.isTrue(params.get("enabled")));
        if (params.get("repeat") != null) alarm = alarm.withRepeat(PerlUtils.isTrue(params.get("repeat")));

        // handle dow tag, if defined (an alarm on one date has no days)
        if (alarm.date().isEmpty()) {
            Set<DayOfWeek> days = alarm.days().isEmpty() ? EnumSet.noneOf(DayOfWeek.class) : EnumSet.copyOf(alarm.days());
            if (params.get("dow") != null) {
                String dow = params.get("dow").toString();
                for (int day = 0; day <= 6; day++) {
                    if (dow.contains(String.valueOf(day))) days.add(dayOfWeek(day));
                    else days.remove(dayOfWeek(day));
                }
            }
            // a dowAdd and dowDel param add or delete individual days; they take precendence over dow
            if (params.get("dowAdd") != null) days.add(dayOfWeek((int) PerlUtils.toNumber(params.get("dowAdd"))));
            if (params.get("dowDel") != null) days.remove(dayOfWeek((int) PerlUtils.toNumber(params.get("dowDel"))));
            alarm = alarm.withDays(days);
        }
        return alarm;
    }

    // =================================================================================================================
    // alarms <index> <quantity> [filter:all|defined|enabled] [dow:…]
    // =================================================================================================================

    /** Perl: Queries.pm alarmsQuery */
    public void alarms(Request request) {
        // check this is the correct query.
        if (request.isNotQuery(List.of(List.of("alarms")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }

        Player client = request.getPlayer();
        Object index = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");
        String filter = request.getParam("filter");
        Object alarmDOW = request.getParams().get("dow");

        // being nice: we'll still be accepting 'defined' though this doesn't make sense any longer
        if (request.paramNotOneOfIfDefined(filter, List.of("all", "defined", "enabled"))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        PlayerId player = client.id();
        AlarmSettings settings = alarms(player);
        // Perl: the client pref alarmfadeseconds, "Boolean only, despite the name"
        request.addResult("fade", settings.fadeIn() ? 1 : 0);

        String wanted = filter != null ? filter : "enabled";
        List<Alarm> alarms = settings.daily().stream().filter(a -> alarmDOW != null
                // Perl: $_->day() == $alarmDOW — day() without a day number is the flag of day 0 (Sunday)
                ? (a.days().contains(DayOfWeek.SUNDAY) ? 1 : 0) == PerlUtils.toNumber(alarmDOW)
                : wanted.equals("all") || (wanted.equals("enabled") && a.enabled())).toList();

        int count = alarms.size();
        request.addResult("count", count);

        Request.Normalized n = request.normalize(index, quantity, count);
        if (n.valid()) {
            String loopname = "alarms_loop";
            int cnt = 0;
            for (Alarm alarm : alarms.subList(n.startIndex(), n.end() + 1)) {
                request.addResultLoop(loopname, cnt, "id", alarm.id());
                request.addResultLoop(loopname, cnt, "dow", dow(alarm));
                request.addResultLoop(loopname, cnt, "enabled", alarm.enabled() ? 1 : 0);
                request.addResultLoop(loopname, cnt, "repeat", alarm.repeat() ? 1 : 0);
                request.addResultLoop(loopname, cnt, "shufflemode", alarm.shuffle().orElse(Shuffle.OFF).ordinal());
                request.addResultLoop(loopname, cnt, "time", AlarmTexts.time(alarm));
                request.addResultLoop(loopname, cnt, "volume", volume(alarm, settings));
                request.addResultLoop(loopname, cnt, "url", alarm.playlist().orElse("CURRENT_PLAYLIST"));
                cnt++;
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    // =================================================================================================================
    // alarm playlists <index> <quantity> [menu:1] [id:…]
    // =================================================================================================================

    /** Perl: Queries.pm alarmPlaylistsQuery */
    public void alarmPlaylists(Request request) {
        // check this is the correct query.
        if (request.isNotQuery(List.of(List.of("alarm"), List.of("playlists")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }

        Player client = request.getPlayer();
        Object index = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");
        boolean menuMode = PerlUtils.isTrue(request.getParam("menu"));
        Object id = request.getParams().get("id");

        List<AlarmSounds.Kind> playlists = alarmSounds.all();
        Optional<Alarm> alarm = PerlUtils.isTrue(id) && client != null
                ? alarms(client.id()).alarm(id.toString()) : Optional.empty();
        // Perl: $alarm ? $alarm->playlist() : '' — undef for an alarm that plays the current playlist
        String currentSetting = alarm.isPresent() ? alarm.get().playlist().orElse(null) : "";

        String loopname = "item_loop";
        int cnt = 0;

        Object start;
        int end;
        if (menuMode) {
            // Perl: (1, 0, scalar @$playlists) — one past the end, @$playlists[$start..$end] gives an undef type
            start = 0;
            end = playlists.size();
        } else {
            // Perl: $valid is not checked — an invalid range (0, 0) still loops @$playlists[0..0]
            Request.Normalized n = request.normalize(index, quantity, playlists.size());
            start = n.start();
            end = n.end();
        }

        for (int t = (int) PerlUtils.toNumber(start); t <= end; t++) {
            if (t >= playlists.size()) continue;
            AlarmSounds.Kind type = playlists.get(t);
            List<Map<String, Object>> choices = new ArrayList<>();

            for (AlarmSounds.Sound choice : type.sounds()) {
                if (menuMode) {
                    String url = choice.url().orElse(null);
                    boolean radio = (PerlUtils.isTrue(currentSetting) && currentSetting.equals(url))
                            || (url == null && currentSetting == null);

                    Map<String, Object> doParams = new LinkedHashMap<>();
                    doParams.put("id", id);
                    doParams.put("playlisturl", PerlUtils.isTrue(url) ? url : 0); // send 0 for "current playlist"
                    Map<String, Object> actions = new LinkedHashMap<>();
                    actions.put("do", new LinkedHashMap<>(Map.of("cmd", List.of("alarm", "update"), "params", doParams)));
                    if (PerlUtils.isTrue(url)) {
                        Map<String, Object> previewParams = new LinkedHashMap<>();
                        previewParams.put("url", url);
                        previewParams.put("title", choice.title());
                        Map<String, Object> preview = new LinkedHashMap<>();
                        preview.put("title", choice.title());
                        preview.put("cmd", List.of("playlist", "preview"));
                        preview.put("params", previewParams);
                        actions.put("preview", preview);
                    } else {
                        actions.put("preview", new LinkedHashMap<>(Map.of("cmd", List.of("play"))));
                    }

                    Map<String, Object> subitem = new LinkedHashMap<>();
                    subitem.put("text", choice.title());
                    subitem.put("radio", radio ? 1 : 0);
                    subitem.put("nextWindow", type.singleItem() ? "refresh" : "refreshOrigin");
                    subitem.put("actions", actions);
                    choices.add(subitem);
                } else {
                    request.addResultLoop(loopname, cnt, "category", type.name());
                    request.addResultLoop(loopname, cnt, "title", choice.title());
                    request.addResultLoop(loopname, cnt, "url", choice.url().orElse(null));
                    request.addResultLoop(loopname, cnt, "singleton", type.singleItem() ? "1" : "0");
                    cnt++;
                }
            }

            if (!choices.isEmpty()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("text", type.name());
                item.put("offset", 0);
                item.put("count", choices.size());
                item.put("item_loop", choices);
                request.setResultLoopHash(loopname, cnt, item);
                cnt++;
            }
        }

        request.addResult("offset", start);
        request.addResult("count", cnt);
        request.addResult("window", new LinkedHashMap<>(Map.of("textareaToken", "SLIMBROWSER_ALARM_SOUND_HELP")));
        request.setStatus(RequestStatus.DONE);
    }

    // =================================================================================================================
    // The LMS form of an alarm (also for the Jive menus and status)
    // =================================================================================================================

    /** The alarms of the player */
    public AlarmSettings alarms(PlayerId player) {
        return settings.get(AlarmSettings.AREA, player);
    }

    private void update(PlayerId player, UnaryOperator<AlarmSettings> change) {
        settings.update(AlarmSettings.AREA, player, change);
    }

    /** Perl: volume — the alarm's own, else the default volume */
    public static int volume(Alarm alarm, AlarmSettings settings) {
        return alarm.volume().orElse(settings.defaultVolume());
    }

    /** Perl: day($n) for 0..6 — the days as "1,2,3" */
    public static String dow(Alarm alarm) {
        List<String> dow = new ArrayList<>();
        for (int day = 0; day <= 6; day++) {
            if (alarm.days().contains(dayOfWeek(day))) dow.add(String.valueOf(day));
        }
        return String.join(",", dow);
    }

    /** Perl: 0=Sun 6=Sat */
    public static DayOfWeek dayOfWeek(int perlDay) {
        return perlDay == 0 ? DayOfWeek.SUNDAY : DayOfWeek.of(perlDay);
    }

    /** The day as Perl numbers it: 0=Sun 6=Sat */
    public static int perlDay(DayOfWeek day) {
        return day.getValue() % 7;
    }
}
