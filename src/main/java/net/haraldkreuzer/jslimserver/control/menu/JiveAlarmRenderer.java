package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmTexts;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.alarm.ControllerAlarmMenu;
import net.haraldkreuzer.jslimserver.core.menu.alarm.ControllerAlarmMenu.Entry;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Shuffle;
import net.haraldkreuzer.jslimserver.control.dispatch.AlarmRequests;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The alarm clock menus as Jive asks for them (Perl: Slim::Control::Jive alarmSettingsQuery, alarmUpdateMenu,
 * alarmUpdateDays, jiveAlarmVolumeSlider): the entries and their values come from the core
 * ({@link ControllerAlarmMenu}); here how Jive spells them and the LMS command each one sends back (alarm …).
 */
@Component
public class JiveAlarmRenderer implements CommandRegistrar {

    private final ControllerAlarmMenu alarmMenu;
    private final Translations translations;
    private final MenuTexts menuTexts;

    public JiveAlarmRenderer(ControllerAlarmMenu alarmMenu, Translations translations, MenuTexts menuTexts) {
        this.menuTexts = menuTexts;
        this.translations = translations;
        this.alarmMenu = alarmMenu;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("alarmsettings", "_index", "_quantity"), 1, 1, 1, this::alarmSettingsQuery);
        registry.addDispatch(List.of("jiveupdatealarm", "_index", "_quantity"), 1, 1, 1, this::alarmUpdateMenu);
        registry.addDispatch(List.of("jiveupdatealarmdays", "_index", "_quantity"), 1, 1, 1, this::alarmUpdateDays);
        registry.addDispatch(List.of("jivealarmvolume"), 1, 0, 1, this::jiveAlarmVolumeSlider);
    }

    /** Perl: alarmSettingsQuery — Settings > Alarm Clock */
    public void alarmSettingsQuery(Request request) {
        Player player = player(request);
        if (player == null) return;
        List<Map<String, Object>> menu = new ArrayList<>();
        for (Entry entry : alarmMenu.top(player)) {
            menu.add(switch (entry) {
                case Entry.AllAlarms a -> map("text", translations.text("ALARM_ALL_ALARMS"),
                        "choiceStrings", List.of(ucfirst(translations.text("OFF")), ucfirst(translations.text("ON"))),
                        "selectedIndex", a.enabled() ? 2L : 1L, // 1 is added to make it count like Lua
                        "actions", map("do", map("choices", List.of(
                                map("player", 0, "cmd", List.of("alarm", "disableall")),
                                map("player", 0, "cmd", List.of("alarm", "enableall"))))));
                case Entry.Alarm a -> map("text", menuTexts.render(a.title(), TextForm.of(player.profile())),
                        "actions", map("go", map("cmd", List.of("jiveupdatealarm"),
                                "params", map("id", a.alarm().id(),
                                        "enabled", a.alarm().enabled() ? 1 : 0,
                                        "days", AlarmRequests.dow(a.alarm()),
                                        "time", AlarmTexts.time(a.alarm()),
                                        // don't pass an undef to jive
                                        "playlist", a.alarm().playlist().isPresent() ? a.alarm().playlist().get() : 0),
                                "player", 0)));
                case Entry.AddAlarm a -> map("text", translations.text("ALARM_ADD"),
                        "input", map("initialText", 25200, // default is 7:00
                                "title", translations.text("ALARM_ADD"), "_inputStyle", "time", "len", 1,
                                "help", map("text", translations.text("JIVE_ALARMSET_HELP"))),
                        "actions", map("do", map("player", 0, "cmd", List.of("alarm", "add"),
                                "params", map("time", "__TAGGEDINPUT__", "enabled", 1))),
                        "nextWindow", "refresh");
                // Perl: alarmVolumeSettings
                case Entry.Volume v -> map("text", translations.text("ALARM_VOLUME"),
                        "actions", map("go", map("player", 0, "cmd", List.of("jivealarmvolume"))));
                case Entry.FadeIn f -> map("text", translations.text("ALARM_FADE"), "checkbox", f.on() ? 1 : 0,
                        "actions", map(
                                "on", map("player", 0, "cmd", List.of("jivealarm"), "params", map("fadein", 1)),
                                "off", map("player", 0, "cmd", List.of("jivealarm"), "params", map("fadein", 0))));
            });
        }
        JiveSupport.sliceAndShip(request, menu);
    }

    /** Perl: alarmUpdateMenu — the menu of one alarm (jiveupdatealarm id:… enabled:… days:… time:… playlist:…) */
    public void alarmUpdateMenu(Request request) {
        Player player = player(request);
        Object id = request.getParams().get("id");
        AlarmSettings.Alarm alarm = player != null
                ? alarmMenu.alarm(player, String.valueOf(id)).orElse(null) : null;
        if (alarm == null) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        List<Map<String, Object>> menu = new ArrayList<>();
        menu.add(map("text", translations.text("ALARM_ALARM_ENABLED"), "checkbox", alarm.enabled() ? 1 : 0,
                "onClick", "refreshOrigin", "actions", map(
                        "on", map("player", 0, "cmd", List.of("alarm", "update"), "params", map("id", id, "enabled", 1)),
                        "off", map("player", 0, "cmd", List.of("alarm", "update"), "params", map("id", id, "enabled", 0)))));
        menu.add(map("text", translations.text("ALARM_SET_TIME"),
                // the time the controller sent (Perl: "this will need to be formatted correctly")
                "input", map("initialText", request.getParams().get("time"), "title", translations.text("ALARM_SET_TIME"),
                        "_inputStyle", "time", "len", 1, "help", map("text", translations.text("JIVE_ALARMSET_HELP"))),
                "actions", map("do", map("player", 0, "cmd", List.of("alarm", "update"),
                        "params", map("id", id, "time", "__TAGGEDINPUT__"))),
                "nextWindow", "parent"));
        menu.add(map("text", translations.text("ALARM_SET_DAYS"), "actions", map("go", map("player", 0,
                "cmd", List.of("jiveupdatealarmdays"), "params", map("id", id)))));
        menu.add(map("text", translations.text("ALARM_SELECT_PLAYLIST"), "actions", map("go", map("player", 0,
                "cmd", List.of("alarm", "playlists"), "params", map("id", id, "menu", 1)))));

        List<Map<String, Object>> shuffleModeMenu = new ArrayList<>();
        String[] shuffleStrings = {"SHUFFLE_OFF", "SHUFFLE_ON_SONGS", "SHUFFLE_ON_ALBUMS"};
        // Perl's shufflemode 0..2, as alarm update reads it (AlarmRequests)
        int shuffleMode = alarm.shuffle().orElse(Shuffle.OFF).ordinal();
        for (int mode = 0; mode <= 2; mode++) {
            shuffleModeMenu.add(map("text", translations.text(shuffleStrings[mode]),
                    "radio", shuffleMode == mode ? 1 : 0, "onClick", "refreshOrigin",
                    "actions", map("do", map("player", 0, "cmd", List.of("alarm", "update"),
                            "params", map("id", id, "shufflemode", mode))),
                    "nextWindow", "refresh"));
        }
        menu.add(map("text", translations.text("SHUFFLE"), "count", shuffleModeMenu.size(), "offset", 0,
                "item_loop", shuffleModeMenu));

        menu.add(map("text", translations.text("ALARM_ALARM_REPEAT"), "radio", alarm.repeat() ? 1 : 0,
                "onClick", "refreshOrigin", "actions", map("do", map("player", 0, "cmd", List.of("alarm", "update"),
                        "params", map("id", id, "repeat", 1)))));
        menu.add(map("text", translations.text("ALARM_ALARM_ONETIME"), "radio", alarm.repeat() ? 0 : 1,
                "onClick", "refreshOrigin", "actions", map("do", map("player", 0, "cmd", List.of("alarm", "update"),
                        "params", map("id", id, "repeat", 0)))));

        List<Map<String, Object>> deleteMenu = List.of(
                map("text", translations.text("CANCEL"),
                        "actions", map("go", map("player", 0, "cmd", List.of("jiveblankcommand"))),
                        "nextWindow", "parent"),
                map("text", translations.text("ALARM_DELETE"),
                        "actions", map("go", map("player", 0, "cmd", List.of("alarm", "delete"),
                                "params", map("id", id))),
                        "nextWindow", "grandparent"));
        menu.add(map("text", translations.text("ALARM_DELETE"), "count", deleteMenu.size(), "offset", 0,
                "item_loop", deleteMenu));

        JiveSupport.sliceAndShip(request, menu);
    }

    /** Perl: alarmUpdateDays — the days of one alarm as checkboxes (jiveupdatealarmdays id:…) */
    public void alarmUpdateDays(Request request) {
        Player player = player(request);
        Object id = request.getParams().get("id");
        List<ControllerAlarmMenu.Day> days = player != null
                ? alarmMenu.days(player, String.valueOf(id)).orElse(null) : null;
        if (days == null) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        List<Map<String, Object>> daysMenu = new ArrayList<>();
        for (ControllerAlarmMenu.Day day : days) {
            // Perl: "ALARM_DAY$day" uses $day as a string, so it is output as "0" .. "6"
            String perlDay = String.valueOf(AlarmRequests.perlDay(day.day()));
            daysMenu.add(map("text", translations.text("ALARM_DAY" + perlDay), "checkbox", day.on() ? 1 : 0,
                    "onClick", "refreshGrandparent", "actions", map(
                            "on", map("player", 0, "cmd", List.of("alarm", "update"),
                                    "params", map("id", id, "dowAdd", perlDay)),
                            "off", map("player", 0, "cmd", List.of("alarm", "update"),
                                    "params", map("id", id, "dowDel", perlDay)))));
        }
        JiveSupport.sliceAndShip(request, daysMenu);
    }

    /** Perl: jiveAlarmVolumeSlider — the slider of the default alarm volume */
    public void jiveAlarmVolumeSlider(Request request) {
        Player player = player(request);
        if (player == null) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        // Perl: prefs read from the prefs file are strings ("50"); without a volume the number 50
        int volume = alarmMenu.volume(player);
        Object initial = alarmMenu.hasDefaultVolume(player) ? String.valueOf(volume) : volume;
        Map<String, Object> slider = map("slider", 1, "min", 1, "max", 100, "sliderIcons", "volume",
                "initial", initial, "actions", map("do", map("player", 0, "cmd", List.of("alarm", "defaultvolume"),
                        "params", map("valtag", "volume"))));
        request.addResult("offset", 0);
        request.addResult("count", 1);
        request.addResult("item_loop", List.of(slider));
        request.setStatus(RequestStatus.DONE);
    }

    private static Player player(Request request) {
        return request.getPlayer();
    }

    /** Perl: ucfirst */
    private static String ucfirst(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
