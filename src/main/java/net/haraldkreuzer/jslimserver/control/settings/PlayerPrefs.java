package net.haraldkreuzer.jslimserver.control.settings;

import java.util.List;
import java.util.Map;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.favorites.PlayerPresets;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The settings of a player under their LMS names ({@link PlayerPrefTable}), for {@code playerpref}, the
 * {@code playerprefs:} lists of {@code serverstatus}/{@code players}, the menus and the pushes — the one way to a
 * player pref by name.
 * <ul>
 *   <li>A pref the player can leave to the server answers the server's value while not set (Perl:
 *       XMLBrowser _defeatDestructiveTouchToPlay, the playtrackalbum of Slim::Control::XMLBrowser).</li>
 *   <li>{@code disabled_<node>}: whether the player hides that node of "My Music" (Perl: BrowseLibrary
 *       isEnabledNode).</li>
 *   <li>{@code syncPower}, {@code syncVolume}: sync is not supported; the LMS default {@code 0} for Squeezer.</li>
 *   <li>A name the table does not know has no value, and setting it changes nothing: there are only declared
 *       settings.</li>
 * </ul>
 */
@Component
public class PlayerPrefs {

    private static final Logger log = LoggerFactory.getLogger(PlayerPrefs.class);

    private static final String HIDDEN_NODE = "disabled_";
    private static final Set<String> SYNC = Set.of("syncPower", "syncVolume");

    private final PlayerSettingsService settings;
    private final ServerPrefs serverPrefs;
    private final PlayerPresets playerPresets;

    public PlayerPrefs(PlayerSettingsService settings, ServerPrefs serverPrefs, PlayerPresets playerPresets) {
        this.settings = settings;
        this.serverPrefs = serverPrefs;
        this.playerPresets = Objects.requireNonNull(playerPresets, "playerPresets");
    }

    /** The value in the LMS form; empty for a pref without value (Perl: undef). */
    public Optional<Object> read(PlayerId player, String name) {
        if (SYNC.contains(name)) return Optional.of("0");
        if (name.startsWith(HIDDEN_NODE)) {
            boolean hidden = settings.get(PlayerSettings.AREA, player).browse().hiddenMenuNodes()
                    .contains(name.substring(HIDDEN_NODE.length()));
            return hidden ? Optional.of("1") : Optional.empty();
        }
        Optional<LmsPref<?>> pref = PlayerPrefTable.named(name);
        if (pref.isEmpty()) return Optional.empty();
        Object value = value(pref.get(), player);
        return value != null ? Optional.of(value) : serverPrefs.read(name);
    }

    /**
     * Sets the pref from its LMS form, in the player's mailbox. A value the setting does not take changes nothing
     * (Perl: the validator refuses it).
     */
    public void write(PlayerId player, String name, Object value) {
        if (SYNC.contains(name)) return;
        Map<String, SettingsValues.Problem> refused;
        if (name.startsWith(HIDDEN_NODE)) {
            String node = name.substring(HIDDEN_NODE.length());
            refused = settings.tryUpdate(PlayerSettings.AREA, player, s -> SettingsValues.converted(name, value,
                    () -> PlayerPrefTable.withHidden(s, node, LmsPref.truth(value)))).errors();
        } else if ("presets".equals(name)) {
            refused = switch (SettingsValues.converted(name, value, () -> PlayerPrefTable.presets(value))) {
                case SettingsValues.Outcome.Valid<List<PlayerSettings.Preset>>(var list) ->
                        playerPresets.replaceAll(player, list).errors();
                case SettingsValues.Outcome.Invalid<List<PlayerSettings.Preset>>(var errors) -> errors;
            };
        } else {
            Optional<LmsPref<?>> pref = PlayerPrefTable.named(name);
            if (pref.isEmpty()) {
                log.info("playerpref {} {}: not a setting", player, name);
                return;
            }
            refused = set(pref.get(), player, value);
        }
        if (!refused.isEmpty()) log.info("playerpref {} {}: {} not accepted {}", player, name, value, refused);
    }

    /** The LMS names whose value differs between the old and the new settings of the change. */
    public Set<String> changed(SettingsChanged.PerPlayer<?> change) {
        return changedNames(change);
    }

    // =================================================================================================================

    private <T extends Record> Object value(LmsPref<T> pref, PlayerId player) {
        return pref.read().apply(settings.get(perPlayer(pref), player));
    }

    /** the problems of the value; none if it is set */
    private <T extends Record> Map<String, SettingsValues.Problem> set(LmsPref<T> pref, PlayerId player, Object value) {
        return settings.tryUpdate(perPlayer(pref), player,
                s -> SettingsValues.converted(pref.name(), value, () -> pref.write().apply(s, value))).errors();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> Set<String> changedNames(SettingsChanged.PerPlayer<T> change) {
        Stream<String> named = PlayerPrefTable.ALL.stream()
                .filter(pref -> pref.area().equals(change.area()))
                .map(pref -> (LmsPref<T>) pref)
                .filter(pref -> !Objects.equals(pref.read().apply(change.before()), pref.read().apply(change.after())))
                .map(LmsPref::name);
        Stream<String> nodes = change.before() instanceof PlayerSettings before
                && change.after() instanceof PlayerSettings after
                ? Stream.concat(before.browse().hiddenMenuNodes().stream(), after.browse().hiddenMenuNodes().stream())
                        .filter(node -> before.browse().hiddenMenuNodes().contains(node)
                                != after.browse().hiddenMenuNodes().contains(node))
                        .map(node -> HIDDEN_NODE + node)
                : Stream.empty();
        return Stream.concat(named, nodes).collect(Collectors.toUnmodifiableSet());
    }

    private static <T extends Record> SettingsArea.PerPlayer<T> perPlayer(LmsPref<T> pref) {
        if (pref.area() instanceof SettingsArea.PerPlayer<T> area) return area;
        throw new IllegalStateException(pref.name() + " is not a player pref");
    }
}
