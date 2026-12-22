package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The LMS names of one area, each declared by the path of the component it maps onto; the LMS form follows from the
 * component's type. A name or type that does not fit fails when the table is
 * loaded, not at the first request.
 */
public record LmsPrefs<T extends Record>(SettingsArea<T> area) {

    public static <T extends Record> LmsPrefs<T> of(SettingsArea<T> area) {
        return new LmsPrefs<>(area);
    }

    /** A variation of the form the component's type gives, at most one per name */
    public sealed interface Variant {
    }

    private record Plain() implements Variant {
    }

    private record Inverted() implements Variant {
    }

    private record EmptyAs(Object value) implements Variant {
    }

    private record Codes(Map<?, String> codes) implements Variant {
    }

    private record Joined(String separator) implements Variant {
    }

    /** A yes/no pref that is the setting turned round ({@code noGenreFilter}) */
    public static final Variant INVERTED = new Inverted();

    /**
     * The LMS value of an empty {@code Optional}/{@code OptionalInt} — {@code ""}, {@code 0} for unlimited, null for a
     * value left to the server. Writing that value, {@code ""} or null empties the setting.
     */
    public static Variant emptyAs(Object value) {
        return new EmptyAs(value);
    }

    /** Perl's own codes for the constants of an enum instead of their positions; every constant needs one */
    public static Variant codes(Map<? extends Enum<?>, String> codes) {
        return new Codes(Map.copyOf(codes));
    }

    /** A list Perl keeps as one string ({@code ignoredarticles}) */
    public static Variant joined(String separator) {
        return new Joined(separator);
    }

    public LmsPref<T> pref(String name, String path) {
        return pref(name, path, new Plain());
    }

    public LmsPref<T> pref(String name, String path, Variant variant) {
        RecordPath<T> component = RecordPath.of(area.type(), path);
        Form form;
        try {
            form = form(component.type(), variant);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + " → " + path + ": " + e.getMessage(), e);
        }
        return new LmsPref<>(name, area, s -> form.read().apply(component.get(s)),
                (s, v) -> component.set(s, form.write().apply(v)));
    }

    // =================================================================================================================

    /** The value in the LMS form and back */
    private record Form(Function<Object, Object> read, Function<Object, Object> write) {
    }

    private static Form form(Type type, Variant variant) {
        Class<?> raw = raw(type);
        boolean optional = raw == Optional.class || raw == OptionalInt.class;
        if (optional && !(variant instanceof EmptyAs))
            throw new IllegalArgumentException("an optional value needs emptyAs");
        return switch (variant) {
            case Plain() -> plain(type);
            case Inverted() -> {
                if (raw != boolean.class) throw new IllegalArgumentException("only a boolean can be inverted");
                yield new Form(v -> (Boolean) v ? "0" : "1", v -> !LmsPref.truth(v));
            }
            case EmptyAs(Object empty) -> {
                if (!optional) throw new IllegalArgumentException("emptyAs needs an Optional or OptionalInt");
                yield raw == OptionalInt.class ? optionalInt(empty) : optional(plain(argument(type)), empty);
            }
            case Codes(Map<?, String> codes) -> {
                if (!raw.isEnum() || !codes.keySet().equals(Set.copyOf(Arrays.asList(raw.getEnumConstants()))))
                    throw new IllegalArgumentException("the codes must name every constant of " + raw.getSimpleName());
                yield new Form(codes::get, v -> codes.entrySet().stream()
                        .filter(e -> e.getValue().equals(LmsPref.text(v))).map(Map.Entry::getKey).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("unknown value: " + v)));
            }
            case Joined(String separator) -> {
                if (raw != List.class || argument(type) != String.class)
                    throw new IllegalArgumentException("only a List<String> can be joined");
                yield new Form(v -> String.join(separator, LmsPref.texts(v)),
                        v -> Arrays.stream(LmsPref.text(v).split(Pattern.quote(separator))).map(String::trim)
                                .filter(part -> !part.isEmpty()).toList());
            }
        };
    }

    /** The LMS form of a type */
    private static Form plain(Type type) {
        Class<?> raw = raw(type);
        if (raw == boolean.class || raw == Boolean.class) return new Form(v -> (Boolean) v ? "1" : "0", LmsPref::truth);
        if (raw == int.class || raw == Integer.class) return new Form(String::valueOf, LmsPref::integer);
        if (raw == double.class || raw == Double.class)
            return new Form(v -> LmsPref.decimalText((Double) v), LmsPref::decimal);
        if (raw == String.class) return new Form(v -> v, LmsPref::text);
        if (raw == Path.class) return new Form(String::valueOf, v -> Path.of(LmsPref.text(v)));
        if (raw == UUID.class) return new Form(String::valueOf, v -> UUID.fromString(LmsPref.text(v)));
        // Perl: a number of seconds, possibly with decimals
        if (raw == Duration.class) return new Form(v -> LmsPref.decimalText(((Duration) v).toMillis() / 1000.0),
                v -> Duration.ofMillis(Math.round(LmsPref.decimal(v) * 1000)));
        // Perl: a time of day as seconds after midnight (rescanTime)
        if (raw == LocalTime.class) return new Form(v -> String.valueOf(((LocalTime) v).toSecondOfDay()),
                v -> LocalTime.ofSecondOfDay(LmsPref.integer(v)));
        // Perl's codes 0, 1, 2 … in the order of the constants
        if (raw.isEnum()) return new Form(v -> String.valueOf(((Enum<?>) v).ordinal()),
                v -> constant(raw, LmsPref.integer(v)));
        // Perl: the validator 'array' refuses a single value
        if (raw == List.class && argument(type) == String.class) return new Form(v -> v, LmsPref::texts);
        // Perl: a list of numbers as the prefs file holds them (playingDisplayModes, titleFormat)
        if (raw == List.class && argument(type) == Integer.class) return new Form(v -> v, LmsPref::integers);
        throw new IllegalArgumentException("no LMS form for " + type.getTypeName());
    }

    private static Form optional(Form value, Object empty) {
        return new Form(v -> ((Optional<?>) v).map(value.read()).orElse(emptyText(empty)),
                v -> isEmpty(v, empty) ? Optional.empty() : Optional.of(value.write().apply(v)));
    }

    private static Form optionalInt(Object empty) {
        return new Form(v -> ((OptionalInt) v).isPresent() ? String.valueOf(((OptionalInt) v).getAsInt()) : emptyText(empty),
                v -> isEmpty(v, empty) ? OptionalInt.empty() : OptionalInt.of(LmsPref.integer(v)));
    }

    /** As the LMS answers the empty value: a string like every pref read from the prefs file, or null */
    private static String emptyText(Object empty) {
        return empty == null ? null : String.valueOf(empty);
    }

    private static boolean isEmpty(Object value, Object empty) {
        return value == null || "".equals(value)
                || empty != null && (value instanceof String || value instanceof Number)
                && String.valueOf(value).trim().equals(String.valueOf(empty));
    }

    private static Object constant(Class<?> type, int code) {
        Object[] constants = type.getEnumConstants();
        if (code < 0 || code >= constants.length) throw new IllegalArgumentException("unknown value: " + code);
        return constants[code];
    }

    private static Class<?> raw(Type type) {
        return switch (type) {
            case Class<?> c -> c;
            case ParameterizedType p -> (Class<?>) p.getRawType();
            default -> throw new IllegalArgumentException("no LMS form for " + type.getTypeName());
        };
    }

    private static Type argument(Type type) {
        if (!(type instanceof ParameterizedType p)) throw new IllegalArgumentException("a raw " + type.getTypeName());
        return p.getActualTypeArguments()[0];
    }
}
