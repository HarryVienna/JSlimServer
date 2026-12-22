package net.haraldkreuzer.jslimserver.control.settings;

import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One LMS pref name and how it maps onto a typed setting, for {@code pref}/{@code playerpref}, the
 * {@code prefs:}/{@code playerprefs:} lists of {@code serverstatus}.
 *
 * @param read  the value in the LMS form, as the LMS answers it: a string, or a list of strings for a list pref
 *              (Perl: the value as the prefs file holds it), e.g. {@code NONE} → {@code "0"} for
 *              {@code transitionType}
 * @param write the settings with the value set from its LMS form — a string from the protocols, a string, number
 *              or list from the old prefs file; throws {@link IllegalArgumentException} for a value it does not
 *              understand
 */
public record LmsPref<T extends Record>(String name, SettingsArea<T> area, Function<T, Object> read,
                                        BiFunction<T, Object, T> write) {

    // =================================================================================================================
    // The LMS forms for the names that are no single component (the others: LmsPrefs)
    // =================================================================================================================

    /** A yes/no pref: {@code "1"} or {@code "0"}; set with Perl's truth (empty and {@code 0} are false). */
    public static <T extends Record> LmsPref<T> flag(String name, SettingsArea<T> area, Function<T, Boolean> get,
                                                     BiFunction<T, Boolean, T> set) {
        return new LmsPref<>(name, area, s -> get.apply(s) ? "1" : "0", (s, v) -> set.apply(s, truth(v)));
    }

    /** A number pref, answered as a string like every Perl pref read from the prefs file. */
    public static <T extends Record> LmsPref<T> number(String name, SettingsArea<T> area, Function<T, Integer> get,
                                                       BiFunction<T, Integer, T> set) {
        return new LmsPref<>(name, area, s -> String.valueOf(get.apply(s)), (s, v) -> set.apply(s, integer(v)));
    }

    /** A list pref; it can only be set to a list (Perl: the validator 'array' refuses a single value). */
    public static <T extends Record> LmsPref<T> texts(String name, SettingsArea<T> area, Function<T, List<String>> get,
                                                      BiFunction<T, List<String>, T> set) {
        return new LmsPref<>(name, area, get::apply, (s, v) -> set.apply(s, texts(v)));
    }

    public static <E extends Enum<E>> E constant(Class<E> type, int code) {
        E[] constants = type.getEnumConstants();
        if (code < 0 || code >= constants.length) throw new IllegalArgumentException("unknown value: " + code);
        return constants[code];
    }

    public static double decimal(Object value) {
        return switch (value) {
            case Number n -> n.doubleValue();
            case String s -> Double.parseDouble(s.trim());
            case null, default -> throw new IllegalArgumentException("not a number: " + value);
        };
    }

    public static String decimalText(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /** Perl's truth of a pref value */
    public static boolean truth(Object value) {
        return switch (value) {
            case Boolean b -> b;
            case Number n -> n.doubleValue() != 0;
            case String s -> !s.isEmpty() && !s.equals("0");
            case null, default -> throw new IllegalArgumentException("not a yes/no value: " + value);
        };
    }

    public static int integer(Object value) {
        return switch (value) {
            case Integer i -> i;
            case Long l -> Math.toIntExact(l);
            case String s -> Integer.parseInt(s.trim());
            case null, default -> throw new IllegalArgumentException("not a whole number: " + value);
        };
    }

    public static String text(Object value) {
        return switch (value) {
            case String s -> s;
            case Number n -> n.toString();
            case null, default -> throw new IllegalArgumentException("not a text: " + value);
        };
    }

    public static List<Integer> integers(Object value) {
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException("not a list: " + value);
        return list.stream().map(LmsPref::integer).toList();
    }

    public static List<String> texts(Object value) {
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException("not a list: " + value);
        return list.stream().map(LmsPref::text).toList();
    }
}
