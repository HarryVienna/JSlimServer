package net.haraldkreuzer.jslimserver.core.slimproto.ir;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One IR code set, a {@code .ir} file of resources/ir: the code bytes a remote sends → the name of its button
 * (Perl: Slim::Hardware::IR loadIRFile, %irCodes).
 *
 * @param name the file, e.g. {@code ir/Slim_Devices_Remote.ir} (the key of the player setting disabledIrSets)
 */
public record IrCodes(String name, Map<String, String> buttonByCode) {

    private static final Logger LOGGER = LoggerFactory.getLogger(IrCodes.class);

    public IrCodes {
        buttonByCode = Map.copyOf(buttonByCode);
    }

    /** The button of the code bytes (hex, any case) */
    public Optional<String> button(String code) {
        return Optional.ofNullable(buttonByCode.get(code.toUpperCase()));
    }

    /** Perl: loadIRFile — lines {@code button = code}; whitespace and comments (also after the code) are dropped */
    public static IrCodes parse(String name, List<String> lines) {
        Map<String, String> codes = new HashMap<>();
        for (String raw : lines) {
            String line = RemoteFiles.withoutComment(raw);
            if (line.isEmpty()) continue;
            int eq = line.indexOf('=');
            if (eq < 0) {
                LOGGER.warn("{}: invalid line '{}'", name, line);
                continue;
            }
            codes.put(line.substring(eq + 1).trim().toUpperCase(), line.substring(0, eq).trim());
        }
        return new IrCodes(name, codes);
    }
}
