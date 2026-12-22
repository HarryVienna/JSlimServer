package net.haraldkreuzer.jslimserver.core.settings;

import jakarta.validation.Valid;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;

import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * One area of settings: who owns it, its record type and how its defaults come about. An owner — the core, the old
 * players, a plugin — declares its area once; {@link SettingsStore} loads, checks, stores and reports all areas alike.
 * <p>
 * The record and its parts are immutable: components are {@code boolean}, {@code int}, {@code long}, {@code double},
 * {@code String}, enums, {@link Duration}, {@link LocalTime}, {@link LocalDate}, {@link Instant}, {@link Path},
 * {@link UUID}, {@link List}/{@link Set} of these (the numbers as {@code Integer}, {@code Long}, {@code Double}; copied with
 * {@code List.copyOf} in the record's compact constructor) and records of the same kind, marked {@link Valid} (in a
 * list {@code List<@Valid Alarm>}) so that their constraints are checked too. A value that may be absent ("none",
 * "unlimited", "as the server") is an {@link Optional} of such a value, {@code Optional<Boolean>} or an
 * {@link OptionalInt} — no empty string or 0 with a special meaning. No {@code Object}, no maps: there are only declared settings. Checked when the area is created.
 * <p>
 * The id is a path below the prefs folder and names the file: {@code server}, {@code plugins/audioscrobbler} for a
 * plugin.
 */
public sealed interface SettingsArea<T extends Record> {

    String id();

    Class<T> type();

    /** Settings of the server or of a plugin, one file {@code <id>.yaml}. */
    record Global<T extends Record>(String id, Class<T> type, T defaults) implements SettingsArea<T> {
        public Global {
            checkId(id);
            checkRecord(type);
        }
    }

    /**
     * Settings of each player, one file {@code players/<player>/<id>.yaml} — all files of a player in its folder
     * ({@code player}, {@code alarms}, {@code plugins/audioscrobbler}). The defaults depend on the device (a Boom has
     * bass and treble 0, the others 50 …).
     */
    record PerPlayer<T extends Record>(String id, Class<T> type, Function<DeviceProfile, T> defaults)
            implements SettingsArea<T> {
        public PerPlayer {
            checkId(id);
            checkRecord(type);
        }
    }

    private static void checkId(String id) {
        if (!id.matches("[a-z0-9-]+(/[a-z0-9-]+)*")) throw new IllegalArgumentException("not a settings area id: " + id);
    }

    private static void checkRecord(Class<?> type) {
        checkRecord(type, new HashSet<>());
        // a group or list that holds a secret is changed by actions only (a secret field itself a client may set)
        @SuppressWarnings("unchecked")
        Class<? extends Record> recordType = (Class<? extends Record>) type;
        for (SettingsSchema.FieldSchema field : SettingsSchema.of(recordType).fields()) {
            if (field.holdsSecret() && field.changedBy().isEmpty() && !field.secret())
                throw new IllegalArgumentException(type.getSimpleName() + "." + field.key()
                        + " holds a secret and must be @ChangedBy actions");
        }
    }

    /** checked: the records already checked, so that a record may hold a list of its own kind (a tree) */
    private static void checkRecord(Class<?> type, Set<Class<?>> checked) {
        if (!type.isRecord()) throw new IllegalArgumentException(type.getName() + " is not a record");
        if (!checked.add(type)) return;
        for (RecordComponent component : type.getRecordComponents()) {
            String where = type.getSimpleName() + "." + component.getName();
            if (component.getType().isRecord()) {
                if (!isValid(type, component))
                    throw new IllegalArgumentException(where + " is a record and must be marked @Valid");
                checkRecord(component.getType(), checked);
            } else {
                checkValue(component.getAnnotatedType(), where, checked);
            }
        }
    }

    private static boolean isValid(Class<?> type, RecordComponent component) {
        try {
            return type.getDeclaredField(component.getName()).isAnnotationPresent(Valid.class);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void checkValue(AnnotatedType annotated, String where, Set<Class<?>> checked) {
        Type type = annotated.getType();
        if (type instanceof ParameterizedType parameterized
                && (parameterized.getRawType() == List.class || parameterized.getRawType() == Set.class)) {
            AnnotatedType element = ((AnnotatedParameterizedType) annotated).getAnnotatedActualTypeArguments()[0];
            if (element.getType() instanceof Class<?> elementClass && elementClass.isRecord()) {
                if (!element.isAnnotationPresent(Valid.class))
                    throw new IllegalArgumentException(where + " holds records and must be List<@Valid …>");
                checkRecord(elementClass, checked);
            } else if (element.getType() != Integer.class && element.getType() != Long.class
                    && element.getType() != Double.class) {
                // a list holds the numbers as objects (e.g. the display modes of a player)
                checkValue(element, where, checked);
            }
            return;
        }
        if (type instanceof ParameterizedType parameterized && parameterized.getRawType() == Optional.class) {
            AnnotatedType value = ((AnnotatedParameterizedType) annotated).getAnnotatedActualTypeArguments()[0];
            if (value.getType() instanceof Class<?> valueClass && valueClass.isRecord())
                throw new IllegalArgumentException(where + ": an optional record is not a settings type");
            // Optional<Boolean>: a player value that follows the server's while not set
            if (value.getType() != Boolean.class) checkValue(value, where, checked);
            return;
        }
        if (type instanceof Class<?> c && (c == boolean.class || c == int.class || c == long.class
                || c == double.class || c == String.class || c.isEnum() || c == Duration.class || c == Path.class
                || c == UUID.class || c == OptionalInt.class || c == LocalTime.class || c == LocalDate.class
                || c == Instant.class))
            return;
        throw new IllegalArgumentException(where + ": " + type.getTypeName() + " is not a settings type");
    }
}
