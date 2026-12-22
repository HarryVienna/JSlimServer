package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The commands of the digital inputs (Perl: Slim::Plugin::DigitalInput::Plugin — setdigitalinput, digitalinputmenu) */
@Component
public class DigitalInputRequests implements CommandRegistrar {

    private final DigitalInput digitalInput;
    private final Translations translations;

    public DigitalInputRequests(DigitalInput digitalInput, Translations translations) {
        this.digitalInput = digitalInput;
        this.translations = translations;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("digitalinputmenu"), 1, 1, 0, this::digitalInputMenu);
        registry.addDispatch(List.of("setdigitalinput", "_which"), 1, 0, 0, this::setDigitalInput);
    }

    /** Perl: setDigitalInput — setdigitalinput &lt;aes-ebu|bnc-spdif|rca-spdif|toslink&gt; plays that input */
    public void setDigitalInput(Request request) {
        Player client = request.getPlayer();
        Optional<DigitalInput.Input> input = DigitalInput.Input.of(request.getParam("_which"));
        if (client == null || input.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        digitalInput.play(client, input.get());
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: digitalInputMenu — the four inputs for SqueezePlay, each plays on go and play, then Now Playing */
    public void digitalInputMenu(Request request) {
        Player client = request.getPlayer();
        if (client == null) return;
        DigitalInput.Input[] inputs = DigitalInput.Input.values();
        request.addResult("count", inputs.length);
        request.addResult("offset", 0);
        for (int i = 0; i < inputs.length; i++) {
            DigitalInput.Input input = inputs[i];
            Map<String, Object> action = Map.of("player", 0, "cmd", List.of("setdigitalinput", input.id()));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("text", translations.text(input.token()));
            item.put("id", input.id());
            item.put("weight", (i + 1) * 10);
            item.put("style", "itemplay");
            item.put("nextWindow", "nowPlaying");
            item.put("actions", Map.of("play", action, "go", action));
            int cnt = i;
            item.forEach((key, value) -> request.addResultLoop("item_loop", cnt, key, value));
        }
        request.setStatus(RequestStatus.DONE);
    }
}
