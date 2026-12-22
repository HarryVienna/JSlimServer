package net.haraldkreuzer.jslimserver.core.slimproto.ir;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * The IR code sets and button maps of resources/ir, loaded at the start (Perl: Slim::Hardware::IR init, irfiles,
 * mapfiles). The files stay the place to add a remote or change a mapping.
 */
@Component
public class RemoteFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(RemoteFiles.class);

    private static final String DIRECTORY = "ir";

    private final Map<String, IrCodes> codes;
    private final Map<String, ButtonMap> maps;
    private final Translations translations;

    public RemoteFiles(Translations translations) {
        this.translations = translations;
        this.codes = load(".ir", IrCodes::parse);
        this.maps = load(".map", ButtonMap::parse);
        LOGGER.info("IR code sets {}, button maps {}", codes.keySet(), maps.keySet());
    }

    /**
     * Perl: initClient — the code sets the player does not disable, its own map before the default one (an unknown
     * map is left out)
     */
    public RemoteSetup of(PlayerSettings.Remote remote) {
        List<IrCodes> enabled = codes.values().stream()
                .filter(set -> !remote.disabledIrSets().contains(set.name()))
                .toList();
        List<ButtonMap> playerMaps = new ArrayList<>();
        if (!PlayerSettings.Remote.DEFAULT_IR_MAP.equals(remote.irMap()) && maps.containsKey(remote.irMap()))
            playerMaps.add(maps.get(remote.irMap()));
        if (maps.containsKey(PlayerSettings.Remote.DEFAULT_IR_MAP))
            playerMaps.add(maps.get(PlayerSettings.Remote.DEFAULT_IR_MAP));
        return new RemoteSetup(enabled, playerMaps);
    }

    /**
     * Perl: Slim::Hardware::IR addModeDefaultMapping — buttons of a mode added to the default map, for a mode that
     * the map files do not know (a plugin's). Call at the start, before players connect.
     */
    public synchronized void addModeDefaultMapping(String mode, Map<String, String> mapping, boolean force) {
        ButtonMap defaults = maps.get(PlayerSettings.Remote.DEFAULT_IR_MAP);
        if (defaults == null) return;
        LOGGER.info("mapping [{}] {}", mode, mapping);
        maps.put(PlayerSettings.Remote.DEFAULT_IR_MAP, defaults.withMode(mode, mapping, force));
    }

    /**
     * Perl: mapfiles — the file of the button map with that name: the file name without .map, the default map by the
     * string DEFAULT_MAP (the 'changeMap' button)
     */
    public Optional<String> mapFile(String name) {
        return maps.keySet().stream().filter(file -> name.equals(mapName(file))).findFirst();
    }

    private String mapName(String file) {
        if (PlayerSettings.Remote.DEFAULT_IR_MAP.equals(file)) return translations.text("DEFAULT_MAP");
        String base = file.substring(file.lastIndexOf('/') + 1);
        return base.substring(0, base.length() - ".map".length());
    }

    /** Perl: loadIRFile, loadMapFile — no leading or trailing whitespace, no comment (also after the entry) */
    static String withoutComment(String line) {
        int hash = line.indexOf('#');
        return (hash >= 0 ? line.substring(0, hash) : line).trim();
    }

    private static <T> Map<String, T> load(String suffix, BiFunction<String, List<String>, T> parse) {
        Map<String, T> loaded = new LinkedHashMap<>();
        try {
            List<Resource> files = new ArrayList<>(List.of(new PathMatchingResourcePatternResolver()
                    .getResources("classpath:" + DIRECTORY + "/*" + suffix)));
            files.sort(Comparator.comparing(Resource::getFilename));
            for (Resource file : files) {
                String name = DIRECTORY + "/" + file.getFilename();
                loaded.put(name, parse.apply(name, file.getContentAsString(StandardCharsets.UTF_8).lines().toList()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("IR files in resources/" + DIRECTORY, e);
        }
        return loaded;
    }
}
