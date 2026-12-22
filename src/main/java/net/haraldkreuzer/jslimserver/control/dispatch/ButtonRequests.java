package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.ButtonInput;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The LMS commands ir and button as entries to the core's buttons (core.screen Buttons), and its unknown codes as
 * the notification unknownir (Perl: Slim::Control::Commands irCommand, buttonCommand; Slim::Hardware::IR processIR).
 * The device's own codes do not pass through these commands.
 */
@Component
public class ButtonRequests implements CommandRegistrar {

    private final ButtonInput buttons;
    private final RequestNotifier notifier;
    private final Players players;

    public ButtonRequests(ButtonInput buttons, RequestNotifier notifier, Players players) {
        this.buttons = buttons;
        this.notifier = notifier;
        this.players = players;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("button", "_buttoncode", "_time", "_orFunction"), 1, 0, 0, this::button);
        registry.addDispatch(List.of("ir", "_ircode", "_time"), 1, 0, 0, this::ir);
    }

    /** Perl: irCommand — ir &lt;ircode&gt; &lt;time&gt;, as if the player had sent the code */
    public void ir(Request request) {
        Optional<Player> player = player(request);
        String code = request.getParam("_ircode");
        Double time = number(request.getParams().get("_time"));
        if (player.isEmpty() || code == null || time == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        buttons.processIr(player.get(), code, time);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: buttonCommand — button &lt;buttoncode&gt; [&lt;time&gt;] [&lt;orFunction&gt;] */
    public void button(Request request) {
        Optional<Player> player = player(request);
        String button = request.getParam("_buttoncode");
        if (player.isEmpty() || button == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        // if called from cli, json or comet then store this as the last button as we have bypassed the ir code
        Object orFunction = request.getParams().get("_orFunction");
        buttons.pressButton(player.get(), button, number(request.getParams().get("_time")),
                orFunction == null || PerlUtils.isTrue(orFunction), request.getSource() != null);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: processIR — notifyFromArray($client, ['unknownir', $irCodeBytes, $irTime]) */
    @EventListener
    public void on(PlayerEvent.UnknownIr event) {
        Player client = players.of(event.playerId()).orElse(null);
        if (client == null) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_ircode", event.code());
        params.put("_time", event.time());
        notifier.notify(client,Operation.of("unknownir", false), params);
    }

    private static Optional<Player> player(Request request) {
        return Optional.ofNullable(request.getPlayer());
    }

    /** Positional params arrive as String from Cometd/JSON-RPC and as Number from internal callers */
    private static Double number(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        if (value instanceof String s) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
