package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Option;
import org.assertj.core.groups.Tuple;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The description of settings records for clients */
class SettingsSchemaTest {

    enum Mode { FAST, SLOW }

    record Entry(@Label("NAME") @NotBlank String name, @Secret String token) {
    }

    record Demo(@Label("ON") @Help("ON_DESC") boolean on,
                @Min(1) @Max(10) int level,
                double gain,
                @Pattern(regexp = "[a-z]+") String word,
                Optional<String> nickname,
                OptionalInt limit,
                Mode mode,
                LocalTime at,
                Duration delay,
                Path folder,
                Set<Mode> modes,
                @ChangedBy(add = "addEntry", remove = "removeEntry") List<@Valid Entry> entries,
                @ChoicesFrom("entries.name") Optional<String> chosen,
                @Hidden List<String> state) {
    }

    record Unchanged(List<@Valid Entry> entries) {
    }

    record Node(String name, List<@Valid Node> children) {
    }

    record Tree(List<@Valid Node> nodes) {
    }

    // nested records: what lies below a field, on the 2nd and 3rd level, in the entries of a list, in a tree
    record Key(@Secret String key) {
    }

    record Lock(String name, @Valid Key key) {
    }

    record Hidden3(String name, @Hidden String state) {
    }

    record Hidden2(String label, @Valid Hidden3 inner) {
    }

    record Actions3(@ChangedBy(add = "add", remove = "remove") List<String> tokens) {
    }

    record Actions2(@Valid Actions3 inner) {
    }

    record Folder(String name, @Hidden boolean open, List<@Valid Folder> children) {
    }

    record Plain(int a, int b) {
    }

    record Nested(@Valid Plain plain, @Valid Hidden2 hidden, @Valid Actions2 actions,
                  List<@Valid Hidden3> entries, Optional<List<@Valid Hidden3>> maybe, List<@Valid Folder> folders,
                  @ChangedBy(add = "add", remove = "remove") @Valid Lock lock) {
    }

    record SecretInGroup(@Valid Lock lock) {
    }

    private static FieldSchema field(String key) {
        return SettingsSchema.of(Demo.class).field(key).orElseThrow();
    }

    @Test
    void theFieldsInTheOrderOfTheRecordWithTheirTypes() {
        assertThat(SettingsSchema.of(Demo.class).fields()).extracting(FieldSchema::key).containsExactly("on", "level",
                "gain", "word", "nickname", "limit", "mode", "at", "delay", "folder", "modes", "entries", "chosen", "state");
        assertThat(field("on").type()).isEqualTo(new FieldType.Bool());
        assertThat(field("on").label()).contains("ON");
        assertThat(field("on").help()).contains("ON_DESC");
        assertThat(field("level").type()).isEqualTo(new FieldType.Number(true, Optional.of(BigDecimal.ONE),
                Optional.of(BigDecimal.TEN)));
        assertThat(field("gain").type()).isEqualTo(new FieldType.Number(false, Optional.empty(), Optional.empty()));
        assertThat(field("word").type()).isEqualTo(new FieldType.Text(false, Optional.of("[a-z]+"), OptionalInt.empty()));
        assertThat(field("mode").type()).isEqualTo(new FieldType.Choice(List.of(Option.of("FAST"), Option.of("SLOW"))));
        assertThat(field("at").type()).isEqualTo(new FieldType.TimeOfDay());
        assertThat(field("delay").type()).isEqualTo(new FieldType.DurationValue(Optional.empty(), Optional.empty(),
                ChronoUnit.SECONDS));
        assertThat(field("folder").type()).isEqualTo(new FieldType.PathValue());
        assertThat(field("modes").type()).isEqualTo(new FieldType.ListOf(
                new FieldType.Choice(List.of(Option.of("FAST"), Option.of("SLOW"))), true));
    }

    enum Speed { @Label("SPEED_LOW") LOW, HIGH }

