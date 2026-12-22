package net.haraldkreuzer.jslimserver.core.settings;

import java.util.function.Supplier;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Path;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Option;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.lang.annotation.Annotation;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Settings and action parameters as clients see and send them: the values without
 * what is hidden and with the secrets only as "set or not"; values from strings ({@code key:value} of a request) into
 * the record, with the same conversion as the settings files and an error per field.
 * <p>
 * A value from a client is a string: {@code 1}/{@code 0} or {@code true}/{@code false} for a switch, a list as
 * {@code a,b,c} or in YAML flow form {@code [a, "b,c"]}, a record within the record as {@code {key: value}} with only
 * the keys that change (the others keep their values; a key the record does not have is an error), an empty
 * string for "none" of an optional value; everything else as the settings files write it (09:00, PT3S, enum names).
 * The key may be a path into the records within ({@code audio.bass:3}): then only that value changes.
 * <p>
 * An error is a {@link Problem}: a string token with its arguments, which the protocol translates for the client.
 */
@Component
public class SettingsValues {

    /** Why a value of a client is not taken: a string token of core.i18n and the arguments of its text */
    public record Problem(String token, List<Object> args) {
        public Problem {
            args = List.copyOf(args);
        }

        public static Problem of(String token, Object... args) {
            return new Problem(token, Arrays.asList(args));
        }
    }

    /** A value read from a client, or the reasons why not, per field */
    public sealed interface Outcome<T> {
        /** the reasons by key; none for a valid value */
        Map<String, Problem> errors();

        /** the value; for an invalid one an error of the caller, who knew it could not be (like Optional) */
        T orElseThrow();

        record Valid<T>(T value) implements Outcome<T> {
            @Override
            public Map<String, Problem> errors() {
                return Map.of();
            }

            @Override
            public T orElseThrow() {
                return value;
            }
        }

        record Invalid<T>(Map<String, Problem> errors) implements Outcome<T> {
            public Invalid {
                errors = Map.copyOf(errors);
            }

            @Override
            public T orElseThrow() {
                throw new IllegalStateException("invalid: " + errors);
            }
        }
    }

    static final String UNKNOWN = "SETTINGS_ERROR_UNKNOWN";
    static final String UNKNOWN_KEY = "SETTINGS_ERROR_UNKNOWN_KEY";
    static final String PROTECTED = "SETTINGS_ERROR_PROTECTED";
    static final String INVALID = "SETTINGS_ERROR_VALUE";
    static final String MISSING = "SETTINGS_ERROR_MISSING";
    public static final String MIN = "SETTINGS_ERROR_MIN";
    public static final String MAX = "SETTINGS_ERROR_MAX";
    static final String CHOICE = "SETTINGS_ERROR_CHOICE";
    static final String REQUIRED = "SETTINGS_ERROR_REQUIRED";
    static final String PATTERN = "SETTINGS_ERROR_PATTERN";
    static final String SIZE = "SETTINGS_ERROR_SIZE";
    static final String TEXT = "SETTINGS_ERROR_TEXT";

    private final YAMLMapper mapper = SettingsFiles.mapper();
    private final Validator validator;

    public SettingsValues(Validator validator) {
        this.validator = validator;
    }

    /** The values a client may see: hidden fields left out, a secret only as {@code {set: 1}} or {@code {set: 0}} */
    public Map<String, Object> visible(Record value) {
        return visible(SettingsSchema.of(value.getClass()), value);
    }

