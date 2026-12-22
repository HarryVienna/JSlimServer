package net.haraldkreuzer.jslimserver.core.slimproto.ir;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One button map, a {@code .map} file of resources/ir: per mode the button with its press style (e.g.
 * {@code play.single}) → the function of the mode (Perl: Slim::Hardware::IR loadMapFile, %irMap).
 *
 * @param name the file, e.g. {@code ir/Default.map} (the value of the player setting irMap)
 */
public record ButtonMap(String name, Map<String, Map<String, String>> functionByModeAndButton) {

    private static final Logger LOGGER = LoggerFactory.getLogger(ButtonMap.class);

    /** Perl: @buttonPressStyles — {@code button.*} stands for each of them */
    private static final List<String> PRESS_STYLES = List.of("", ".single", ".double", ".repeat", ".hold", ".hold_release");

    public ButtonMap {
        Map<String, Map<String, String>> copy = new HashMap<>();
        functionByModeAndButton.forEach((mode, functions) -> copy.put(mode, Map.copyOf(functions)));
        functionByModeAndButton = Map.copyOf(copy);
    }

    /** The function of the button in the mode; empty if the map has no such entry */
    public Optional<String> function(String mode, String button) {
        Map<String, String> functions = functionByModeAndButton.get(mode);
        return functions != null ? Optional.ofNullable(functions.get(button)) : Optional.empty();
    }

    /**
     * Perl: Slim::Hardware::IR addModeDefaultMapping — the map with these buttons of the mode: a mode it has gets
     * them added (an existing button only with force), a mode it lacks gets them as its section
     */
    public ButtonMap withMode(String mode, Map<String, String> mapping, boolean force) {
        Map<String, Map<String, String>> map = new HashMap<>(functionByModeAndButton);
        Map<String, String> existing = map.get(mode);
        if (existing == null) {
            map.put(mode, mapping);
        } else {
            Map<String, String> merged = new HashMap<>(existing);
            mapping.forEach((button, function) -> {
                if (!force && merged.containsKey(button)) LOGGER.warn("ignoring [{}] {} => {}", mode, button, function);
                else merged.put(button, function);
            });
            map.put(mode, merged);
        }
        return new ButtonMap(name, map);
    }

    /** Perl: loadMapFile — {@code [mode]} starts a section, then lines {@code button = function} */
    public static ButtonMap parse(String name, List<String> lines) {
        Map<String, Map<String, String>> map = new HashMap<>();
        String mode = null;
        for (String raw : lines) {
            String line = RemoteFiles.withoutComment(raw);
            if (line.isEmpty()) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                mode = line.substring(1, line.length() - 1);
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0 || mode == null) {
                LOGGER.warn("{}: invalid line '{}'", name, line);
                continue;
            }
            String button = line.substring(0, eq).trim();
            String function = line.substring(eq + 1).trim();
            Map<String, String> functions = map.computeIfAbsent(mode, m -> new HashMap<>());
            if (button.endsWith(".*")) {
                String base = button.substring(0, button.length() - 2);
                for (String style : PRESS_STYLES) functions.put(base + style, function);
            } else {
                functions.put(button, function);
            }
        }
        return new ButtonMap(name, map);
    }
}
