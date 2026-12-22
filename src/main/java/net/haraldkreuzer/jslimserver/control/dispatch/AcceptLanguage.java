package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Language;

import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The language a client wants its answers in, from the HTTP header Accept-Language (Perl: Slim::Web::JSONRPC
 * handleURI — "Detect the language the client wants content returned in"). SqueezePlay sends the bare code ("DE").
 * <p>
 * Unlike Perl: Perl's Cometd takes the header as it is (uc); here both take it apart like JSON-RPC, which gives the
 * same for SqueezePlay and a usable language for clients that send a list.
 */
public final class AcceptLanguage {

    /** Perl: /([\w-]+)(;q=(\d+(\.\d+)?))?/ */
    private static final Pattern RANGE = Pattern.compile("([\\w-]+)(;q=(\\d+(\\.\\d+)?))?", Pattern.CASE_INSENSITIVE);
    private static final Pattern REGION = Pattern.compile("^([A-Z]+)_.*");

    private record Range(String language, double q) {
    }

    private AcceptLanguage() {
    }

    /**
     * The language of the header: the one with the highest q, in upper case; a locale (en-GB) becomes EN_GB, or its
     * language (EN) if the server has no texts for the locale. Null without a header.
     *
     * @param known the languages the server has texts in (Perl: languageOptions)
     */
    public static Language of(String header, Set<Language> known) {
        if (header == null || header.isBlank()) return null;
        String code = Stream.of(header.split(","))
                .map(String::strip)
                .map(RANGE::matcher)
                .filter(Matcher::lookingAt)
                .map(m -> new Range(m.group(1), m.group(3) != null ? Double.parseDouble(m.group(3)) : 1))
                // Perl: sort { $b->{q} <=> $a->{q} } — stable, the first of equal ones wins
                .sorted(Comparator.comparingDouble(Range::q).reversed())
                .map(r -> r.language().toUpperCase(Locale.ROOT))
                .findFirst().orElse(null);
        if (code == null) return null;
        // Perl: transform locale to language code (eg. en_GB to EN_GB), fall back to EN if needed
        if (code.contains("-")) {
            code = code.replaceFirst("-", "_");
            if (!known.contains(new Language(code))) code = REGION.matcher(code).replaceFirst("$1");
        }
        return new Language(code);
    }
}
