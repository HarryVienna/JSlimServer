package net.haraldkreuzer.jslimserver.core.plugin;

import net.haraldkreuzer.jslimserver.TestPlugins;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The register of the plugins and their switch */
class PluginsTest {

    record Demo(boolean on) {
    }

    private static final SettingsArea.Global<Demo> DEMO_AREA = new SettingsArea.Global<>("plugins/demo", Demo.class,
            new Demo(true));

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @TempDir
    Path prefs;

    private SettingsStore store;

    @BeforeEach
    void setUp() {
        store = new SettingsStore(prefs, VALIDATOR, event -> { });
    }

    private static PluginDescriptor plugin(String id) {
        return plugin(id, true);
    }

    private static PluginDescriptor plugin(String id, boolean byDefault) {
        return new PluginDescriptor(id, "NAME", "DESCRIPTION", "1.0", Optional.empty(), List.of(), byDefault);
    }

    private void choose(Set<String> enabled, Set<String> disabled) {
        store.update(ServerSettings.AREA, s -> s.withPlugins(new ServerSettings.Plugins(enabled, disabled)));
    }

    @Test
    void theIdIsLowercaseLettersAndDigits() {
        assertThatThrownBy(() -> plugin("Audio-Scrobbler")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plugin("")).isInstanceOf(IllegalArgumentException.class);
        assertThat(plugin("audioscrobbler2").id()).isEqualTo("audioscrobbler2");
    }

    @Test
    void theSettingsOfAPluginAreNamedAfterIt() {
        assertThatThrownBy(() -> new PluginDescriptor("other", "N", "D", "1.0", Optional.empty(), List.of(DEMO_AREA), true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("plugins/other");
        assertThat(new PluginDescriptor("demo", "N", "D", "1.0", Optional.empty(), List.of(DEMO_AREA), true).settings())
                .containsExactly(DEMO_AREA);
    }

    @Test
    void twoPluginsWithOneIdStopTheStart() {
        assertThatThrownBy(() -> TestPlugins.of(List.of(plugin("demo"), plugin("demo")), List.of(), store))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("demo");
    }

    @Test
    void withoutAChoiceEachPluginHasItsDefault() {
        Plugins plugins = TestPlugins.of(List.of(plugin("zeta"), plugin("alpha", false)), List.of(), store);

        assertThat(plugins.all()).extracting(PluginDescriptor::id).containsExactly("alpha", "zeta");
        assertThat(plugins.find("zeta")).isPresent();
        assertThat(plugins.find("none")).isEmpty();
        assertThat(plugins.enabled("zeta")).isTrue();
        assertThat(plugins.active("zeta")).isTrue();
        assertThat(plugins.enabled("alpha")).isFalse();
        assertThat(plugins.active("alpha")).isFalse();
        assertThat(plugins.enabled("none")).isFalse();
    }

    @Test
    void theChoiceOfTheUserGoesBeforeTheDefault() {
        choose(Set.of("alpha"), Set.of("zeta"));

        Plugins plugins = TestPlugins.of(List.of(plugin("alpha", false), plugin("zeta", true)), List.of(), store);

        assertThat(plugins.active("alpha")).isTrue();
        assertThat(plugins.active("zeta")).isFalse();
    }

    @Test
    void switchingKeepsTheChoiceAndTakesEffectAtTheNextStart() {
        Plugins plugins = TestPlugins.of(List.of(plugin("alpha")), List.of(), store);

        plugins.enable("alpha", false);
        assertThat(store.get(ServerSettings.AREA).plugins()).isEqualTo(new ServerSettings.Plugins(Set.of(), Set.of("alpha")));
        assertThat(plugins.enabled("alpha")).isFalse();
        assertThat(plugins.active("alpha")).isTrue();         // still loaded until the next start

        // switched on again, it stays on even if its default changes: the choice is kept
        plugins.enable("alpha", true);
        assertThat(store.get(ServerSettings.AREA).plugins()).isEqualTo(new ServerSettings.Plugins(Set.of("alpha"), Set.of()));
        assertThatThrownBy(() -> plugins.enable("none", true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPluginCannotBeBothOnAndOff() {
        assertThat(VALIDATOR.validate(new ServerSettings.Plugins(Set.of("alpha"), Set.of("alpha")))).isNotEmpty();
        assertThat(VALIDATOR.validate(new ServerSettings.Plugins(Set.of("alpha"), Set.of("zeta")))).isEmpty();
    }
}
