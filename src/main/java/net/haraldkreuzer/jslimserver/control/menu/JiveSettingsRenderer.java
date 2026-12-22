package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingControl;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.JiveAlbumSort;
import net.haraldkreuzer.jslimserver.core.menu.settings.SleepMenu;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestCommands;
import net.haraldkreuzer.jslimserver.control.settings.ServerPrefTable;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The settings of a player as Jive asks for them (Perl: Slim::Control::Jive crossfadeSettingsQuery,
 * replaygainSettingsQuery, stereoXLQuery, lineOutQuery, fixedVolumeSettingsQuery, toneSettingsQuery, playerTextMenu,
 * playerBrightnessMenu, repeatSettings, shuffleSettings): what a setting offers, which option is in effect and the
 * value come from the core ({@link PlayerSettingsMenu}); here only how Jive spells it — radio and checkbox items, the
 * slider, and the LMS command each choice sends back (playerpref, playlist repeat …), which the protocol fixes.
 * Also the sleep menu (sleepSettingsQuery, endOfTrackSleepCommand; core.menu.settings.SleepMenu) and the album order
 * of the menus (albumSortSettingsMenu, jiveSetAlbumSort; LibrarySettings).
 */
@Component
public class JiveSettingsRenderer implements CommandRegistrar {

    private final PlayerSettingsMenu settingsMenu;
    private final Translations translations;
    private final MenuTexts menuTexts;
    private final SettingsStore settings;
    private final RequestCommands commands;
    private final MenuFeeds menuFeeds;

