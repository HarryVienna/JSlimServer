package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerBrowse;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils.isTrue;

/** The helpers of Slim::Control::XMLBrowser the renderers of the menus share. */
@Component
class JiveSupport {

    private final SettingsStore settings;
    private final PlayerBrowse browse;

    JiveSupport(SettingsStore settings, PlayerBrowse browse) {
        this.settings = settings;
        this.browse = browse;
    }

    /** Perl: XMLBrowser cliQuery — the last node of item_id, the entry in the list it is in */
    private static final Pattern LAST_NODE = Pattern.compile("(.*)\\.(\\d+)");

    /**
     * Perl: XMLBrowser cliQuery before it opens the feed, the same for every menu: the tagged params SqueezePlay put
     * into _index and _quantity (Bug 14100), then touch-to-play — it plays (_method play, goNow nowPlaying for a
     * client that cannot map go), with playtrackalbum the list from the entry (item_id without its last node, which
     * becomes playIndex). Whether the request plays: a playlist command, or touch-to-play.
     */
    boolean prepare(Request request, String query) {
        NewWindowParams.restore(request);
        boolean playCommand = request.isQuery(List.of(List.of(query), List.of("playlist")));
        if (!isTrue(request.getParam("touchToPlay")) || isTrue(request.getParam("xmlBrowseInterimCM"))
                || playCommand && !"play".equals(request.getParam("_method"))) {
            return playCommand;
        }
        // A hack to handle clients that cannot map the 'go' action
        if (!isTrue(request.getParam("_method"))) {
            request.addParam("_method", "play");
            request.addResult("goNow", "nowPlaying");
        }
        String itemId = request.getParam("item_id");
        if (playWholeAlbum(request.getPlayer()) && !isTrue(request.getParam("touchToPlaySingle")) && itemId != null) {
            // Perl: $itemId =~ s/(.*)\.(\d+)/$1/ — strip off last node and save in playIndex
            Matcher m = LAST_NODE.matcher(itemId);
            if (m.find()) {
                itemId = itemId.substring(0, m.start()) + m.group(1) + itemId.substring(m.end());
                request.addParam("playIndex", m.group(2));
            }
            request.addParam("item_id", itemId);
        }
        return true;
    }

    /** Perl: $prefs->client($client)->get('playtrackalbum') */
    boolean playWholeAlbum(Player client) {
        return browse.playWholeAlbum(id(client));
    }

    /** Perl: $prefs->get('jivealbumsort') — the order of the albums of a menu on Jive */
    AlbumSort jiveAlbumSort() {
        return settings.get(LibrarySettings.AREA).browse().jiveAlbumSort().order();
    }

    /** Perl: _defeatDestructiveTouchToPlay($request, $client) */
    boolean defeatDestructiveTouchToPlay(Request request, Player client) {
        return browse.protectsQueueOnTouch(id(client), asked(request));
    }

    /**
     * The mode a request asks for: Perl's number 0–4 in defeatDestructiveTouchToPlay, in the order of TouchToPlay
     * (0 replace, 1 always protect, 2 a long queue, 3 a long queue while playing, 4 unless a radio stream plays); else
     * none, and the settings decide.
     */
    private static Optional<TouchToPlay> asked(Request request) {
        Object asked = request.getParam("defeatDestructiveTouchToPlay");
        return asked != null && asked.toString().matches("[0-4]")
                ? Optional.of(TouchToPlay.values()[Integer.parseInt(asked.toString())])
                : Optional.empty();
    }

    private static Optional<PlayerId> id(Player client) {
        return Optional.ofNullable(client).map(Player::id);
    }

    /**
     * Perl: _makeAction($actions, $actionName, $actionParamsNeeded, $player, $contextMenu, $nextWindow) — the action
     * for the player, the string 'none' for an action without command, or null. With actionParamsNeeded, the variables
     * of the action (or the commonVariables) are registered as the itemsParams of the items.
     */
    static Object makeAction(MenuActions actions, MenuActions.Name name,
                             Map<String, List<MenuActions.Variable>> actionParamsNeeded, boolean contextMenu,
                             String nextWindow) {
        MenuActions.Action action = actions.get(name).orElse(null);
        if (action == null) return null;
        if (action.none()) return "none";

        Map<String, Object> params = new LinkedHashMap<>(action.fixedParams());
        if (!isTrue(params.get("menu"))) params.put("menu", 1);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("cmd", action.command());
        result.put("params", params);
        result.put("player", 0);
        if (contextMenu) result.put("window", map("isContextMenu", 1));
        if (isTrue(nextWindow)) result.put("nextWindow", nextWindow);
        if (actionParamsNeeded != null) {
            if (action.variables() != null) {
                result.put("itemsParams", name.key() + "Params");
                actionParamsNeeded.put(name.key() + "Params", action.variables());
            } else if (actions.commonVariables() != null) {
                result.put("itemsParams", "commonParams");
                actionParamsNeeded.put("commonParams", actions.commonVariables());
            }
        }
        return result;
    }

    /** Perl: _jivePresetBase($actions) */
    static void jivePresetBase(Map<String, Object> actions) {
        for (int preset = 0; preset <= 9; preset++) {
            actions.put("set-preset-" + preset, map("player", 0,
                    "cmd", List.of("jivefavorites", "set_preset", "key:" + preset), "itemsParams", "presetParams"));
        }
    }

    /** A client of SqueezePlay 7.0 – 7.7 has no icons for insert, play all and favorites */
    static boolean canIcons(Player client) {
        return client != null && !String.valueOf(client.revision()).matches("^7\\.[0-7].*");
    }

    /** Perl: Jive.pm sliceAndShip($request, $client, $menu) */
    static void sliceAndShip(Request request, List<Map<String, Object>> menu) {
        int numitems = menu.size();
        Object index    = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");

        request.addResult("count", numitems);
        Request.Normalized n = request.normalize(index, quantity, numitems);

        if (n.valid()) {
            int cnt = 0;
            request.addResult("offset", n.start());
            for (Map<String, Object> eachmenu : menu.subList(n.startIndex(), n.end() + 1)) {
                // Perl: setResultLoopHash('item_loop', $cnt, $eachmenu)
                for (Map.Entry<String, Object> e : eachmenu.entrySet()) {
                    request.addResultLoop("item_loop", cnt, e.getKey(), e.getValue());
                }
                cnt++;
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** A Perl hash literal: keys and values alternating, null values are kept (Perl: key => undef) */
    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
