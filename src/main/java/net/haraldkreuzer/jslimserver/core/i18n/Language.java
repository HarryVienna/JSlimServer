package net.haraldkreuzer.jslimserver.core.i18n;

import java.util.Locale;
import java.util.Objects;

/**
 * A language of the texts, by its code in the strings files of the LMS (Perl: the language column of strings.txt —
 * EN, DE, ZH_CN …), always in upper case.
 */
public record Language(String code) {

    /** Perl: $failsafeLang — the texts every token has */
    public static final Language EN = new Language("EN");

    public Language {
        Objects.requireNonNull(code, "code");
        code = code.toUpperCase(Locale.ROOT);
    }

    /** The language of a code; English for none (Perl: getLanguage — the pref, or the failsafe language) */
    public static Language of(String code) {
        return code == null || code.isBlank() ? EN : new Language(code);
    }
}
