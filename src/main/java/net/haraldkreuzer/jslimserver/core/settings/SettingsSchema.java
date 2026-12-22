package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.With;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * What a settings record looks like to a client that draws settings from their description (the WebUI, later Jive and
 * the display): its fields in the order of the components, their types, limits
 * from Bean Validation, labels and help as string tokens, and which are secret, hidden, chosen from a list or changed
 * only by actions. Built once per record type; the types are those {@link SettingsArea} allows.
 * <p>
 * The description of a type is what the type says. What a form offers on top of it — the options of a text or a
 * number, narrower limits, the fields a player has — comes from whoever describes the form ({@link #filtered},
 * {@link #refined}); the result is a schema of the same kind.
 * <p>
 * A field that holds a {@link Secret} — itself or in the entries of its list — must be {@link ChangedBy} actions; the
 * description of such a record is refused.
 */
public record SettingsSchema(Class<? extends Record> type, List<FieldSchema> fields) {

    private static final Map<Class<?>, SettingsSchema> CACHE = new ConcurrentHashMap<>();

    public SettingsSchema {
        fields = List.copyOf(fields);
    }

    /**
     * One field of a record.
     *
     * @param options the values a form offers for it, empty for any value of its type (an enum offers its constants
     *                in its {@link FieldType.Choice}); for a list, the values of its entries
     * @param none    what no value of an optional field means, a string token ({@link NoneLabel})
     */
    @With
    public record FieldSchema(String key, Optional<String> label, Optional<String> help, FieldType type,
                              boolean optional, boolean hidden, boolean secret, Optional<String> choicesFrom,
                              Optional<Actions> changedBy, List<Option> options, Optional<String> none) {

        public FieldSchema {
            options = List.copyOf(options);
        }

        /** it is or holds a secret — then a user needs actions to set it (the rule of {@link SettingsArea} for settings) */
        public boolean holdsSecret() {
            return holds(FieldSchema::secret);
        }

        /** hidden, secret or changed by actions: a client never sets it directly */
        public boolean isProtected() {
            return hidden || secret || changedBy.isPresent();
        }

        /**
         * It is or holds, at any depth, a field a client may not set directly: hidden, secret or changed by actions.
         * Such a field is not taken as a whole value from a client (SettingsValues.changed).
         */
        public boolean holdsProtected() {
            return holds(FieldSchema::isProtected);
        }

        /** this field or one below it — in its record, the entries of its list, at any depth — is such a field */
        public boolean holds(Predicate<FieldSchema> rule) {
            return rule.test(this) || type.holds(rule);
        }
    }

    /** The actions that add and remove the entries of a list ({@link ChangedBy}) */
    public record Actions(String add, String remove) {
    }

    /** A text for a client: a string token, translated by core.i18n, or a text shown as it is (a format, a name) */
    public sealed interface Text {
        record Token(String token) implements Text {
        }

        record Literal(String text) implements Text {
        }
    }

    /**
     * One value a field offers, as a client sends it back.
     *
     * @param label empty: the value is shown as it is
     */
    public record Option(String value, Optional<Text> label) {

        public static Option of(String value) {
            return new Option(value, Optional.empty());
        }

        public static Option token(String value, String token) {
            return new Option(value, Optional.of(new Text.Token(token)));
        }

        public static Option literal(String value, String text) {
            return new Option(value, Optional.of(new Text.Literal(text)));
        }
    }

    /** The type of a field */
    public sealed interface FieldType {

        /** a field below matches the rule; a value without fields has none */
        default boolean holds(Predicate<FieldSchema> rule) {
            return false;
        }

        record Bool() implements FieldType {
        }

        /** @param required not blank; @param pattern a regular expression it matches */
        record Text(boolean required, Optional<String> pattern, OptionalInt maxLength) implements FieldType {
        }

        record Number(boolean integral, Optional<BigDecimal> min, Optional<BigDecimal> max) implements FieldType {
        }

        /** one of the constants of an enum, with the label of each constant ({@link Label} on the constant) */
        record Choice(List<Option> options) implements FieldType {
            public Choice {
                options = List.copyOf(options);
            }

            public List<String> values() {
                return options.stream().map(Option::value).toList();
            }
        }

        record TimeOfDay() implements FieldType {
        }

        record Date() implements FieldType {
        }

        record Timestamp() implements FieldType {
        }

        /** @param unit how a user sees and enters it ({@link InUnit}); @param min @param max in that unit */
        record DurationValue(Optional<BigDecimal> min, Optional<BigDecimal> max, ChronoUnit unit) implements FieldType {

            /** a duration as an amount of the unit */
            public BigDecimal amount(Duration duration) {
                BigDecimal amount = seconds(duration).divide(BigDecimal.valueOf(unit.getDuration().getSeconds()),
                        MathContext.DECIMAL64).stripTrailingZeros();
                return amount.scale() < 0 ? amount.setScale(0) : amount;
            }
        }

        record PathValue() implements FieldType {
        }

        record Id() implements FieldType {
        }

        /** @param unique a set */
        record ListOf(FieldType element, boolean unique) implements FieldType {
            @Override
            public boolean holds(Predicate<FieldSchema> rule) {
                return element.holds(rule);
            }
        }

        /** a record within the record; name: its simple name, which {@link SameAs} refers to */
        record Group(String name, List<FieldSchema> fields) implements FieldType {
            public Group {
                fields = List.copyOf(fields);
            }

            @Override
            public boolean holds(Predicate<FieldSchema> rule) {
                return fields.stream().anyMatch(field -> field.holds(rule));
            }
        }

        /**
         * a record of the same type as an enclosing {@link Group} — a tree, e.g. a folder of the favorites. Holds
         * nothing of its own: its fields are those of that group, asked there.
         */
        record SameAs(String name) implements FieldType {
        }
    }

    /** The description of a settings record (or the parameters of an action) */
    public static SettingsSchema of(Class<? extends Record> type) {
        SettingsSchema known = CACHE.get(type);
        if (known != null) return known;
        SettingsSchema schema = new SettingsSchema(type, fieldsOf(type, new ArrayDeque<>(List.of(type))));
        CACHE.put(type, schema);
        return schema;
    }

    /** The field of the key, or of a path through the records within ({@code audio.bass}) */
    public Optional<FieldSchema> field(String path) {
        List<FieldSchema> level = fields;
        FieldSchema found = null;
        for (String key : path.split("\\.", -1)) {
            if (level == null) return Optional.empty();
            found = level.stream().filter(field -> field.key().equals(key)).findFirst().orElse(null);
            if (found == null) return Optional.empty();
            level = found.type() instanceof FieldType.Group group ? group.fields() : null;
        }
        return Optional.ofNullable(found);
    }

    /**
     * The schema with only the fields the rule keeps, given their path ({@code audio.bass}); a record within keeps the
     * fields the rule keeps in it, and goes when none is left.
     */
    public SettingsSchema filtered(BiPredicate<String, FieldSchema> keep) {
        return new SettingsSchema(type, filtered(fields, "", keep));
    }

    private static List<FieldSchema> filtered(List<FieldSchema> fields, String prefix, BiPredicate<String, FieldSchema> keep) {
        List<FieldSchema> kept = new ArrayList<>();
        for (FieldSchema field : fields) {
            String path = prefix + field.key();
            if (!keep.test(path, field)) continue;
            if (field.type() instanceof FieldType.Group group) {
                List<FieldSchema> inner = filtered(group.fields(), path + ".", keep);
                if (inner.isEmpty()) continue;
                kept.add(field.withType(new FieldType.Group(group.name(), inner)));
            } else {
                kept.add(field);
            }
        }
        return kept;
    }

    /** The schema with the field of the path changed, e.g. narrower limits or the options of a form */
    public SettingsSchema refined(String path, UnaryOperator<FieldSchema> change) {
        if (field(path).isEmpty()) throw new IllegalArgumentException(type.getSimpleName() + " has no field " + path);
        return new SettingsSchema(type, refined(fields, path.split("\\."), 0, change));
    }

    private static List<FieldSchema> refined(List<FieldSchema> fields, String[] path, int depth,
                                             UnaryOperator<FieldSchema> change) {
        List<FieldSchema> result = new ArrayList<>();
        for (FieldSchema field : fields) {
            if (!field.key().equals(path[depth])) {
                result.add(field);
            } else if (depth == path.length - 1) {
                result.add(change.apply(field));
            } else {
                FieldType.Group group = (FieldType.Group) field.type();
                result.add(field.withType(new FieldType.Group(group.name(),
                        refined(group.fields(), path, depth + 1, change))));
            }
        }
        return result;
    }

    /** @param enclosing the records on the way here, the innermost first: one of them again is a {@link FieldType.SameAs} */
    private static List<FieldSchema> fieldsOf(Class<?> type, Deque<Class<?>> enclosing) {
        List<FieldSchema> fields = new ArrayList<>();
        for (RecordComponent component : type.getRecordComponents()) fields.add(field(type, component, enclosing));
        return fields;
    }

    private static FieldSchema field(Class<?> owner, RecordComponent component, Deque<Class<?>> enclosing) {
        // the constraints of the value: on the field, and for an optional value on its content
        // (Optional<@Pattern(…) String>, which is what Bean Validation checks)
        List<AnnotatedElement> constraints = new ArrayList<>(List.of(declaredField(owner, component.getName())));
        Type type = component.getGenericType();
        boolean optional = false;
        if (type instanceof ParameterizedType parameterized && parameterized.getRawType() == Optional.class) {
            optional = true;
            type = parameterized.getActualTypeArguments()[0];
            constraints.add(((AnnotatedParameterizedType) component.getAnnotatedType()).getAnnotatedActualTypeArguments()[0]);
        } else if (type == OptionalInt.class) {
            optional = true;
        }
        Label label = component.getAnnotation(Label.class);
        Help help = component.getAnnotation(Help.class);
        ChoicesFrom choices = component.getAnnotation(ChoicesFrom.class);
        ChangedBy changedBy = component.getAnnotation(ChangedBy.class);
        NoneLabel none = component.getAnnotation(NoneLabel.class);
        InUnit unit = component.getAnnotation(InUnit.class);
        String where = owner.getSimpleName() + "." + component.getName();
        if (none != null && !optional) throw new IllegalArgumentException(where + " is not optional: no @NoneLabel");
        return new FieldSchema(component.getName(),
                Optional.ofNullable(label).map(Label::value), Optional.ofNullable(help).map(Help::value),
                type(type, constraints, unit == null ? ChronoUnit.SECONDS : unit.value(), where, enclosing), optional,
                component.isAnnotationPresent(Hidden.class), component.isAnnotationPresent(Secret.class),
                Optional.ofNullable(choices).map(ChoicesFrom::value),
                Optional.ofNullable(changedBy).map(by -> new Actions(by.add(), by.remove())), List.of(),
                Optional.ofNullable(none).map(NoneLabel::value));
    }

    /** @param constraints where the constraints of the value stand; none for the entries of a list */
    private static FieldType type(Type type, List<AnnotatedElement> constraints, ChronoUnit unit, String where,
                                  Deque<Class<?>> enclosing) {
        if (type instanceof ParameterizedType parameterized
                && (parameterized.getRawType() == List.class || parameterized.getRawType() == Set.class)) {
            return new FieldType.ListOf(type(parameterized.getActualTypeArguments()[0], List.of(), ChronoUnit.SECONDS,
                    where, enclosing), parameterized.getRawType() == Set.class);
        }
        if (!(type instanceof Class<?> c)) throw new IllegalArgumentException(where + ": " + type + " is not a settings type");
        if (c == boolean.class || c == Boolean.class) return new FieldType.Bool();
        if (c == int.class || c == Integer.class || c == long.class || c == Long.class || c == OptionalInt.class)
            return new FieldType.Number(true, min(constraints), max(constraints));
        if (c == double.class || c == Double.class) return new FieldType.Number(false, min(constraints), max(constraints));
        if (c == String.class) {
            boolean required = constraint(constraints, NotBlank.class).isPresent();
            Optional<String> pattern = constraint(constraints, Pattern.class).map(Pattern::regexp);
            OptionalInt maxLength = constraint(constraints, Size.class).map(size -> OptionalInt.of(size.max()))
                    .orElse(OptionalInt.empty());
            return new FieldType.Text(required, pattern, maxLength);
        }
        if (c.isEnum()) return new FieldType.Choice(constants(c));
        if (c == LocalTime.class) return new FieldType.TimeOfDay();
        if (c == LocalDate.class) return new FieldType.Date();
        if (c == Instant.class) return new FieldType.Timestamp();
        if (c == Duration.class) {
            FieldType.DurationValue inUnit = new FieldType.DurationValue(Optional.empty(), Optional.empty(), unit);
            return new FieldType.DurationValue(durationMin(constraints).map(inUnit::amount),
                    durationMax(constraints).map(inUnit::amount), unit);
        }
        if (c == Path.class) return new FieldType.PathValue();
        if (c == UUID.class) return new FieldType.Id();
        if (c.isRecord()) {
            if (enclosing.contains(c)) return new FieldType.SameAs(c.getSimpleName());
            enclosing.push(c);
            try {
                return new FieldType.Group(c.getSimpleName(), fieldsOf(c, enclosing));
            } finally {
                enclosing.pop();
            }
        }
        throw new IllegalArgumentException(where + ": " + c.getName() + " is not a settings type");
    }

    /** the constants of an enum by name, each with the {@link Label} it carries */
    private static List<Option> constants(Class<?> type) {
        return Arrays.stream(type.getEnumConstants()).map(constant -> {
            String name = ((Enum<?>) constant).name();
            Label label = declaredField(type, name).getAnnotation(Label.class);
            return label == null ? Option.of(name) : Option.token(name, label.value());
        }).toList();
    }

    private static <A extends Annotation> Optional<A> constraint(List<AnnotatedElement> on, Class<A> type) {
        return on.stream().map(element -> element.getAnnotation(type)).filter(Objects::nonNull).findFirst();
    }

    private static Optional<BigDecimal> min(List<AnnotatedElement> constraints) {
        return constraint(constraints, Min.class).map(min -> BigDecimal.valueOf(min.value()))
                .or(() -> constraint(constraints, DecimalMin.class).map(min -> new BigDecimal(min.value())));
    }

    private static Optional<BigDecimal> max(List<AnnotatedElement> constraints) {
        return constraint(constraints, Max.class).map(max -> BigDecimal.valueOf(max.value()))
                .or(() -> constraint(constraints, DecimalMax.class).map(max -> new BigDecimal(max.value())));
    }

    private static Optional<Duration> durationMin(List<AnnotatedElement> constraints) {
        return constraint(constraints, DurationMin.class).map(min -> Duration.ofDays(min.days()).plusHours(min.hours())
                .plusMinutes(min.minutes()).plusSeconds(min.seconds()).plusMillis(min.millis()).plusNanos(min.nanos()));
    }

    private static Optional<Duration> durationMax(List<AnnotatedElement> constraints) {
        return constraint(constraints, DurationMax.class).map(max -> Duration.ofDays(max.days()).plusHours(max.hours())
                .plusMinutes(max.minutes()).plusSeconds(max.seconds()).plusMillis(max.millis()).plusNanos(max.nanos()));
    }

    /** a duration in seconds, whole seconds without a fraction */
    public static BigDecimal seconds(Duration duration) {
        BigDecimal seconds = BigDecimal.valueOf(duration.getSeconds());
        return duration.getNano() == 0 ? seconds
                : seconds.add(BigDecimal.valueOf(duration.getNano(), 9)).stripTrailingZeros();
    }

    private static Field declaredField(Class<?> owner, String name) {
        try {
            return owner.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }
}
