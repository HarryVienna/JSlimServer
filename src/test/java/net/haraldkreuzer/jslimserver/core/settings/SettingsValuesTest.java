package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues.Problem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Settings and action parameters as clients see and send them */
class SettingsValuesTest {

    enum Mode { FAST, SLOW }

    record Entry(String name, @Secret String token) {
    }

    record Demo(boolean on, @Min(1) @Max(10) int level, Optional<String> nickname, Mode mode, LocalTime at, Duration delay,
                List<String> words,
                @ChangedBy(add = "add", remove = "remove") List<@Valid Entry> entries,
                @Hidden List<String> state) {
    }

    record Node(String name, @Secret String key, List<@Valid Node> children) {
    }

    record Tree(@ChangedBy(add = "add", remove = "remove") List<@Valid Node> nodes) {
    }

    /** a rule of the whole record, beyond the limits of a field */
    record Span(int from, int to) {
        @AssertTrue
        boolean isOrdered() {
            return from <= to;
        }
    }

    record Login(@NotBlank String user, @Secret @NotBlank String password, Optional<String> server, int retries) {
    }

    // records in records: protected fields on the 2nd and 3rd level, in the entries of a list, in a tree
    record Limits(int perDay, int perHour, @Valid Window window) {
    }

    record Window(LocalTime from, LocalTime to) {
    }

    record Volume(@Min(0) @Max(100) int level, Mode mode) {
    }

    record Panel(String name, @Valid Volume volume) {
    }

    record Seen(String url, @Hidden String handshake) {
    }

    record Service(String url, @Valid Seen seen) {
    }

    record Tokens(int count, @ChangedBy(add = "add", remove = "remove") List<String> tokens) {
    }

    record Account(String name, @Valid Tokens tokens) {
    }

    record Folder(String name, @Hidden boolean open, List<@Valid Folder> children) {
    }

    record Nested(@Valid Limits limits, @Valid Seen seen, @Valid Service service, @Valid Tokens tokens,
                  @Valid Account account, List<@Valid Seen> sites, Optional<List<@Valid Seen>> mirrors,
                  List<@Valid Folder> folders) {
    }

    private static final Nested NESTED = new Nested(
            new Limits(10, 2, new Window(LocalTime.of(8, 0), LocalTime.of(22, 0))),
            new Seen("a", "h1"), new Service("b", new Seen("c", "h2")), new Tokens(1, List.of("t")),
            new Account("me", new Tokens(2, List.of("u"))), List.of(new Seen("d", "h3")), Optional.empty(),
            List.of(new Folder("root", true, List.of())));

    private static final Demo DEMO = new Demo(false, 5, Optional.empty(), Mode.FAST, LocalTime.of(9, 0),
            Duration.ofSeconds(3), List.of(), List.of(new Entry("a", "secret"), new Entry("b", "")), List.of("inner"));

    private final SettingsValues values = new SettingsValues(Validation.buildDefaultValidatorFactory().getValidator());

    @Test
    @SuppressWarnings("unchecked")
    void visibleLeavesOutHiddenFieldsAndShowsOnlyWhetherASecretIsSet() {
        Map<String, Object> visible = values.visible(DEMO);

        assertThat(visible).doesNotContainKey("state").containsEntry("on", false).containsEntry("level", 5)
                .containsEntry("mode", "FAST");
        assertThat((List<Map<String, Object>>) visible.get("entries")).containsExactly(
                Map.of("name", "a", "token", Map.of("set", 1)), Map.of("name", "b", "token", Map.of("set", 0)));
        assertThat(visible.toString()).doesNotContain("secret");
    }

    @Test
    void aSecretDeepInATreeIsHiddenToo() {
        Tree tree = new Tree(List.of(new Node("top", "k1", List.of(new Node("inner", "k2", List.of())))));

        String visible = values.visible(tree).toString();

        assertThat(visible).contains("top").contains("inner").doesNotContain("k1").doesNotContain("k2");
    }

