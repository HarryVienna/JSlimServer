package net.haraldkreuzer.jslimserver.control.dispatch;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Perl language semantics that have no Slim:: module counterpart: the LMS type rules of the wire format (truth,
 * numeric context, stringification, URI escaping), so they belong to control; the core reads typed values.
 */
public final class PerlUtils {

    /** Leading numeric part of a string, as Perl uses it in numeric context ("12abc" → 12, "-" → 0). */
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*([+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?)");

    private PerlUtils() {
    }

    /** Perl truth: false for undef, "", "0" and numeric 0; true otherwise. */
    public static boolean isTrue(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.doubleValue() != 0;
        String s = o.toString();
        return !s.isEmpty() && !"0".equals(s);
    }

    /**
     * The id of a database row as a client sends it (a number or a string of digits); empty for undef or anything else,
     * which Perl's Slim::Schema->find($class, $id) finds no row for.
     */
    public static Optional<Long> id(Object o) {
        if (o == null) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(o.toString().trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** Perl numeric context: undef → 0, non-numeric strings → 0, leading digits are used. */
    public static double toNumber(Object o) {
        if (o == null) return 0;
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof Boolean b) return b ? 1 : 0;
        Matcher m = LEADING_NUMBER.matcher(o.toString());
        return m.find() ? Double.parseDouble(m.group(1)) : 0;
    }

    /**
     * Perl stringification of a scalar as it appears in JSON once Perl used it as a string:
     * 0 → "0", 1.5 → "1.5", 2.0 → "2". Non-scalars (Map, List) and null are returned unchanged.
     */
    public static Object stringify(Object o) {
        if (o instanceof Integer || o instanceof Long || o instanceof Short || o instanceof Byte) {
            return o.toString();
        }
        if (o instanceof Number n) {
            return new BigDecimal(n.toString()).stripTrailingZeros().toPlainString();
        }
        return o;
    }

    /** Perl: URI::Escape::uri_escape_utf8($string) — default unsafe set "^A-Za-z0-9\-_.!~*'()" (RFC 2732). */
    public static String uriEscapeUtf8(String s) {
        return uriEscapeUtf8(s, "A-Za-z0-9\\-_.!~*'()");
    }

    /**
     * Perl: URI::Escape::uri_escape_utf8($string, "^" . $safe) — every UTF-8 byte that is not in the
     * character class {@code safe} becomes %XX (upper case hex).
     */
    public static String uriEscapeUtf8(String s, String safe) {
        if (s == null) return null;
        Pattern safeChar = Pattern.compile("[" + safe + "]");
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if (c < 0x80 && safeChar.matcher(String.valueOf((char) c)).matches()) {
                sb.append((char) c);
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }
}
