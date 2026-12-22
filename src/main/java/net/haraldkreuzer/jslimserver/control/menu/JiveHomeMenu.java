package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.search.RecentSearches;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.MenuStatusSink;
import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The home menu of SqueezePlay (Radio, Touch, Controller) — Perl: Slim::Control::Jive menuQuery and the menustatus
 * notifications. The entries come from JiveHomeRenderer with their final texts; this class answers menu and
 * jiverecentsearches and pushes the entries that change (power, repeat, shuffle, player name, recent searches, line
 * in) to the controllers.
 */
@Service
public class JiveHomeMenu implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(JiveHomeMenu.class);

    private final MenuStatusSink menuStatusSink;
    private final JiveHomeRenderer jiveHome;
    private final JiveSettingsRenderer jiveSettings;
    private final Players players;
    private final Translations translations;

    public JiveHomeMenu(MenuStatusSink menuStatusSink, JiveHomeRenderer jiveHome,
                        JiveSettingsRenderer jiveSettings, Players players, Translations translations) {
        this.menuStatusSink = menuStatusSink;
        this.jiveHome = jiveHome;
        this.jiveSettings = jiveSettings;
        this.players = players;
        this.translations = translations;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("menu", "_index", "_quantity"), 2, 1, 1, this::menuQuery);
        registry.addDispatch(List.of("jiverecentsearches"), 0, 1, 0, this::jiveRecentSearchQuery);
    }

    /**
     * ['menu', _index, _quantity] direct:1 — Perl: Jive.pm menuQuery: the home menu, as answer with direct, else as
     * menustatus notification. TODO Perl: a disconnected player (Slim::Player::Disconnected) gets the menu of no
     * player; it is not ported, it gets an empty menu.
     */
    public void menuQuery(Request request) {
        Player client = request.getPlayer();
        if (client == null) {
            LOGGER.info("Player {} not connected, using disconnected menu mode", request.getDisconnectedClientId());
            answer(request, List.of());
        } else if (PerlUtils.isTrue(request.getParam("direct"))) {
            answer(request, jiveHome.mainMenu(client));
        } else {
            notify(jiveHome.mainMenu(client), client, "add");
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: setRawResults — the menu as answer */
    private static void answer(Request request, List<Map<String, Object>> menu) {
        request.addResult("count", menu.size());
        request.addResult("offset", 0);
        request.addResult("item_loop", menu);
    }

    /**
     * Perl: setChange repeat / shuffle in Client.pm → repeatSettings / shuffleSettings — the settings menu of
     * SqueezePlay gets the new choice, whoever changed it (a button, Squeezer, another player)
     */
    @EventListener
    public void onPlayerSettings(SettingsChanged.PerPlayer<PlayerSettings> change) {
        PlayerSettings.Playback before = change.before().playback();
        PlayerSettings.Playback after = change.after().playback();
        boolean repeatChanged = before.repeat() != after.repeat();
        boolean shuffleChanged = before.shuffle() != after.shuffle();
        boolean nameChanged = !Objects.equals(change.before().name(), change.after().name());
        if (!repeatChanged && !shuffleChanged && !nameChanged) return;
        players.of(change.playerId()).ifPresent(client -> {
            if (repeatChanged) notify(List.of(jiveSettings.repeat(client)), client, "add");
            if (shuffleChanged) notify(List.of(jiveSettings.shuffle(client)), client, "add");
            if (nameChanged) notifyPlayerSettingsAndPower(client);
        });
    }

    /**
     * Perl: LineIn::Plugin::lineInItem($client, 1) — adds or removes the line in entry on SqueezePlay's home menu
     * after the lios notifications have been sent.
     */
    @EventListener
    @Order(10)
    public void onLineInOut(PlayerEvent.LineInOutChanged event) {
        if (!event.lineInChanged()) return;
        players.of(event.playerId()).filter(LineIn::has).ifPresent(client ->
                notify(List.of(jiveHome.lineInItem(client)), client, client.lineInConnected() ? "add" : "remove"));
    }

    /**
     * Perl: Commands powerCommand and Source playmode (bug 6971: play switches on) → playerPower — the power entry
     * of the controllers follows the player, whoever switched it (a command, a button, the alarm)
     */
    @EventListener
    public void onPower(PlayerEvent.PowerChanged change) {
        players.of(change.playerId()).ifPresent(client -> notify(jiveHome.playerPower(client), client, "add"));
    }

    /**
     * Perl: Commands.pm nameCommand → Slim::Control::Jive::playerSettingsMenu($client);
     * Slim::Control::Jive::playerPower($client); — both carry the player's name
     */
    public void notifyPlayerSettingsAndPower(Player client) {
        notify(jiveHome.playerSettingsMenu(client), client, "add");
        notify(jiveHome.playerPower(client), client, "add");
    }

    /**
     * Perl: Jive.pm cacheSearch — a search of the library is remembered (by the core, with the item a controller
     * repeats it with); the first one brings the menu entries of the recent searches (Perl: recentSearchMenu)
     */
    public void cacheSearch(Request request, String kind, String words, LibraryRef searched,
                            Map<String, Object> item) {
        jiveHome.remember(kind, words, searched, item);
        Player client = request.getPlayer();
        if (client == null) return;
        List<Map<String, Object>> menu = jiveHome.recentSearchMenu(client);
        if (!menu.isEmpty()) notify(menu, client, "add");
    }

    /** ['jiverecentsearches'] — Perl: Jive.pm jiveRecentSearchQuery: the remembered searches, at most 200 */
    public void jiveRecentSearchQuery(Request request) {
        List<Map<String, Object>> recentSearches = jiveHome.recentSearches();
        int totalCount = recentSearches.size();
        if (totalCount == 0) {
            // Perl: _jiveNoResults
            request.addResult("count", "1");
            request.addResult("offset", 0);
            request.addResultLoop("item_loop", 0, "text", translations.lookup("EMPTY"));
            request.addResultLoop("item_loop", 0, "style", "itemNoAction");
            request.addResultLoop("item_loop", 0, "action", "none");
        } else {
            int maxCount = RecentSearches.SHOWN;
            totalCount = totalCount > maxCount ? maxCount - 1 : totalCount;
            request.addResult("count", totalCount);
            request.addResult("offset", 0);
            // Perl: for my $i (0..$totalCount) { last unless $recentSearches[$i]; … }
            for (int i = 0; i <= totalCount && i < recentSearches.size(); i++) {
                for (Map.Entry<String, Object> e : recentSearches.get(i).entrySet())
                    request.addResultLoop("item_loop", i, e.getKey(), e.getValue());
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: _notifyJive($menu, $client, $action) — notifyFromArray($client, ['menustatus', $menu, $action, $id]) to
     * the menustatus subscriptions of the player (Cometd requestCallback); action add or remove
     */
    public void notify(List<Map<String, Object>> menu, Player client, String action) {
        PlayerId about = client.id();
        menuStatusSink.pushMenuStatus(about, List.of("menustatus", menu, action, about.value()));
        LOGGER.debug("Pushed menustatus {} ({} items) for {}", action, menu.size(), about.value());
    }
}
