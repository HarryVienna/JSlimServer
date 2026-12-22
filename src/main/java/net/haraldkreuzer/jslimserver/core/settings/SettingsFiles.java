package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.util.AtomicFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.cfg.MapperConfig;
import tools.jackson.databind.introspect.AnnotatedMember;
import tools.jackson.databind.introspect.AnnotatedMethod;
import tools.jackson.databind.introspect.JacksonAnnotationIntrospector;
import tools.jackson.databind.deser.std.FromStringDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ser.std.StdScalarSerializer;
import tools.jackson.databind.ser.std.StdSerializer;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads and writes the YAML file of one area: the file is laid over the defaults
 * value by value — a missing key keeps its default, an unknown key is skipped, an invalid value falls back to its
 * default (each with a warning; the server starts in any case). Written atomically: a temporary file, then a move.
 */
class SettingsFiles {

    private static final Logger log = LoggerFactory.getLogger(SettingsFiles.class);

    /** The key of the player's id in a player's file; it counts when the file is loaded. */
    static final String ID = "id";

    /** Rounds of resetting invalid values before the defaults are used as a whole (each round fixes at least one). */
    private static final int MAX_RESETS = 20;

    private final YAMLMapper mapper = mapper();

    /** The mapper of the settings files — also the one that turns values of clients into settings (SettingsValues) */
    static YAMLMapper mapper() {
        return YAMLMapper.builder()
                .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
                .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
                .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                // settings have no nulls: a key missing in a record is an error, not null — the loader adds what it
                // can (the defaults, withNewKeys), a value with a key it cannot add is invalid
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .annotationIntrospector(new ComponentsOnly())
                .addModule(new SimpleModule("settings")
                        .addSerializer(Path.class, new PathSerializer())
                        .addDeserializer(Path.class, new PathDeserializer())
                        .addSerializer(Set.class, new SortedSetSerializer()))
                .build();
    }

    private final Validator validator;

    SettingsFiles(Validator validator) {
        this.validator = validator;
    }

    /** The settings in the file over the defaults; the defaults if there is no file or it cannot be used. */
    <T extends Record> T load(Path file, Class<T> type, T defaults, PlayerId player) {
        if (!Files.exists(file)) return defaults;
        JsonNode tree;
        try {
            tree = mapper.readTree(file);
        } catch (JacksonException e) {
            log.warn("Settings {}: not readable ({}), using the defaults", file, e.getOriginalMessage());
            return defaults;
        }
        if (tree == null || !tree.isObject()) {
            if (tree != null && !tree.isMissingNode())
                log.warn("Settings {}: not a YAML mapping, using the defaults", file);
            return defaults;
        }
        ObjectNode values = (ObjectNode) tree;
        if (player != null) {
            JsonNode id = values.remove(ID);
            if (id == null || !belongsTo(id, player)) {
                log.warn("Settings {}: id {} does not belong to player {}, skipping the file", file, id, player);
                return defaults;
            }
        }
        List<String> unknown = unknownKeys(values, type);
        if (!unknown.isEmpty())
            log.warn("Settings {}: unknown keys {}, skipped", file, String.join(", ", unknown));
        ObjectNode merged = merge(type, mapper.valueToTree(defaults), values, file, "");
        return validated(file, type, defaults, merged);
    }

    /**
     * The file is a readable mapping that lacks a key of the record (a section added since it was written, a key
     * deleted by hand): its loaded value is written back at once, so that a default made at random — the server's id —
     * stays the same from the first start on. An unreadable file, or one of another player, is left as it is.
     */
    boolean lacksKeys(Path file, Class<? extends Record> type, PlayerId player) {
        try {
            JsonNode tree = mapper.readTree(file);
            if (tree == null || !tree.isObject()) return false;
            if (player != null && !belongsTo(tree.path(ID), player)) return false;
            return lacksKeys(tree, type);
        } catch (JacksonException e) {
            return false;
        }
    }

    /** The id written in the file is the player's (the file is read from outside: any text may stand there) */
    private static boolean belongsTo(JsonNode id, PlayerId player) {
        String written = id.asString("");
        return PlayerId.isValid(written) && PlayerId.of(written).equals(player);
    }

    /**
     * A key is missing that loading adds: a component of the record or of a record within (it gets its default), or a
     * key {@link #withNewKeys} adds to an entry of a list, when the value is readable then. A key that loading cannot
     * add (a text in an entry of a list) makes that value invalid instead; it does not make the file written, so that
     * its values are not replaced by the default.
     */
    private boolean lacksKeys(JsonNode values, Class<?> type) {
        for (RecordComponent component : type.getRecordComponents()) {
            JsonNode value = values.get(component.getName());
            if (value == null) return true;
            if (component.getType().isRecord()) {
                if (value.isObject() && lacksKeys(value, component.getType())) return true;
                continue;
            }
            JsonNode filled = withNewKeys(value, component.getGenericType());
            if (!filled.equals(value) && readable(filled, component.getGenericType())) return true;
        }
        return false;
    }