    public JiveSettingsRenderer(PlayerSettingsMenu settingsMenu, Translations translations, MenuTexts menuTexts,
                                SettingsStore settings, RequestCommands commands, MenuFeeds menuFeeds) {
        this.settings = settings;
        this.commands = commands;
        this.menuTexts = menuTexts;
        this.translations = translations;
        this.settingsMenu = settingsMenu;
        this.menuFeeds = menuFeeds;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("crossfadesettings", "_index", "_quantity"), 1, 1, 1, this::crossfadeSettingsQuery);
        registry.addDispatch(List.of("jivealbumsortsettings"), 1, 0, 1, this::albumSortSettingsMenu);
        registry.addDispatch(List.of("jiveendoftracksleep", "_index", "_quantity"), 1, 1, 1, this::endOfTrackSleepCommand);
        registry.addDispatch(List.of("jivesetalbumsort"), 1, 0, 1, this::jiveSetAlbumSort);
        registry.addDispatch(List.of("replaygainsettings", "_index", "_quantity"), 1, 1, 1, this::replaygainSettingsQuery);
        registry.addDispatch(List.of("jivestereoxl", "_index", "_quantity"), 1, 1, 1, this::stereoXlQuery);
        registry.addDispatch(List.of("jivelineout", "_index", "_quantity"), 1, 1, 1, this::lineOutQuery);
        registry.addDispatch(List.of("jiveplayerbrightnesssettings", "_index", "_quantity"), 1, 1, 0, this::playerBrightnessMenu);
        registry.addDispatch(List.of("jiveplayertextsettings", "_whatFont", "_index", "_quantity"), 1, 1, 0, this::playerTextMenu);
        registry.addDispatch(List.of("jivefixedvolumesettings", "_index", "_quantity"), 1, 1, 1, this::fixedVolumeSettingsQuery);
        registry.addDispatch(List.of("jivetonesettings", "_index", "_quantity"), 1, 1, 1, this::toneSettingsQuery);
        registry.addDispatch(List.of("sleepsettings", "_index", "_quantity"), 1, 1, 1, this::sleepSettingsQuery);
        // Perl: addDispatch([<plugin>, 'settings'], [1, 1, 0, \&jiveSettingsMenu]) — the choice of a player setting
        if (menuFeeds != null) {
            for (MenuFeed feed : menuFeeds.in(MenuFeed.Node.PLAYER_SETTINGS)) {
                registry.addDispatch(List.of(feed.tag(), "settings"), 1, 1, 0,
                        request -> pluginSetting(feed, request));
            }
        }
    }

    // =================================================================================================================
    // the dialogs
    // =================================================================================================================

    /** Perl: crossfadeSettingsQuery, transitionHash — the pref value as string */
    public void crossfadeSettingsQuery(Request request) {
        radios(request, PlayerSetting.TRANSITION, "transitionType", true);
    }

    /** Perl: replaygainSettingsQuery, replayGainHash — the pref value as string */
    public void replaygainSettingsQuery(Request request) {
        radios(request, PlayerSetting.REPLAY_GAIN, "replayGainMode", true);
    }

    /** Perl: stereoXLQuery — off, low, medium, high */
    public void stereoXlQuery(Request request) {
        radios(request, PlayerSetting.STEREO_XL, "stereoxl", false);
    }

    /** Perl: lineOutQuery — headphone, sub out, always on, always off */
    public void lineOutQuery(Request request) {
        radios(request, PlayerSetting.ANALOG_OUT, "analogOutMode", false);
    }

    /** Perl: fixedVolumeSettingsQuery — a checkbox "fixed at 100 %": the digital volume control off */
    public void fixedVolumeSettingsQuery(Request request) {
        boolean on = settingsMenu.control(request.getPlayer(), PlayerSetting.FIXED_VOLUME)
                instanceof SettingControl.Switch s && s.on();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("text", translations.lookup("FIXED_VOLUME_100"));
        item.put("checkbox", on ? 1 : 0);
        item.put("actions", map(
                "on", map("player", 0, "cmd", List.of("playerpref", "digitalVolumeControl", 0)),
                "off", map("player", 0, "cmd", List.of("playerpref", "digitalVolumeControl", 1))));
        JiveSupport.sliceAndShip(request, new ArrayList<>(List.of(item)));
    }

    /**
     * Perl: toneSettingsQuery — a slider for bass or treble (cmd:bass|treble). Perl gives the Boom's range −23…23
     * whatever the player; adjust 24 because "slider currently doesn't like a slider starting at or below 0".
     */
    public void toneSettingsQuery(Request request) {
        String tone = request.getParam("cmd");
        PlayerSetting setting = switch (tone) {
            case "bass" -> PlayerSetting.BASS;
            case "treble" -> PlayerSetting.TREBLE;
            case null, default -> null;
        };
        if (setting == null) {
            // Perl: $client->$tone() dies, and execute makes that a bad dispatch
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        Map<String, Object> slider = new LinkedHashMap<>();
        slider.put("slider", 1);
        slider.put("min", -23);
        slider.put("max", 23);
        slider.put("adjust", 24);
        slider.put("initial", value(request, setting));
        slider.put("actions", map("do", map("player", 0, "cmd", List.of("playerpref", tone),
                "params", map("valtag", "value"))));
        JiveSupport.sliceAndShip(request, new ArrayList<>(List.of(slider)));
    }

    /**
     * Perl: playerTextMenu — [jiveplayertextsettings activeFont|idleFont]: the font sizes as radio buttons, the
     * choice is the position in the list (activeFont_curr / idleFont_curr)
     */
    public void playerTextMenu(Request request) {
        String whatFont = request.getParam("_whatFont");
        PlayerSetting setting = "idleFont".equals(whatFont) ? PlayerSetting.TEXT_SIZE_OFF : PlayerSetting.TEXT_SIZE;
        SettingControl.Choice choice = choice(request, setting);
        List<Map<String, Object>> menu = new ArrayList<>();
        for (int i = 0; i < choice.options().size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("text", menuTexts.render(choice.options().get(i).text(), request.textForm()));
            item.put("radio", i == choice.chosen() ? 1 : 0);
            item.put("actions", map("do", map("cmd", List.of("playerpref", whatFont + "_curr", i), "player", 0)));
            menu.add(item);
        }
        JiveSupport.sliceAndShip(request, menu);
    }

    /** A brightness of the display: its title, the pref its radio buttons set, the setting */
    private record Brightness(String token, String pref, PlayerSetting setting) {
    }

    private static final List<Brightness> BRIGHTNESSES = List.of(
            new Brightness("SETUP_POWERONBRIGHTNESS_ABBR", "powerOnBrightness", PlayerSetting.BRIGHTNESS_POWER_ON),
            new Brightness("SETUP_POWEROFFBRIGHTNESS_ABBR", "powerOffBrightness", PlayerSetting.BRIGHTNESS_POWER_OFF),
            new Brightness("SETUP_IDLEBRIGHTNESS_ABBR", "idleBrightness", PlayerSetting.BRIGHTNESS_IDLE));

    /**
     * Perl: playerBrightnessMenu — while on, while off, idle: a radio button for each level of the display, the
     * brightest first; with the light sensor (Boom) its two sliders
     */
    public void playerBrightnessMenu(Request request) {
        Player player = request.getPlayer();
        List<Map<String, Object>> menu = new ArrayList<>();
        for (Brightness brightness : BRIGHTNESSES) {
            SettingControl.Choice choice = choice(request, brightness.setting());
            List<Map<String, Object>> radios = new ArrayList<>();
            for (int i = 0; i < choice.options().size(); i++) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("text", menuTexts.render(choice.options().get(i).text(), request.textForm()));
                item.put("radio", i == choice.chosen() ? 1 : 0);
                // Perl: the levels are the keys of a hash — strings
                item.put("actions", map("do", map("cmd", List.of("playerpref", brightness.pref(),
                        choice.options().get(i).value()), "player", 0)));
                radios.add(item);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("text", translations.lookup(brightness.token()));
            item.put("count", radios.size());
            item.put("offset", 0);
            item.put("item_loop", radios);
            menu.add(item);
        }
        if (settingsMenu.has(player, PlayerSetting.MIN_AUTO_BRIGHTNESS)) {
            menu.add(brightnessSlider(request, PlayerSetting.MIN_AUTO_BRIGHTNESS, "minAutoBrightness"));
            menu.add(brightnessSlider(request, PlayerSetting.AUTO_BRIGHTNESS_SENSITIVITY, "sensAutoBrightness"));
        }
        JiveSupport.sliceAndShip(request, menu);
    }

    /**
     * Perl: AudioScrobbler::Plugin::jiveSettingsMenu — {@code <tag> settings}: the options of a plugin's setting for
     * the player as radio items, the one in effect marked; each chooses with the plugin's command
     * {@code <plugin> <action> key:value} (Perl: audioscrobbler account user:…). Unlike Perl, no options where the
     * plugin has none for the player (Perl: always "Scrobbling disabled")
     */
    public void pluginSetting(MenuFeed feed, Request request) {
        Player player = request.getPlayer();
        List<HomeEntry.Option> options = settingsMenu.pluginSettings(new MenuContext(player, true)).stream()
                .filter(setting -> setting.feed().tag().equals(feed.tag())).findFirst()
                .map(setting -> setting.choice().options()).orElse(List.of());
        request.addResult("count", options.size());
        request.addResult("offset", 0);
        for (int i = 0; i < options.size(); i++) {
            HomeEntry.Option option = options.get(i);
            request.addResultLoop("item_loop", i, "text", menuTexts.render(option.title(), request.textForm()));
            request.addResultLoop("item_loop", i, "radio", option.chosen() ? 1 : 0);
            request.addResultLoop("item_loop", i, "actions", map("do", map("player", 0,
                    "cmd", List.of(option.plugin(), option.action()), "params", params(option.params()))));
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** The parameters of an action as the key:value of its command, by the names of the record's components */
    private static Map<String, Object> params(Record params) {
        Map<String, Object> terms = new LinkedHashMap<>();
        for (var component : params.getClass().getRecordComponents()) {
            try {
                Object value = component.getAccessor().invoke(params);
                if (value instanceof Optional<?> optional) value = optional.orElse(null);
                if (value != null) terms.put(component.getName(), String.valueOf(value));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("parameter " + component.getName() + " of " + params, e);
            }
        }
        return terms;
    }

    /** Perl: minAutoBrightness / sensAutoBrightness — a slider of the light sensor's mode */
    private Map<String, Object> brightnessSlider(Request request, PlayerSetting setting, String pref) {
        SettingControl.Range range = (SettingControl.Range) settingsMenu.control(request.getPlayer(), setting);
        Map<String, Object> slider = new LinkedHashMap<>();
        slider.put("slider", 1);
        slider.put("min", range.min());
        slider.put("max", range.max());
        slider.put("initial", range.value());
        slider.put("actions", map("do", map("player", 0, "cmd", List.of("playerpref", pref),
                "params", map("valtag", "value"))));
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("text", menuTexts.render(setting.title(), request.textForm()));
        item.put("count", 1);
        item.put("offset", 0);
        item.put("item_loop", new ArrayList<>(List.of(slider)));
        return item;
    }

    // =================================================================================================================
    // the entries of the main menu
    // =================================================================================================================

    /** Perl: repeatSettings — a choice item of the settings: off, song, playlist */
    public Map<String, Object> repeat(Player player) {
        return choiceItem(player, PlayerSetting.REPEAT, "settingsRepeat", 20, List.of("OFF", "SONG", "PLAYLIST_SHORT"),
                "repeat");
    }

    /** Perl: shuffleSettings — a choice item of the settings: off, song, album */
    public Map<String, Object> shuffle(Player player) {
        return choiceItem(player, PlayerSetting.SHUFFLE, "settingsShuffle", 10, List.of("OFF", "SONG", "ALBUM"),
                "shuffle");
    }

    /** Perl: the choice items of repeat and shuffle — Jive names the choices with its own short strings */
    private Map<String, Object> choiceItem(Player player, PlayerSetting setting, String id, int weight,
                                           List<String> choiceTokens, String playlistCmd) {
        int chosen = player != null && settingsMenu.control(player, setting) instanceof SettingControl.Choice c
                ? c.chosen() : 0;
        List<String> translated = new ArrayList<>();
        List<Map<String, Object>> choiceActions = new ArrayList<>();
        for (int i = 0; i < choiceTokens.size(); i++) {
            translated.add(ucfirst(translations.lookup(choiceTokens.get(i))));
            // Perl: cmd => ['playlist', 'repeat', "$i"] — the index as string
            choiceActions.add(map("player", 0, "cmd", List.of("playlist", playlistCmd, String.valueOf(i))));
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("text", menuTexts.render(setting.title(),
                TextForm.of(player != null ? player.profile() : null)));
        item.put("id", id);
        item.put("node", "settings");
        item.put("weight", weight);
        item.put("choiceStrings", translated);
        item.put("selectedIndex", chosen + 1); // Perl: 1 is added to make it count like Lua
        item.put("actions", map("do", map("choices", choiceActions)));
        return item;
    }

    // =================================================================================================================
    // helpers
    // =================================================================================================================

    /** A radio button per option, the one in effect on; asString: Perl sends the value as string */
    private void radios(Request request, PlayerSetting setting, String pref, boolean asString) {
        SettingControl.Choice choice = choice(request, setting);
        List<Map<String, Object>> menu = new ArrayList<>();
        for (int i = 0; i < choice.options().size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("text", menuTexts.render(choice.options().get(i).text(), request.textForm()));
            item.put("radio", i == choice.chosen() ? 1 : 0);
            item.put("actions", map("do", map("player", 0,
                    "cmd", List.of("playerpref", pref, asString ? String.valueOf(i) : i))));
            menu.add(item);
        }
        JiveSupport.sliceAndShip(request, menu);
    }

    private SettingControl.Choice choice(Request request, PlayerSetting setting) {
        return (SettingControl.Choice) settingsMenu.control(request.getPlayer(), setting);
    }

    // =================================================================================================================
    // sleep and the album order of the menus
    // =================================================================================================================

    /** Perl: Jive.pm sleepSettingsQuery — the entries of the core's sleep menu */
    public void sleepSettingsQuery(Request request) {
        List<Map<String, Object>> menu = new ArrayList<>();
        for (SleepMenu.Entry entry : SleepMenu.of(request.getPlayer())) {
            menu.add(switch (entry) {
                case SleepMenu.Entry.SleepingIn in ->
                        map("text", translations.lookup("SLEEPING_IN_X_MINUTES", in.minutes()), "style", "itemNoAction");
                case SleepMenu.Entry.SleepFor sleep -> sleepInXHash(sleep.minutes());
                case SleepMenu.Entry.EndOfSong _ -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("text", translations.lookup("SLEEP_AT_END_OF_SONG"));
                    item.put("actions", map("go", map("player", 0, "cmd", List.of("jiveendoftracksleep"))));
                    item.put("nextWindow", "refresh");
                    item.put("setSelectedIndex", 1);
                    yield item;
                }
            });
        }
        JiveSupport.sliceAndShip(request, menu);
    }

    /** Perl: Jive.pm sleepInXHash — 0 cancels */
    private Map<String, Object> sleepInXHash(int sleepTime) {
        String text = sleepTime == 0 ? translations.lookup("SLEEP_CANCEL") : translations.lookup("X_MINUTES", sleepTime);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("text", text);
        item.put("actions", map("go", map("player", 0, "cmd", List.of("sleep", sleepTime * 60))));
        item.put("nextWindow", "refresh");
        item.put("setSelectedIndex", "1");
        return item;
    }

    /** Perl: $client->isPlaying */
    private static boolean playing(Player client) {
        return client.playback().map(Playback::isPlaying).orElse(false);
    }

    /**
     * Perl: Jive.pm endOfTrackSleepCommand — the core sleeps for what is left of the song; Perl runs it as
     * $client->execute(['sleep', $remaining]), so the subscribers hear 'sleep <seconds>': a query has no notification
     * of its own, the command is announced as itself (CommandNotifications).
     */
    public void endOfTrackSleepCommand(Request request) {
        Player client = request.getPlayer();
        if (playing(client)) {
            commands.execute(request, new PlayerCommand.SleepEndOfTrack());
        } else {
            Display.showBriefly(client, DisplayParts.ofPopup(new Popup.Play(
                    List.of(translations.lookup("NOTHING_CURRENTLY_PLAYING")))), 0);
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: %sortMethods of Jive.pm albumSortSettingsMenu — the text of each order */
    private static final Map<JiveAlbumSort, String> ALBUM_SORT_TEXTS = Map.of(
            JiveAlbumSort.ARTIST_ALBUM, "SORT_ARTISTALBUM", JiveAlbumSort.ARTFLOW, "SORT_ARTISTYEARALBUM",
            JiveAlbumSort.ALBUM, "ALBUM");

    /** Perl: Jive.pm albumSortSettingsMenu — the orders by their LMS names (sort keys %sortMethods), the set one checked */
    public void albumSortSettingsMenu(Request request) {
        JiveAlbumSort current = settings.get(LibrarySettings.AREA).browse().jiveAlbumSort();
        Map<String, JiveAlbumSort> byName = new TreeMap<>();
        ServerPrefTable.JIVE_ALBUM_SORT.forEach((sort, name) -> byName.put(name, sort));

        request.addResult("count", byName.size());
        request.addResult("offset", 0);
        int i = 0;
        for (Map.Entry<String, JiveAlbumSort> e : byName.entrySet()) {
            request.addResultLoop("item_loop", i, "text", translations.lookup(ALBUM_SORT_TEXTS.get(e.getValue())));
            request.addResultLoop("item_loop", i, "radio", e.getValue() == current ? 1 : 0);
            request.addResultLoop("item_loop", i, "actions", map("do", map("player", 0,
                    "cmd", List.of("jivesetalbumsort"), "params", map("sortMe", e.getKey()))));
            i++;
        }
    }

    /** Perl: Jive.pm jiveSetAlbumSort — an order the LMS does not name changes nothing */
    public void jiveSetAlbumSort(Request request) {
        String name = request.getParam("sortMe");
        Optional<JiveAlbumSort> sort = ServerPrefTable.JIVE_ALBUM_SORT.entrySet().stream()
                .filter(e -> e.getValue().equals(name)).map(Map.Entry::getKey).findFirst();
        if (sort.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        settings.update(LibrarySettings.AREA, s -> s.withBrowse(s.browse().withJiveAlbumSort(sort.get())));
        request.setStatus(RequestStatus.DONE);
    }

    private Object value(Request request, PlayerSetting setting) {
        return settingsMenu.control(request.getPlayer(), setting) instanceof SettingControl.Range r ? r.value() : null;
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
