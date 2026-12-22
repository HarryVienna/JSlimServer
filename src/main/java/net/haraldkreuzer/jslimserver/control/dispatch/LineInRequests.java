package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The commands and notifications of the line in (Perl: Slim::Plugin::LineIn::Plugin — setlinein, lineinlevel,
 * lineinlevelcommand, lineinalwaysoncommand; Slim::Player::Boom — the notifications lios, lios linein, lios
 * lineout).
 */
@Component
public class LineInRequests implements CommandRegistrar {

    private final LineIn lineIn;
    private final PlayerSettingsService settings;
    private final Translations translations;
    private final RequestNotifier notifier;
    private final Players players;

    public LineInRequests(LineIn lineIn, PlayerSettingsService settings, Translations translations,
                          RequestNotifier notifier, Players players) {
        this.lineIn = lineIn;
        this.settings = settings;
        this.translations = translations;
        this.notifier = notifier;
        this.players = players;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("setlinein", "_which"), 1, 0, 0, this::setLineIn);
        registry.addDispatch(List.of("lineinlevel"), 1, 1, 0, this::lineInLevelMenu);
        registry.addDispatch(List.of("lineinlevelcommand"), 1, 0, 1, this::lineInLevelCommand);
        registry.addDispatch(List.of("lineinalwaysoncommand"), 1, 0, 1, this::lineInAlwaysOnCommand);
        registry.addDispatch(List.of("lios", "_state"), 1, 0, 0, r -> { });
        registry.addDispatch(List.of("lios", "linein", "_state"), 1, 0, 0, r -> { });
        registry.addDispatch(List.of("lios", "lineout", "_state"), 1, 0, 0, r -> { });
    }

    /** Perl: setLineIn — setlinein linein: play the line in, the popup "Line In in use" on SqueezePlay */
    public void setLineIn(Request request) {
        Player client = request.getPlayer();
        String which = request.getParam("_which");
        if (client == null || !"linein".equals(which) || !LineIn.has(client)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        lineIn.play(client);
        Display.of(client).ifPresent(display -> display.showBriefly(DisplayParts.ofPopup(
                new Popup.Play(List.of(translations.text(client.profile(), "LINE_IN_IN_USE")))), 0));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: lineInLevelMenu — the slider of the line in's level for SqueezePlay */
    public void lineInLevelMenu(Request request) {
        Player client = request.getPlayer();
        if (client == null) return;
        Map<String, Object> slider = new LinkedHashMap<>();
        slider.put("slider", 1);
        slider.put("min", 1);
        slider.put("max", 100);
        slider.put("sliderIcons", "volume");
        slider.put("initial", settings(client).hardware().lineInLevel());
        slider.put("actions", Map.of("do", Map.of("player", 0, "cmd", List.of("lineinlevelcommand"),
                "params", Map.of("valtag", "value"))));
        request.addResult("count", 1);
        request.addResult("offset", 0);
        slider.forEach((key, value) -> request.addResultLoop("item_loop", 0, key, value));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: lineInLevelCommand — $prefs->client($client)->set('lineInLevel', $value) */
    public void lineInLevelCommand(Request request) {
        Player client = request.getPlayer();
        if (client == null) return;
        int value = (int) PerlUtils.toNumber(request.getParam("value"));
        settings.update(PlayerSettings.AREA, client.id(),
                s -> s.withHardware(s.hardware().withLineInLevel(value)));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: lineInAlwaysOnCommand — $prefs->client($client)->set('lineInAlwaysOn', $value) */
    public void lineInAlwaysOnCommand(Request request) {
        Player client = request.getPlayer();
        if (client == null) return;
        boolean value = PerlUtils.isTrue(request.getParam("value"));
        settings.update(PlayerSettings.AREA, client.id(),
                s -> s.withHardware(s.hardware().withLineInAlwaysOn(value)));
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: Boom::lineInOutStatus — notifyFromArray lios $state, lios linein $in (with LineIn::Plugin::lineInItem),
     * lios lineout $out. It comes before the line in plays (the plugin's lios callback): the line in is on the home
     * menu and its popup shows before the popups of the playback.
     */
    @EventListener
    @Order(0)
    public void on(PlayerEvent.LineInOutChanged event) {
        Player player = players.of(event.playerId()).orElse(null);
        if (player == null) return;
        notifier.notify(player, Operation.of("lios", false), Map.of("_state", event.state()));
        if (event.lineInChanged()) {
            notifier.notify(player, Operation.of("lios", "linein", false),
                    Map.of("_state", player.lineInConnected() ? 1 : 0));
            if (LineIn.has(player) && player.lineInConnected()) {
                Display.of(player).ifPresent(display -> display.showBriefly(DisplayParts.ofPopup(new Popup.LineIn()), 0));
            }
        }
        if (event.lineOutChanged()) {
            notifier.notify(player, Operation.of("lios", "lineout", false),
                    Map.of("_state", player.lineOutConnected() ? 1 : 0));
        }
    }

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }
}