    private boolean readable(JsonNode value, Type type) {
        try {
            mapper.treeToValue(value, mapper.constructType(type));
            return true;
        } catch (JacksonException e) {
            return false;
        }
    }

    /**
     * The keys of a value of the file that its type does not have, at any depth: of a record, of a record within, of
     * the records in the entries of a list or a set, in an optional value — as paths ({@code items[0].folder}). They
     * are skipped when the value is read.
     */
    static List<String> unknownKeys(JsonNode value, Type type) {
        List<String> unknown = new ArrayList<>();
        unknownKeys(value, type, "", unknown);
        return unknown;
    }

    private static void unknownKeys(JsonNode value, Type type, String path, List<String> unknown) {
        if (type instanceof ParameterizedType parameterized) {
            Type inner = parameterized.getActualTypeArguments()[0];
            if (parameterized.getRawType() == Optional.class) {
                unknownKeys(value, inner, path, unknown);
            } else if ((parameterized.getRawType() == List.class || parameterized.getRawType() == Set.class)
                    && value instanceof ArrayNode list) {
                for (int i = 0; i < list.size(); i++) unknownKeys(list.get(i), inner, path + "[" + i + "]", unknown);
            }
            return;
        }
        if (!(type instanceof Class<?> c) || !c.isRecord() || !(value instanceof ObjectNode record)) return;
        Map<String, RecordComponent> components = Arrays.stream(c.getRecordComponents())
                .collect(Collectors.toMap(RecordComponent::getName, component -> component));
        for (String name : record.propertyNames()) {
            String key = path.isEmpty() ? name : path + "." + name;
            RecordComponent component = components.get(name);
            if (component == null) unknown.add(key);
            else unknownKeys(record.get(name), component.getGenericType(), key, unknown);
        }
    }

    /** The defaults' tree with each valid value of the file in place of its default. */
    private ObjectNode merge(Class<?> type, ObjectNode defaults, JsonNode values, Path file, String prefix) {
        ObjectNode merged = defaults.deepCopy();
        for (RecordComponent component : type.getRecordComponents()) {
            String name = component.getName();
            JsonNode value = values.get(name);
            if (value == null) continue;
            if (component.getType().isRecord()) {
                if (value.isObject()) {
                    merged.set(name, merge(component.getType(), (ObjectNode) defaults.get(name), value, file,
                            prefix + name + "."));
                } else {
                    invalid(file, prefix + name, value, "not a mapping", defaults.get(name), secret(component));
                }
                continue;
            }
            try {
                value = withNewKeys(value, component.getGenericType());
                mapper.treeToValue(value, mapper.constructType(component.getGenericType()));
                merged.set(name, value);
            } catch (JacksonException e) {
                String typeName = component.getGenericType().getTypeName().replaceAll("[\\w$]+[.$]", "");
                invalid(file, prefix + name, value, "not of type " + typeName, defaults.get(name),
                        secret(component));
            }
        }
        return merged;
    }

    /**
     * A value of the file with the keys added since it was written, at any depth below a value that has no defaults of
     * its own — the records in the entries of a list, in an optional list, in a record within such an entry (e.g. the
     * scrobbler's queue when QueuedTrack got "loved"). A new key gets its {@link #emptyValue}; a key without one (a
     * text, a time) stays missing and makes the entry invalid. Values that are there are left as they are, the order
     * of a list too. The value itself when nothing is missing.
     */
    static JsonNode withNewKeys(JsonNode value, Type type) {
        if (type instanceof ParameterizedType parameterized) {
            Type inner = parameterized.getActualTypeArguments()[0];
            if (parameterized.getRawType() == Optional.class) return value.isNull() ? value : withNewKeys(value, inner);
            if ((parameterized.getRawType() == List.class || parameterized.getRawType() == Set.class)
                    && value instanceof ArrayNode list) {
                ArrayNode filled = list.arrayNode();
                for (JsonNode entry : list) filled.add(withNewKeys(entry, inner));
                return filled.equals(list) ? value : filled;
            }
            return value;
        }
        if (!(type instanceof Class<?> c) || !c.isRecord() || !(value instanceof ObjectNode record)) return value;
        ObjectNode filled = record.objectNode();
        for (RecordComponent component : c.getRecordComponents()) {
            JsonNode present = record.get(component.getName());
            if (present != null) filled.set(component.getName(), withNewKeys(present, component.getGenericType()));
            else emptyValue(component.getGenericType()).ifPresent(empty -> filled.set(component.getName(), empty));
        }
        for (String name : record.propertyNames()) {
            if (!filled.has(name)) filled.set(name, record.get(name));       // unknown keys: the loader reports them
        }
        return filled.equals(record) ? value : filled;
    }

