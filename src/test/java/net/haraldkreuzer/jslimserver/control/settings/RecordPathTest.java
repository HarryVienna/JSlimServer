package net.haraldkreuzer.jslimserver.control.settings;

import jakarta.validation.Valid;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.INVERTED;
import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.codes;
import static net.haraldkreuzer.jslimserver.control.settings.LmsPrefs.emptyAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The path to a component in nested records and the declared LMS names. */
class RecordPathTest {

    enum Mode {A, B}

    record Inner(int level, boolean on, Optional<String> label, Mode mode, Set<String> tags) {
        Inner {
            if (level < 0) throw new IllegalArgumentException("level below 0");
        }
    }

    record Outer(String name, @Valid Inner inner) {
    }

    private static final Outer OUTER = new Outer("x", new Inner(1, true, Optional.empty(), Mode.A, Set.of()));
    private static final SettingsArea<Outer> AREA = new SettingsArea.Global<>("test", Outer.class, OUTER);
    private static final LmsPrefs<Outer> PREFS = LmsPrefs.of(AREA);

    @Test
    void readsAndSetsANestedComponent() {
        RecordPath<Outer> level = RecordPath.of(Outer.class, "inner.level");

        assertThat(level.get(OUTER)).isEqualTo(1);
        assertThat(level.set(OUTER, 7)).isEqualTo(new Outer("x", new Inner(7, true, Optional.empty(), Mode.A, Set.of())));
        assertThat(RecordPath.of(Outer.class, "name").set(OUTER, "y").name()).isEqualTo("y");
    }

    @Test
    void theRecordsCheckWhatIsSet() {
        assertThatThrownBy(() -> RecordPath.of(Outer.class, "inner.level").set(OUTER, -1))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("level below 0");
    }

    @Test
    void anUnknownNameFailsAtOnce() {
        assertThatThrownBy(() -> RecordPath.of(Outer.class, "inner.volume")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecordPath.of(Outer.class, "name.length")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theFormFollowsTheType() {
        LmsPref<Outer> on = PREFS.pref("on", "inner.on");
        LmsPref<Outer> off = PREFS.pref("off", "inner.on", INVERTED);
        LmsPref<Outer> label = PREFS.pref("label", "inner.label", emptyAs(""));
        LmsPref<Outer> mode = PREFS.pref("mode", "inner.mode", codes(Map.of(Mode.A, "a", Mode.B, "b")));

        assertThat(on.read().apply(OUTER)).isEqualTo("1");
        assertThat(off.read().apply(OUTER)).isEqualTo("0");
        assertThat(label.read().apply(OUTER)).isEqualTo("");
        assertThat(label.write().apply(OUTER, "hi").inner().label()).contains("hi");
        assertThat(mode.write().apply(OUTER, "b").inner().mode()).isEqualTo(Mode.B);
        assertThat(PREFS.pref("mode", "inner.mode").read().apply(OUTER)).isEqualTo("0");
    }

    @Test
    void whatHasNoLmsFormFailsWhenTheTableIsLoaded() {
        for (Runnable wrong : List.<Runnable>of(
                () -> PREFS.pref("label", "inner.label"),                          // an Optional without emptyAs
                () -> PREFS.pref("level", "inner.level", emptyAs(0)),              // emptyAs for a plain value
                () -> PREFS.pref("name", "name", INVERTED),                        // only a boolean turns round
                () -> PREFS.pref("mode", "inner.mode", codes(Map.of(Mode.A, "a"))), // a constant without a code
                () -> PREFS.pref("tags", "inner.tags")))                           // a set: no single LMS form
            assertThatThrownBy(wrong::run).isInstanceOf(IllegalArgumentException.class);
    }
}