    record Limited(@DecimalMin("0") @DecimalMax("63") double attenuation,
                   @DurationMin(seconds = 3) @DurationMax(seconds = 30) Duration buffer,
                   @DurationMin(millis = 500) Duration fade, Speed speed) {
    }

    @Test
    void decimalAndDurationLimitsAndTheLabelsOfAnEnum() {
        SettingsSchema limited = SettingsSchema.of(Limited.class);

        assertThat(limited.field("attenuation").orElseThrow().type()).isEqualTo(
                new FieldType.Number(false, Optional.of(new BigDecimal("0")), Optional.of(new BigDecimal("63"))));
        assertThat(limited.field("buffer").orElseThrow().type()).isEqualTo(
                new FieldType.DurationValue(Optional.of(BigDecimal.valueOf(3)), Optional.of(BigDecimal.valueOf(30)),
                        ChronoUnit.SECONDS));
        assertThat(((FieldType.DurationValue) limited.field("fade").orElseThrow().type()).min())
                .contains(new BigDecimal("0.5"));
        assertThat(limited.field("speed").orElseThrow().type()).isEqualTo(new FieldType.Choice(
                List.of(Option.token("LOW", "SPEED_LOW"), Option.of("HIGH"))));
    }

    record InMinutes(@InUnit(ChronoUnit.MINUTES) @DurationMin(minutes = 1) Duration snooze,
                     @InUnit(ChronoUnit.MINUTES) @NoneLabel("NEVER") Optional<@DurationMin(minutes = 2) Duration> timeout,
                     Optional<Duration> other) {
    }

    record NoneOfAValue(@NoneLabel("NEVER") Duration always) {
    }