    /**
     * The change for the store (tryUpdate): laid over the settings it is given — those the store has then, so a change
     * of another field in the meantime stays; an invalid change is the outcome with its problems
     */
    @Test
    void aChangeIsLaidOverTheSettingsItIsGiven() {
        Function<Demo, SettingsValues.Outcome<Demo>> change = values.change(Map.of("level", "7"));
        Demo meanwhile = new Demo(true, 5, Optional.of("Harry"), Mode.FAST, LocalTime.of(9, 0),
                Duration.ofSeconds(3), List.of(), List.of(), List.of("inner"));

        Demo changed = change.apply(meanwhile).orElseThrow();
        assertThat(changed.level()).isEqualTo(7);
        assertThat(changed.on()).isTrue();
        assertThat(changed.nickname()).contains("Harry");

        SettingsValues.Outcome<Demo> tooHigh = values.<Demo>change(Map.of("level", "11")).apply(DEMO);
        assertThat(tooHigh.errors()).containsOnlyKeys("level");
        assertThatThrownBy(tooHigh::orElseThrow).isInstanceOf(IllegalStateException.class);
    }

    /** A record sent as a whole: the fields in it keep their limits */
    @Test
    void aRecordSentAsAWholeKeepsTheLimitsOfItsFields() {
        Panel panel = new Panel("p", new Volume(10, Mode.FAST));

        SettingsValues.Outcome<Panel> tooLoud = values.changed(panel, Map.of("volume", "{level: 200}"));
        assertThat(tooLoud).isInstanceOfSatisfying(SettingsValues.Outcome.Invalid.class,
                invalid -> assertThat(invalid.errors()).containsOnlyKeys("volume"));

        SettingsValues.Outcome<Panel> fine = values.changed(panel, Map.of("volume", "{level: 50}"));
        assertThat(((SettingsValues.Outcome.Valid<Panel>) fine).value().volume())
                .isEqualTo(new Volume(50, Mode.FAST));
    }

    @Test
    void changedChecksTheRulesOfTheRecord_atTheKeySent() {
        SettingsValues.Outcome<Span> outcome = values.changed(new Span(1, 5), Map.of("to", "0"));

        assertThat(outcome.errors()).containsOnlyKeys("to");
        assertThat(values.changed(new Span(1, 5), Map.of("to", "3")).orElseThrow()).isEqualTo(new Span(1, 3));
    }

    @Test
    void changedReadsTheValuesOfAClient() {
        SettingsValues.Outcome<Demo> outcome = values.changed(DEMO, Map.of("on", "1", "level", "7", "nickname", "Harry",
                "mode", "SLOW", "at", "07:30", "words", "a, b,,c"));

        assertThat(outcome).isInstanceOf(SettingsValues.Outcome.Valid.class);
        Demo changed = ((SettingsValues.Outcome.Valid<Demo>) outcome).value();
        assertThat(changed.on()).isTrue();
        assertThat(changed.level()).isEqualTo(7);
        assertThat(changed.nickname()).contains("Harry");
        assertThat(changed.mode()).isEqualTo(Mode.SLOW);
        assertThat(changed.at()).isEqualTo(LocalTime.of(7, 30));
        assertThat(changed.words()).containsExactly("a", "b", "c");
        assertThat(changed.entries()).isEqualTo(DEMO.entries());       // untouched
        assertThat(changed.state()).isEqualTo(DEMO.state());

        Demo cleared = ((SettingsValues.Outcome.Valid<Demo>) values.changed(changed, Map.of("nickname", "", "words", "[\"x, y\"]"))).value();
        assertThat(cleared.nickname()).isEmpty();
        assertThat(cleared.words()).containsExactly("x, y");
    }

    @Test
    void changedRefusesWhatAClientMayNotSetAndWrongValues() {
        SettingsValues.Outcome<Demo> outcome = values.changed(DEMO, Map.of("entries", "[]", "state", "[]",
                "nonsense", "1", "on", "maybe", "level", "many", "mode", "MEDIUM"));

        assertThat(outcome).isInstanceOf(SettingsValues.Outcome.Invalid.class);
        assertThat(((SettingsValues.Outcome.Invalid<Demo>) outcome).errors())
                .containsOnlyKeys("entries", "state", "nonsense", "on", "level", "mode");
    }