    /**
     * The values of the fields the schema describes, e.g. those a form offers: hidden fields and fields it does not
     * have left out, a secret only as {@code {set: 1}} or {@code {set: 0}}
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> visible(SettingsSchema schema, Record value) {
        ObjectNode tree = mapper.valueToTree(value);
        strip(tree, schema.fields(), new HashMap<>());
        return mapper.convertValue(tree, Map.class);
    }

    /** @param groups the records met on the way, by name — a {@link FieldType.SameAs} is one of them again (a tree) */
    private void strip(ObjectNode tree, List<FieldSchema> fields, Map<String, List<FieldSchema>> groups) {
        Set<String> described = new HashSet<>();
        fields.forEach(field -> described.add(field.key()));
        List<String> undescribed = new ArrayList<>();
        for (String name : tree.propertyNames()) if (!described.contains(name)) undescribed.add(name);
        undescribed.forEach(tree::remove);
        for (FieldSchema field : fields) {
            if (field.hidden()) {
                tree.remove(field.key());
            } else if (field.secret()) {
                JsonNode secret = tree.get(field.key());
                boolean set = secret != null && !secret.isNull() && !(secret.isString() && secret.asString().isEmpty());
                tree.set(field.key(), mapper.createObjectNode().put("set", set ? 1 : 0));
            } else {
                FieldType type = field.type() instanceof FieldType.ListOf list ? list.element() : field.type();
                List<FieldSchema> inner = switch (type) {
                    case FieldType.Group group -> {
                        groups.put(group.name(), group.fields());
                        yield group.fields();
                    }
                    case FieldType.SameAs same -> groups.get(same.name());
                    default -> null;
                };
                if (inner == null) continue;
                JsonNode value = tree.get(field.key());
                if (value instanceof ObjectNode record) strip(record, inner, groups);
                else if (value instanceof ArrayNode list) {
                    for (JsonNode entry : list) if (entry instanceof ObjectNode record) strip(record, inner, groups);
                }
            }
        }
    }

    /**
     * The changes of a client as a change for the store ({@code SettingsStore.tryUpdate}): laid over the settings as
     * they are when the store takes them, so a change of another field in the meantime stays
     */
    public <T extends Record> Function<T, Outcome<T>> change(Map<String, String> changes) {
        return current -> changed(current, changes);
    }

    /** {@link #change(Map)} with the schema of a form */
    public <T extends Record> Function<T, Outcome<T>> change(SettingsSchema schema, Map<String, String> changes) {
        return current -> changed(schema, current, changes);
    }

    /** {@link #changed(SettingsSchema, Record, Map)} with the description of the record's type */
    public <T extends Record> Outcome<T> changed(T current, Map<String, String> changes) {
        return changed(SettingsSchema.of(current.getClass()), current, changes);
    }

    /**
     * The settings with changes of a client, by key or path ({@code audio.bass}). Only fields the schema describes and
     * a user changes directly: not hidden, no secret, not changed by actions. A record within, sent as a whole, is laid
     * over the current one: the keys it holds must be such fields too; a list is a whole value and must hold none of
     * them at any depth. A value outside the options or limits of the schema is an error. The constraints of Bean
     * Validation are checked by the store when it takes the value.
     */
    public <T extends Record> Outcome<T> changed(SettingsSchema schema, T current, Map<String, String> changes) {
        ObjectNode tree = mapper.valueToTree(current);
        Map<String, Problem> errors = new LinkedHashMap<>();
        changes.forEach((path, raw) -> change(schema, current.getClass(), tree, path, raw)
                .ifPresent(problem -> errors.put(path, problem)));
        if (!errors.isEmpty()) return new Outcome.Invalid<>(errors);
        @SuppressWarnings("unchecked")
        Class<T> type = (Class<T>) current.getClass();
        T changed = mapper.treeToValue(tree, type);
        // the rules beyond the limits of a field (a rule of the record), at the key sent that they concern
        Map<String, Problem> violations = violations(validator.validate(changed), changes.keySet());
        return violations.isEmpty() ? new Outcome.Valid<>(changed) : new Outcome.Invalid<>(violations);
    }