    @Test
    void aDurationInAUnitOfItsOwnWithLimitsInIt_andWhatNoValueMeans() {
        SettingsSchema schema = SettingsSchema.of(InMinutes.class);

        FieldType.DurationValue snooze = (FieldType.DurationValue) schema.field("snooze").orElseThrow().type();
        assertThat(snooze).isEqualTo(new FieldType.DurationValue(Optional.of(BigDecimal.ONE), Optional.empty(),
                ChronoUnit.MINUTES));
        assertThat(snooze.amount(Duration.ofSeconds(90))).isEqualByComparingTo("1.5");
        assertThat(schema.field("timeout").orElseThrow().none()).contains("NEVER");
        // the limit of an optional value stands on its content, where Bean Validation checks it
        assertThat(((FieldType.DurationValue) schema.field("timeout").orElseThrow().type()).min())
                .contains(BigDecimal.valueOf(2));
        assertThat(schema.field("other").orElseThrow().none()).isEmpty();
        // a value that is always there has no "none"
        assertThatThrownBy(() -> SettingsSchema.of(NoneOfAValue.class)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPathLeadsIntoTheRecordsWithin_andAFormFiltersAndRefinesFields() {
        SettingsSchema nested = SettingsSchema.of(Nested.class);
        assertThat(nested.field("hidden.inner.state").orElseThrow().hidden()).isTrue();
        assertThat(nested.field("hidden.nothing")).isEmpty();
        assertThat(nested.field("plain.a.b")).isEmpty();

        SettingsSchema form = nested.filtered((path, field) -> !path.equals("plain.a") && !path.startsWith("hidden"))
                .refined("plain.b", field -> field.withOptions(List.of(Option.of("1"), Option.of("2"))));

        assertThat(form.fields()).extracting(FieldSchema::key).doesNotContain("hidden").contains("plain");
        assertThat(((FieldType.Group) form.field("plain").orElseThrow().type()).fields())
                .extracting(FieldSchema::key).containsExactly("b");
        assertThat(form.field("plain.b").orElseThrow().options()).extracting(Option::value).containsExactly("1", "2");
        // a record whose fields all go, goes too
        assertThat(nested.filtered((path, field) -> !path.startsWith("plain.")).field("plain")).isEmpty();
        assertThatThrownBy(() -> nested.refined("plain.c", field -> field)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void optionalHiddenChoicesAndActions() {
        assertThat(field("nickname").optional()).isTrue();
        assertThat(field("nickname").type()).isInstanceOf(FieldType.Text.class);
        assertThat(field("limit").optional()).isTrue();
        assertThat(field("word").optional()).isFalse();
        assertThat(field("state").hidden()).isTrue();
        assertThat(field("chosen").choicesFrom()).contains("entries.name");
        assertThat(field("entries").changedBy()).contains(new SettingsSchema.Actions("addEntry", "removeEntry"));
        assertThat(field("entries").holdsSecret()).isTrue();
        FieldType.Group entry = (FieldType.Group) ((FieldType.ListOf) field("entries").type()).element();
        assertThat(entry.fields()).extracting(FieldSchema::key, FieldSchema::secret)
                .containsExactly(Tuple.tuple("name", false), Tuple.tuple("token", true));
        assertThat(entry.fields().getFirst().type()).isEqualTo(new FieldType.Text(true, Optional.empty(), OptionalInt.empty()));
    }

    /** a setting a client cannot change; the parameters of an action may hold secrets as they like */
    @Test
    void aListOfSecretsThatNoActionChangesIsRefusedAsSettings_notAsParameters() {
        assertThat(SettingsSchema.of(Unchanged.class).field("entries").orElseThrow().holdsSecret()).isTrue();
        assertThatThrownBy(() -> new SettingsArea.Global<>("plugins/unchanged", Unchanged.class, new Unchanged(List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entries").hasMessageContaining("@ChangedBy");
    }

    @Test
    void whatAClientMayNotSetIsFoundAtAnyDepth() {
        SettingsSchema nested = SettingsSchema.of(Nested.class);
        Function<String, FieldSchema> field = key -> nested.field(key).orElseThrow();

        assertThat(field.apply("plain").holdsProtected()).isFalse();
        assertThat(field.apply("hidden").holdsProtected()).isTrue();      // hidden on the 3rd level
        assertThat(field.apply("actions").holdsProtected()).isTrue();     // changed by actions on the 3rd level
        assertThat(field.apply("entries").holdsProtected()).isTrue();     // hidden in the entries of a list
        assertThat(field.apply("maybe").holdsProtected()).isTrue();       // … of an optional list
        assertThat(field.apply("folders").holdsProtected()).isTrue();     // … of a tree
        assertThat(field.apply("lock").holdsProtected()).isTrue();
        assertThat(field.apply("lock").holdsSecret()).isTrue();           // a secret on the 3rd level
        assertThat(field.apply("hidden").holdsSecret()).isFalse();
        assertThat(nested.fields()).filteredOn(FieldSchema::holdsSecret).extracting(FieldSchema::key)
                .containsExactly("lock");
    }

    @Test
    void aSecretDeepInARecordThatNoActionChangesIsRefusedAsSettings_notAsParameters() {
        assertThat(SettingsSchema.of(SecretInGroup.class).field("lock").orElseThrow().holdsSecret()).isTrue();
        assertThatThrownBy(() -> new SettingsArea.Global<>("plugins/secret", SecretInGroup.class,
                new SecretInGroup(null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lock").hasMessageContaining("@ChangedBy");
    }

    @Test
    void aTreeRefersToItsEnclosingRecord() {
        FieldType.Group node = (FieldType.Group) ((FieldType.ListOf) SettingsSchema.of(Tree.class).field("nodes")
                .orElseThrow().type()).element();
        assertThat(node.name()).isEqualTo("Node");
        assertThat(node.fields().get(1).type()).isEqualTo(new FieldType.ListOf(new FieldType.SameAs("Node"), false));
    }

    @Test
    void theSettingsOfTheCoreAreDescribedToo() {
        assertThat(SettingsSchema.of(ServerSettings.class).fields()).isNotEmpty();
        assertThat(SettingsSchema.of(PlayerSettings.class).fields()).isNotEmpty();
        assertThat(SettingsSchema.of(AlarmSettings.class).fields()).isNotEmpty();
    }
}
