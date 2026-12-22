package net.haraldkreuzer.jslimserver.core.menu;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * A text of a menu as it means, not as it reads: the presentation translates it into the language of the client and
 * picks the short form where its screen is small. The core never translates a menu text itself.
 */
public sealed interface MenuText {

    /** When the presentation uses the short form of a token (Perl: the strings ending in _ABBR) */
    enum Short {
        /** never */
        NEVER,
        /** on clients with small screens (Perl: in menu mode, for SqueezePlay) */
        SMALL_SCREENS,
        /** always, where the short form exists */
        ALWAYS
    }

    /**
     * A string token, translated with its arguments; fallback is shown where the token does not exist (e.g. a content
     * type of a protocol handler that is no token)
     */
    record Token(String key, List<Object> args, Short shortForm, String fallback) implements MenuText {
        public Token {
            Objects.requireNonNull(key);
            args = List.copyOf(args);
            Objects.requireNonNull(shortForm);
        }

        /** the same token, shortened where the presentation wants it */
        public Token shortened(Short when) {
            return new Token(key, args, when, fallback);
        }
    }

    /** A text that is not translated: a name, a title, a value */
    record Literal(String text) implements MenuText {
        public Literal {
            Objects.requireNonNull(text);
        }
    }

    /** Texts one after the other */
    record Joined(List<MenuText> parts) implements MenuText {
        public Joined {
            parts = List.copyOf(parts);
        }
    }

    /** A point in time (seconds since the epoch), shown as date and time in the format of the server settings */
    record DateAndTime(long epochSecond) implements MenuText {
    }

    /** A text on one line: the line breaks of its translation become spaces (Perl: s/\\n/ /g on a string) */
    record OneLine(MenuText text) implements MenuText {
    }

    static Token token(String key, Object... args) {
        return new Token(key, Arrays.asList(args), Short.NEVER, null);
    }

    /** a token, or the text itself where no such token exists */
    static Token tokenOr(String key, String fallback) {
        return new Token(key, List.of(), Short.NEVER, fallback);
    }

    static Literal text(Object value) {
        return new Literal(String.valueOf(value));
    }

    static Joined join(MenuText... parts) {
        return new Joined(List.of(parts));
    }

    /** "label: value" (Perl: string(label) . string('COLON') . ' ' . value) */
    static Joined labelled(Token label, Object value) {
        return join(label, token("COLON"), text(" " + value));
    }
}