    /** Sets the value of the path in the tree; or the problem, and the tree stays */
    private Optional<Problem> change(SettingsSchema schema, Class<?> type, ObjectNode tree, String path, String raw) {
        String[] keys = path.split("\\.", -1);
        List<FieldSchema> fields = schema.fields();
        ObjectNode parent = tree;
        Class<?> owner = type;
        FieldSchema field = null;
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            field = fields == null ? null : fields.stream().filter(f -> f.key().equals(key)).findFirst().orElse(null);
            if (field == null) return Optional.of(Problem.of(UNKNOWN));
            if (field.isProtected()) return Optional.of(Problem.of(PROTECTED));
            if (i < keys.length - 1) {
                if (!(field.type() instanceof FieldType.Group group) || !(parent.get(key) instanceof ObjectNode inner))
                    return Optional.of(Problem.of(UNKNOWN));
                fields = group.fields();
                parent = inner;
                owner = component(owner, key).getType();
            }
        }
        JsonNode node;
        try {
            node = node(field, raw);
            if (field.type() instanceof FieldType.Group group && node instanceof ObjectNode sent
                    && parent.get(field.key()) instanceof ObjectNode now) {
                Optional<Problem> problem = sentKeys(sent, group.fields(), path + ".");
                if (problem.isPresent()) return problem;
                node = laidOver(now, sent, group.fields());
            } else if (field.holdsProtected()) {
                return Optional.of(Problem.of(PROTECTED));
            }
            mapper.treeToValue(node, javaType(owner, field.key()));
        } catch (JacksonException | IllegalArgumentException e) {
            return Optional.of(Problem.of(INVALID, raw));
        }
        Optional<Problem> outside = outside(field, node);
        if (outside.isPresent()) return outside;
        parent.set(field.key(), node);
        return Optional.empty();
    }

    /**
     * The keys a client sent in a record, at any depth: each one a field of the record a client may set; the first one
     * that is not, as a problem
     */
    private static Optional<Problem> sentKeys(ObjectNode sent, List<FieldSchema> fields, String prefix) {
        for (String name : sent.propertyNames()) {
            FieldSchema field = fields.stream().filter(f -> f.key().equals(name)).findFirst().orElse(null);
            if (field == null) return Optional.of(Problem.of(UNKNOWN_KEY, prefix + name));
            if (field.type() instanceof FieldType.Group group && sent.get(name) instanceof ObjectNode inner) {
                if (field.isProtected()) return Optional.of(Problem.of(PROTECTED));
                Optional<Problem> problem = sentKeys(inner, group.fields(), prefix + name + ".");
                if (problem.isPresent()) return problem;
            } else if (field.holdsProtected()) {
                return Optional.of(Problem.of(PROTECTED));
            }
        }
        return Optional.empty();
    }

    /**
     * A value outside what the schema offers: not one of its options, beyond its limits; in a record (or a list of
     * records) each field in it, at any depth
     */
    private static Optional<Problem> outside(FieldSchema field, JsonNode node) {
        if (node == null || node.isNull()) return Optional.empty();
        FieldType type = field.type() instanceof FieldType.ListOf list ? list.element() : field.type();
        if (type instanceof FieldType.Group group) {
            List<JsonNode> records = new ArrayList<>();
            if (node instanceof ArrayNode list) list.forEach(records::add);
            else records.add(node);
            for (JsonNode record : records) {
                for (FieldSchema inner : group.fields()) {
                    Optional<Problem> problem = outside(inner, record.get(inner.key()));
                    if (problem.isPresent()) return problem;
                }
            }
            return Optional.empty();
        }
        if (!field.options().isEmpty()) {
            List<String> offered = field.options().stream().map(Option::value).toList();
            List<JsonNode> values = new ArrayList<>();
            if (node instanceof ArrayNode list) list.forEach(values::add);
            else values.add(node);
            for (JsonNode value : values)
                if (!offered.contains(text(value))) return Optional.of(Problem.of(CHOICE));
        }
        try {
            switch (field.type()) {
                case FieldType.Number number -> {
                    BigDecimal value = new BigDecimal(text(node));
                    if (number.min().isPresent() && value.compareTo(number.min().get()) < 0)
                        return Optional.of(Problem.of(MIN, number.min().get().toPlainString()));
                    if (number.max().isPresent() && value.compareTo(number.max().get()) > 0)
                        return Optional.of(Problem.of(MAX, number.max().get().toPlainString()));
                }
                case FieldType.DurationValue duration -> {
                    BigDecimal value = duration.amount(Duration.parse(text(node)));
                    if (duration.min().isPresent() && value.compareTo(duration.min().get()) < 0)
                        return Optional.of(Problem.of(MIN, duration.min().get().toPlainString()));
                    if (duration.max().isPresent() && value.compareTo(duration.max().get()) > 0)
                        return Optional.of(Problem.of(MAX, duration.max().get().toPlainString()));
                }
                default -> {
                }
            }
        } catch (NumberFormatException | DateTimeParseException e) {
            // its conversion decides; checked before
        }
        return Optional.empty();
    }

    /** a value as a client sends it: a text as it is, a switch as true/false, a number as its digits */
    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : node.toString();
    }

    /**
     * The parameters of an action from the {@code key:value} of a request, each checked on its own — missing, of the
     * wrong type, against its Bean Validation constraints — so that a client gets an error at every field at once.
     * Keys that are not parameters are ignored; an optional parameter that is missing is empty.
     */
    public <P extends Record> Outcome<P> parameters(Class<P> type, Map<String, String> raw) {
        SettingsSchema schema = SettingsSchema.of(type);
        ObjectNode tree = mapper.createObjectNode();
        Map<String, Problem> errors = new LinkedHashMap<>();
        for (FieldSchema field : schema.fields()) {
            String value = raw.get(field.key());
            if (value == null) {
                if (field.optional()) tree.set(field.key(), NullNode.getInstance());
                else errors.put(field.key(), Problem.of(MISSING));
                continue;
            }
            JsonNode node;
            try {
                node = node(field, value);
                Object converted = mapper.treeToValue(node, javaType(type, field.key()));
                validator.validateValue(type, field.key(), converted).stream().findFirst()
                        .ifPresent(violation -> errors.put(field.key(), problem(violation)));
            } catch (JacksonException | IllegalArgumentException e) {
                errors.put(field.key(), Problem.of(INVALID, value));
                continue;
            }
            tree.set(field.key(), node);
        }
        if (!errors.isEmpty()) return new Outcome.Invalid<>(errors);
        P value;
        try {
            value = mapper.treeToValue(tree, type);
        } catch (JacksonException e) {
            return new Outcome.Invalid<>(Map.of("", Problem.of(INVALID, "")));
        }
        Map<String, Problem> violations = violations(validator.validate(value));
        return violations.isEmpty() ? new Outcome.Valid<>(value) : new Outcome.Invalid<>(violations);
    }

    /** The violations by the first field of their path (e.g. accounts[0].username → accounts) */
    public static Map<String, Problem> violations(Set<? extends ConstraintViolation<?>> violations) {
        Map<String, Problem> byField = new LinkedHashMap<>();
        for (ConstraintViolation<?> violation : violations) {
            Iterator<Path.Node> nodes = violation.getPropertyPath().iterator();
            String key = nodes.hasNext() ? String.valueOf(nodes.next().getName()) : "";
            byField.putIfAbsent(key, problem(violation));
        }
        return byField;
    }

    /**
     * The violations by the key a client sent that they concern: the one whose path shares the most with the path of
     * the violation (library.folders for library.eachFolderAbsolute), else the first one sent
     */
    public static Map<String, Problem> violations(Set<? extends ConstraintViolation<?>> violations,
                                                  Collection<String> sent) {
        Map<String, Problem> byKey = new LinkedHashMap<>();
        for (ConstraintViolation<?> violation : violations) {
            List<String> path = path(violation);
            String best = null;
            int bestShared = -1;
            for (String key : sent) {
                String[] keys = key.split("\\.");
                int shared = 0;
                while (shared < keys.length && shared < path.size() && keys[shared].equals(path.get(shared))) shared++;
                if (shared > bestShared) {
                    best = key;
                    bestShared = shared;
                }
            }
            byKey.putIfAbsent(best != null ? best : String.join(".", path), problem(violation));
        }
        return byKey;
    }

    /** The violations of a record by the path of the field they concern (audio.volume), "" for a rule of the record */
    public static Map<String, Problem> violationsByPath(Set<? extends ConstraintViolation<?>> violations) {
        Map<String, Problem> byPath = new LinkedHashMap<>();
        for (ConstraintViolation<?> violation : violations)
            byPath.putIfAbsent(String.join(".", path(violation)), problem(violation));
        return byPath;
    }

    /**
     * The value converted from the form a client or a device sent it in, by a conversion that refuses a value it does
     * not take with an IllegalArgumentException (as a parser does): a refused one as the problem of the key.
     */
    public static <T> Outcome<T> converted(String key, Object raw, Supplier<T> conversion) {
        try {
            return new Outcome.Valid<>(conversion.get());
        } catch (IllegalArgumentException e) {
            return new Outcome.Invalid<>(Map.of(key, Problem.of(INVALID, String.valueOf(raw))));
        }
    }

    /** the names of the fields from the record to the one a violation concerns */
    private static List<String> path(ConstraintViolation<?> violation) {
        List<String> path = new ArrayList<>();
        violation.getPropertyPath().forEach(node -> {
            if (node.getName() != null) path.add(node.getName());
        });
        return path;
    }

    /**
     * A violation as a problem: the usual constraints by their kind and limit; any other (a rule of the record,
     * {@code @AssertTrue}) by its message, which is a string token, or else shown as it is
     */
    static Problem problem(ConstraintViolation<?> violation) {
        Annotation annotation = violation.getConstraintDescriptor().getAnnotation();
        return switch (annotation) {
            case Min min -> Problem.of(MIN, String.valueOf(min.value()));
            case Max max -> Problem.of(MAX, String.valueOf(max.value()));
            case DecimalMin min -> Problem.of(MIN, min.value());
            case DecimalMax max -> Problem.of(MAX, max.value());
            case DurationMin min -> Problem.of(MIN, SettingsSchema.seconds(Duration.ofDays(min.days())
                    .plusHours(min.hours()).plusMinutes(min.minutes()).plusSeconds(min.seconds())
                    .plusMillis(min.millis()).plusNanos(min.nanos())).toPlainString());
            case DurationMax max -> Problem.of(MAX, SettingsSchema.seconds(Duration.ofDays(max.days())
                    .plusHours(max.hours()).plusMinutes(max.minutes()).plusSeconds(max.seconds())
                    .plusMillis(max.millis()).plusNanos(max.nanos())).toPlainString());
            case NotBlank n -> Problem.of(REQUIRED);
            case NotNull n -> Problem.of(REQUIRED);
            case NotEmpty n -> Problem.of(REQUIRED);
            case Pattern p -> Problem.of(PATTERN);
            case Size size -> Problem.of(SIZE, String.valueOf(size.max()));
            default -> violation.getMessage().matches("[A-Z][A-Z0-9_]*") ? Problem.of(violation.getMessage())
                    : Problem.of(TEXT, violation.getMessage());
        };
    }

    /**
     * The record a client sent laid over the current one: each value sent takes the place of the current one, a record
     * within is laid over its own the same way; what is not sent stays. A list is a whole value, its entries have no
     * identity to lay them over.
     */
    private static ObjectNode laidOver(ObjectNode current, ObjectNode sent, List<FieldSchema> fields) {
        ObjectNode result = current.deepCopy();
        for (FieldSchema field : fields) {
            JsonNode value = sent.get(field.key());
            if (value == null) continue;
            if (field.type() instanceof FieldType.Group group && value instanceof ObjectNode inner
                    && result.get(field.key()) instanceof ObjectNode own) {
                result.set(field.key(), laidOver(own, inner, group.fields()));
            } else {
                result.set(field.key(), value);
            }
        }
        return result;
    }

    private static RecordComponent component(Class<?> owner, String key) {
        return Arrays.stream(owner.getRecordComponents()).filter(c -> c.getName().equals(key)).findFirst().orElseThrow();
    }

    private JavaType javaType(Class<?> owner, String key) {
        return mapper.getTypeFactory().constructType(component(owner, key).getGenericType());
    }

    private JsonNode node(FieldSchema field, String raw) {
        if (field.optional() && raw.isEmpty()) return NullNode.getInstance();
        return switch (field.type()) {
            case FieldType.Bool b -> switch (raw) {
                case "1", "true" -> BooleanNode.TRUE;
                case "0", "false" -> BooleanNode.FALSE;
                default -> throw new IllegalArgumentException("not a switch: " + raw);
            };
            case FieldType.ListOf list -> {
                if (raw.isBlank()) yield mapper.createArrayNode();
                if (raw.trim().startsWith("[")) yield mapper.readTree(raw);
                ArrayNode array = mapper.createArrayNode();
                for (String part : raw.split(",")) if (!part.isBlank()) array.add(part.trim());
                yield array;
            }
            case FieldType.Group group -> {
                if (!raw.trim().startsWith("{")) throw new IllegalArgumentException("not a record: " + raw);
                yield mapper.readTree(raw);
            }
            default -> StringNode.valueOf(raw);
        };
    }
}