    @Test
    void aWholeValueHoldingWhatAClientMayNotSetIsRefusedAtAnyDepth() {
        Map<String, String> changes = Map.of(
                "seen", "{url: x, handshake: forged}",                                  // hidden, 2nd level
                "service", "{url: x, seen: {url: y, handshake: forged}}",              // hidden, 3rd level
                "tokens", "{count: 5, tokens: [forged]}",                              // actions, 2nd level
                "account", "{name: x, tokens: {count: 5, tokens: [forged]}}",          // actions, 3rd level
                "sites", "[{url: x, handshake: forged}]",                              // hidden in a list entry
                "mirrors", "[{url: x, handshake: forged}]",                            // … of an optional list
                "folders", "[{name: x, open: false, children: []}]");                  // hidden in a tree

        SettingsValues.Outcome<Nested> outcome = values.changed(NESTED, changes);

        assertThat(outcome).isInstanceOf(SettingsValues.Outcome.Invalid.class);
        Map<String, Problem> errors = ((SettingsValues.Outcome.Invalid<Nested>) outcome).errors();
        assertThat(errors).containsOnlyKeys(changes.keySet());
        assertThat(errors.values()).containsOnly(Problem.of(SettingsValues.PROTECTED));
    }

    @Test
    void aRecordHoldingWhatAClientMayNotSet_takesTheKeysThatAreNotSuch_andKeepsTheOthers() {
        // laid over the current one, so what is not sent stays: the hidden handshake is not touched
        SettingsValues.Outcome<Nested> outcome = values.changed(NESTED, Map.of("service", "{url: x}"));

        assertThat(outcome).isInstanceOf(SettingsValues.Outcome.Valid.class);
        assertThat(((SettingsValues.Outcome.Valid<Nested>) outcome).value().service())
                .isEqualTo(new Service("x", new Seen("c", "h2")));
    }

    @Test
    void aPathSetsOneValueWithinTheRecords_butNotAProtectedOne() {
        SettingsValues.Outcome<Nested> outcome = values.changed(NESTED, Map.of("limits.window.to", "23:00",
                "service.seen.url", "z"));

        assertThat(outcome).isInstanceOf(SettingsValues.Outcome.Valid.class);
        Nested changed = ((SettingsValues.Outcome.Valid<Nested>) outcome).value();
        assertThat(changed.limits().window().to()).isEqualTo(LocalTime.of(23, 0));
        assertThat(changed.service()).isEqualTo(new Service("b", new Seen("z", "h2")));

        Map<String, Problem> errors = ((SettingsValues.Outcome.Invalid<Nested>) values.changed(NESTED, Map.of(
                "service.seen.handshake", "forged", "tokens.tokens", "[x]", "limits.window.since", "1",
                "limits.perDay.x", "1", "limits.perDay", "many"))).errors();
        assertThat(errors).containsEntry("service.seen.handshake", Problem.of(SettingsValues.PROTECTED))
                .containsEntry("tokens.tokens", Problem.of(SettingsValues.PROTECTED))
                .containsEntry("limits.window.since", Problem.of(SettingsValues.UNKNOWN))
                .containsEntry("limits.perDay.x", Problem.of(SettingsValues.UNKNOWN))
                .containsEntry("limits.perDay", Problem.of(SettingsValues.INVALID, "many"));
    }