    /**
     * The value a key added to a stored entry gets: false, 0, an empty list, none for an optional value, a record of
     * such values. A text, an enum, a time … have no empty value.
     */
    private static Optional<JsonNode> emptyValue(Type type) {
        JsonNodeFactory nodes = JsonNodeFactory.instance;
        if (type instanceof ParameterizedType parameterized) {
            Type raw = parameterized.getRawType();
            if (raw == Optional.class) return Optional.of(nodes.nullNode());
            if (raw == List.class || raw == Set.class) return Optional.of(nodes.arrayNode());
            return Optional.empty();
        }
        if (type == boolean.class) return Optional.of(nodes.booleanNode(false));
        if (type == int.class || type == long.class) return Optional.of(nodes.numberNode(0));
        if (type == double.class) return Optional.of(nodes.numberNode(0.0));
        if (type == OptionalInt.class) return Optional.of(nodes.nullNode());
        if (type instanceof Class<?> c && c.isRecord()) {
            ObjectNode record = nodes.objectNode();
            for (RecordComponent component : c.getRecordComponents()) {
                Optional<JsonNode> empty = emptyValue(component.getGenericType());
                if (empty.isEmpty()) return Optional.empty();
                record.set(component.getName(), empty.get());
            }
            return Optional.of(record);
        }
        return Optional.empty();
    }

    /**
     * The record of the merged tree; each value that holds a null or breaks a constraint is set back to its default.
     */
    private <T extends Record> T validated(Path file, Class<T> type, T defaults, ObjectNode merged) {
        ObjectNode defaultTree = mapper.valueToTree(defaults);
        for (int round = 0; round < MAX_RESETS; round++) {
            T value;
            try {
                value = mapper.treeToValue(merged, type);
            } catch (JacksonException e) {
                // a rule of the record's constructor across several values
                log.warn("Settings {}: {}, using the defaults", file, e.getOriginalMessage());
                return defaults;
            }
            Optional<String> holdingNull = nullComponent(value);
            if (holdingNull.isPresent()) {
                reset(file, type, List.of(holdingNull.get().split("\\.")), "no value", merged, defaultTree);
                continue;
            }
            Set<ConstraintViolation<T>> violations = validator.validate(value);
            if (violations.isEmpty()) return value;
            for (ConstraintViolation<T> violation : violations) {
                List<String> path = resettable(violation, defaultTree);
                if (path.isEmpty()) {
                    log.warn("Settings {}: {}, using the defaults", file, violation.getMessage());
                    return defaults;
                }
                reset(file, type, path, violation.getMessage(), merged, defaultTree);
            }
        }
        log.warn("Settings {}: still invalid, using the defaults", file);
        return defaults;
    }

    /** The value at the path back to its default */
    private static void reset(Path file, Class<?> type, List<String> path, String why, ObjectNode merged,
                              JsonNode defaults) {
        JsonNode fallback = at(defaults, path);
        invalid(file, String.join(".", path), at(merged, path), why, fallback, secret(type, path));
        ((ObjectNode) at(merged, path.subList(0, path.size() - 1))).set(path.getLast(), fallback.deepCopy());
    }

    /**
     * The keys down to the value to reset: the violated component, or the record that holds it when the rule is a
     * method of the record ({@code @AssertTrue}) or concerns an element of a list (the whole list is reset).
     */
    private static List<String> resettable(ConstraintViolation<?> violation, JsonNode defaults) {
        List<String> path = new ArrayList<>();
        for (jakarta.validation.Path.Node node : violation.getPropertyPath()) { // Path is java.nio.file here
            if (node.isInIterable() || node.getName() == null) break;
            path.add(node.getName());
        }
        while (!path.isEmpty() && at(defaults, path) == null) path.removeLast();
        return path;
    }

    private static JsonNode at(JsonNode tree, List<String> path) {
        JsonNode node = tree;
        for (String name : path) {
            node = node.get(name);
            if (node == null) return null;
        }
        return node;
    }

