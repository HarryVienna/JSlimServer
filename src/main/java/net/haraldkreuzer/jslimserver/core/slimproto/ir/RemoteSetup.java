package net.haraldkreuzer.jslimserver.core.slimproto.ir;

import java.util.List;
import java.util.Optional;

/**
 * The remotes of one player: the code sets it listens to and its button maps, its own map before the default one
 * (Perl: $client->ircodes, $client->irmaps, set by Slim::Hardware::IR initClient).
 */
public record RemoteSetup(List<IrCodes> codes, List<ButtonMap> maps) {

    public static final RemoteSetup NONE = new RemoteSetup(List.of(), List.of());

    public RemoteSetup {
        codes = List.copyOf(codes);
        maps = List.copyOf(maps);
    }

    /** Perl: lookupCodeBytes — the button of the code bytes in the first set that knows them */
    public Optional<String> button(String code) {
        for (IrCodes set : codes) {
            Optional<String> button = set.button(code);
            if (button.isPresent()) return button;
        }
        return Optional.empty();
    }

    /** The function of the button in the mode, from the first map that has it */
    public Optional<String> function(String mode, String button) {
        for (ButtonMap map : maps) {
            Optional<String> function = map.function(mode, button);
            if (function.isPresent()) return function;
        }
        return Optional.empty();
    }
}