    @Test
    void theOptionsAndLimitsOfAFormAreChecked() {
        SettingsSchema form = SettingsSchema.of(Demo.class)
                .refined("level", field -> field.withType(new SettingsSchema.FieldType.Number(true,
                        Optional.of(BigDecimal.valueOf(2)), Optional.of(BigDecimal.valueOf(6)))))
                .refined("nickname", field -> field.withOptions(List.of(SettingsSchema.Option.of("Harry"))))
                .refined("words", field -> field.withOptions(List.of(SettingsSchema.Option.of("a"),
                        SettingsSchema.Option.of("b"))));

        assertThat(values.changed(form, DEMO, Map.of("level", "6", "nickname", "Harry", "words", "a,b")))
                .isInstanceOf(SettingsValues.Outcome.Valid.class);
        assertThat(values.changed(form, DEMO, Map.of("nickname", ""))).isInstanceOf(SettingsValues.Outcome.Valid.class);
        assertThat(((SettingsValues.Outcome.Invalid<Demo>) values.changed(form, DEMO, Map.of("level", "7",
                "nickname", "Sally", "words", "a,c"))).errors())
                .containsEntry("level", Problem.of(SettingsValues.MAX, "6"))
                .containsEntry("nickname", Problem.of(SettingsValues.CHOICE))
                .containsEntry("words", Problem.of(SettingsValues.CHOICE));
        assertThat(((SettingsValues.Outcome.Invalid<Demo>) values.changed(form, DEMO, Map.of("level", "1")))
                .errors()).containsEntry("level", Problem.of(SettingsValues.MIN, "2"));
    }

    @Test
    void aFieldTheFormDoesNotHaveIsUnknown_andItsValueIsNotShown() {
        SettingsSchema form = SettingsSchema.of(Demo.class).filtered((path, field) -> !path.equals("level"));

        assertThat(((SettingsValues.Outcome.Invalid<Demo>) values.changed(form, DEMO, Map.of("level", "3"))).errors())
                .containsEntry("level", Problem.of(SettingsValues.UNKNOWN));
        assertThat(values.visible(form, DEMO)).doesNotContainKeys("level", "state").containsKey("on");
    }

    @Test
    void aRecordOfAClientIsLaidOverTheCurrentOneAtEveryLevel() {
        SettingsValues.Outcome<Nested> outcome = values.changed(NESTED, Map.of("limits", "{perHour: 3, window: {to: 23:30}}"));

        assertThat(outcome).isInstanceOf(SettingsValues.Outcome.Valid.class);
        Nested changed = ((SettingsValues.Outcome.Valid<Nested>) outcome).value();
        assertThat(changed.limits()).isEqualTo(new Limits(10, 3, new Window(LocalTime.of(8, 0), LocalTime.of(23, 30))));
        assertThat(changed).usingRecursiveComparison().ignoringFields("limits").isEqualTo(NESTED);
    }

    @Test
    void aKeyARecordDoesNotHaveIsAnErrorAndChangesNothing() {
        SettingsValues.Outcome<Nested> outcome = values.changed(NESTED,
                Map.of("limits", "{perHour: 3, window: {too: 23:30}}"));

        assertThat(outcome).isEqualTo(new SettingsValues.Outcome.Invalid<Nested>(
                Map.of("limits", Problem.of(SettingsValues.UNKNOWN_KEY, "limits.window.too"))));
        assertThat(((SettingsValues.Outcome.Invalid<Nested>) values.changed(NESTED, Map.of("limits", "{perHour: x}")))
                .errors()).containsOnlyKeys("limits");
    }

    @Test
    void parametersOfAnActionAreCheckedWithBeanValidation() {
        SettingsValues.Outcome<Login> ok = values.parameters(Login.class,
                Map.of("user", "harald", "password", "a b", "retries", "3", "other", "ignored"));
        assertThat(ok).isEqualTo(new SettingsValues.Outcome.Valid<>(new Login("harald", "a b", Optional.empty(), 3)));

        SettingsValues.Outcome<Login> missing = values.parameters(Login.class, Map.of("user", " "));
        assertThat(missing).isInstanceOf(SettingsValues.Outcome.Invalid.class);
        assertThat(((SettingsValues.Outcome.Invalid<Login>) missing).errors())
                .containsOnlyKeys("user", "password", "retries");       // blank, missing, missing

        SettingsValues.Outcome<Login> wrong = values.parameters(Login.class, Map.of("user", "h", "password", "p", "retries", "x"));
        assertThat(((SettingsValues.Outcome.Invalid<Login>) wrong).errors()).containsOnlyKeys("retries");
    }
}