    /**
     * The path of the first component that holds a null, if any — settings have no nulls at any depth (absent is an
     * Optional): the component is null, or a value of it is — an entry of a list or a set, a key of a record in such
     * an entry, an optional value. The path ends at the component that is reset as a whole, a list as for a broken
     * rule of one of its entries.
     */
    static Optional<String> nullComponent(Record value) {
        for (RecordComponent component : value.getClass().getRecordComponents()) {
            Object part;
            try {
                var accessor = component.getAccessor();
                accessor.trySetAccessible();        // a record of a test or a plugin need not be public
                part = accessor.invoke(value);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            if (part instanceof Record record) {
                Optional<String> inner = nullComponent(record);
                if (inner.isPresent()) return Optional.of(component.getName() + "." + inner.get());
            } else if (holdsNull(part)) {
                return Optional.of(component.getName());
            }
        }
        return Optional.empty();
    }

    private static boolean holdsNull(Object value) {
        return switch (value) {
            case null -> true;
            case Collection<?> entries -> entries.stream().anyMatch(SettingsFiles::holdsNull);
            case Optional<?> optional -> optional.isPresent() && holdsNull(optional.get());
            case Record record -> nullComponent(record).isPresent();
            default -> false;
        };
    }

    /** A value of the file set back to its default; a secret, or a value that holds one, is not logged */
    private static void invalid(Path file, String key, JsonNode value, String why, JsonNode fallback, boolean secret) {
        if (secret) log.warn("Settings {}: {} is not valid ({}), using the default", file, key, why);
        else log.warn("Settings {}: {} = {} is not valid ({}), using the default {}", file, key, value, why, fallback);
    }

    /** The value at the path below the record type is a secret or holds one (as far as the path is known: or above) */
    static boolean secret(Class<?> type, List<String> path) {
        Class<?> owner = type;
        for (String key : path) {
            RecordComponent component = owner.isRecord() ? Arrays.stream(owner.getRecordComponents())
                    .filter(c -> c.getName().equals(key)).findFirst().orElse(null) : null;
            if (component == null) return holdsSecret(owner, new HashSet<>());
            if (component.isAnnotationPresent(Secret.class)) return true;
            if (!component.getType().isRecord()) return holdsSecret(component.getGenericType(), new HashSet<>());
            owner = component.getType();
        }
        return holdsSecret(owner, new HashSet<>());
    }

    private static boolean secret(RecordComponent component) {
        return component.isAnnotationPresent(Secret.class) || holdsSecret(component.getGenericType(), new HashSet<>());
    }

    /** A record with a secret at any depth, also in a list or an optional; seen: the types met on the way (a tree) */
    private static boolean holdsSecret(Type type, Set<Type> seen) {
        if (!seen.add(type)) return false;
        return switch (type) {
            case ParameterizedType generic -> Arrays.stream(generic.getActualTypeArguments())
                    .anyMatch(argument -> holdsSecret(argument, seen));
            case Class<?> c when c.isRecord() -> Arrays.stream(c.getRecordComponents()).anyMatch(component ->
                    component.isAnnotationPresent(Secret.class) || holdsSecret(component.getGenericType(), seen));
            default -> false;
        };
    }

    /** Writes the settings atomically; a player's file starts with the player's id. */
    void write(Path file, Record value, PlayerId player) throws IOException {
        ObjectNode tree = mapper.createObjectNode();
        if (player != null) tree.put(ID, player.value());
        tree.setAll((ObjectNode) mapper.valueToTree(value));
        Files.createDirectories(file.getParent());
        AtomicFiles.replace(file, mapper.writeValueAsString(tree).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A record of settings is its components and nothing else: a method that only looks like a getter
     * ({@code isFolder()}, {@code isEligible()}) is derived from them and is neither written nor read.
     */
    private static class ComponentsOnly extends JacksonAnnotationIntrospector {
        @Override
        public boolean hasIgnoreMarker(MapperConfig<?> config, AnnotatedMember member) {
            if (member instanceof AnnotatedMethod method && method.getParameterCount() == 0
                    && method.getDeclaringClass().isRecord()
                    && Arrays.stream(method.getDeclaringClass().getRecordComponents())
                            .noneMatch(component -> component.getName().equals(method.getName())))
                return true;
            return super.hasIgnoreMarker(config, member);
        }
    }

    /** A path as the plain string, not as Jackson's file URI. */
    private static class PathSerializer extends StdScalarSerializer<Path> {
        PathSerializer() {
            super(Path.class);
        }

        @Override
        public void serialize(Path value, JsonGenerator generator, SerializationContext context) {
            generator.writeString(value.toString());
        }
    }

    /**
     * A set in a fixed order — enums in the order of their constants, texts and numbers in their natural order — so
     * that writing a file again does not shuffle it (Set.copyOf has another order in each run). Entries without a
     * natural order (records) stay in the order of the set.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static class SortedSetSerializer extends StdSerializer<Set> {
        SortedSetSerializer() {
            super(Set.class);
        }

        @Override
        public void serialize(Set value, JsonGenerator generator, SerializationContext context) {
            List entries = new ArrayList(value);
            if (entries.stream().allMatch(entry -> entry instanceof Comparable)) entries.sort(null);
            context.writeValue(generator, entries);
        }
    }

    private static class PathDeserializer extends FromStringDeserializer<Path> {
        PathDeserializer() {
            super(Path.class);
        }

        @Override
        protected Path _deserialize(String value, DeserializationContext context) {
            return Path.of(value);
        }
    }
}
