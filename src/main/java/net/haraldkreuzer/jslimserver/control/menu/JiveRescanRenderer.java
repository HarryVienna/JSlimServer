package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.ScanType;
import net.haraldkreuzer.jslimserver.core.menu.settings.RescanMenu;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static net.haraldkreuzer.jslimserver.control.menu.JiveSupport.map;

/**
 * The Jive menus of the scheduled rescan (Perl: Slim::Plugin::Rescan jiveRescanMenu, jiveRescanTypeMenu): the entries
 * come from the core ({@link RescanMenu}); here how Jive spells them. The entry under Advanced Settings comes with the
 * home menu (JiveHomeRenderer). The commands and prefs in the actions have names of the core (rescansettings,
 * rescantypes, rescanschedule run, rescanTime …): the client only sends back what the menu gives it.
 */
@Component
public class JiveRescanRenderer implements CommandRegistrar {

    /** Perl: the keys of Slim::Music::Import %scanTypes — the value of the pref rescanType */
    private static final Map<ScanType, String> CODES = Map.of(
            ScanType.CHANGES, "1rescan", ScanType.EVERYTHING, "2wipedb",
            ScanType.PLAYLISTS, "3playlist");

    private final RescanMenu rescanMenu;
    private final Translations translations;

    public JiveRescanRenderer(RescanMenu rescanMenu, Translations translations) {
        this.rescanMenu = rescanMenu;
        this.translations = translations;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("rescansettings"), 0, 1, 0, this::menu);
        registry.addDispatch(List.of("rescantypes"), 0, 1, 0, this::typeMenu);
    }

    /** ['rescansettings'] — time, schedule, type, rescan now (or "rescanning" while a scan runs) */
    public void menu(Request request) {
        request.addResult("offset", 0);
        List<RescanMenu.Entry> entries = rescanMenu.entries();
        for (int i = 0; i < entries.size(); i++) request.setResultLoopHash("item_loop", i, item(entries.get(i)));
        request.addResult("count", entries.size());
        request.setStatus(RequestStatus.DONE);
    }

    private Map<String, Object> item(RescanMenu.Entry entry) {
        Map<String, Object> item = new LinkedHashMap<>();
        switch (entry) {
            case RescanMenu.Entry.Time time -> {
                Map<String, Object> input = new LinkedHashMap<>();
                input.put("initialText", String.valueOf(time.time().toSecondOfDay()));
                input.put("title", translations.lookup("RESCAN_TIMER_SET"));
                input.put("_inputStyle", "time");
                input.put("len", 1);
                input.put("help", map("text", translations.lookup("RESCAN_TIMER_DESC")));
                item.put("text", translations.lookup("RESCAN_TIMER_SET"));
                item.put("input", input);
                item.put("actions", map("do", map("player", 0, "cmd", List.of("pref", "rescanTime"),
                        "params", map("value", "__TAGGEDINPUT__", "enabled", 1))));
                item.put("nextWindow", "refresh");
            }
            case RescanMenu.Entry.Scheduled scheduled -> {
                item.put("text", translations.lookup("RESCAN_TIMER_NAME"));
                item.put("checkbox", scheduled.on() ? 1 : 0);
                item.put("actions", map(
                        "on", map("player", 0, "cmd", List.of("pref", "rescanScheduled", 1)),
                        "off", map("player", 0, "cmd", List.of("pref", "rescanScheduled", 0))));
                item.put("nextWindow", "refresh");
            }
            case RescanMenu.Entry.Types _ -> {
                item.put("text", translations.lookup("RESCAN_TIMER_TYPE"));
                item.put("actions", map("go", map("player", 0, "cmd", List.of("rescantypes"))));
            }
            case RescanMenu.Entry.RescanNow now -> {
                if (now.scanning()) {
                    item.put("text", translations.lookup("RESCAN_RESCANNING"));
                } else {
                    item.put("text", translations.lookup("RESCAN_MUSIC_LIBRARY"));
                    item.put("actions", map("do", map("cmd", List.of("rescanschedule", "run"))));
                }
                item.put("nextWindow", "refresh");
            }
        }
        return item;
    }

    /**
     * ['rescantypes'] — the types as radio items. Perl also lists the types plugins add (OnlineLibrary:
     * 4onlinelibrary); the core has none of them.
     */
    public void typeMenu(Request request) {
        request.addResult("offset", 0);
        List<RescanMenu.TypeOption> types = rescanMenu.types();
        for (int i = 0; i < types.size(); i++) {
            RescanMenu.TypeOption option = types.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("text", translations.lookup(option.type().nameToken()));
            item.put("radio", option.chosen() ? 1 : 0);
            item.put("actions", map("do", map("player", 0, "cmd", List.of("pref", "rescanType"),
                    "params", map("value", CODES.get(option.type())))));
            request.setResultLoopHash("item_loop", i, item);
        }
        request.addResult("count", types.size());
        request.setStatus(RequestStatus.DONE);
    }
}
