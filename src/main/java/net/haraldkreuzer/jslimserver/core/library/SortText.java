package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Text mangling for sorting and searching (Perl: Slim::Utils::Text).
 * Used for the namesort/namesearch and titlesort/titlesearch columns, which the
 * browse queries order and filter by (e.g. "The Animals" → sort "ANIMALS", search "THE ANIMALS").
 * <p>
 * Only the sort form leaves out the ignored articles of the settings, so only it is an instance method; the search
 * forms keep the articles and need no settings.
 */
@Component
public class SortText {

    /** Perl: [[:punct:]] — the ASCII punctuation characters */
    private static final Pattern PUNCT = Pattern.compile("\\p{Punct}+");
    /** Perl: characters beyond U+FFFF (MySQL can't store them) */
    private static final Pattern BEYOND_BMP = Pattern.compile("[\\x{10000}-\\x{10ffff}]");

    /** Perl: qr/^($ignoredArticles)\s+/i of the ignoredarticles pref */
    private volatile Pattern ignoredArticles;

    public SortText(SettingsStore settings) {
        ignoredArticles = articlesPattern(settings.get(LibrarySettings.AREA).library().ignoredArticles());
    }

    /** Perl: setChange on ignoredarticles — clearCaseArticleCache; the rescan that follows sorts with the new ones */
    @EventListener
    public void onSettings(SettingsChanged.Global<LibrarySettings> change) {
        List<String> after = change.after().library().ignoredArticles();
        if (!change.before().library().ignoredArticles().equals(after)) ignoredArticles = articlesPattern(after);
    }

    /** Perl: $ignoredArticles =~ s/\s+/|/g; qr/^($ignoredArticles)\s+/i */
    private static Pattern articlesPattern(List<String> articles) {
        String alternatives = String.join("|", String.join(" ", articles).trim().split("\\s+"));
        return Pattern.compile("^(" + alternatives + ")\\s+", Pattern.CASE_INSENSITIVE);
    }

    /**
     * Perl: ignoreCaseArticles($s) — the form stored in *sort columns: upper case, leading article removed,
     * punctuation stripped.
     */
    public String ignoreCaseArticles(String s) {
        return mangle(s, ignoredArticles);
    }

    /** Perl: ignoreCase($s, $transliterate) — search terms should not have the article removed */
    public static String ignoreCase(String s, boolean transliterate) {
        return mangle(s, null);
    }

    /**
     * Perl: Slim::Utils::Text::ignoreCaseArticles($s, $transliterate, $ignoreArticles) — upper case, the leading
     * article removed (if articles is set), punctuation stripped.
     * TODO Perl: $transliterate (utf8toLatin1Transliterate); Latin-1 text is unaffected.
     */
    private static String mangle(String s, Pattern articles) {
        if (s == null || s.isEmpty()) return s;
        String value = s.toUpperCase(Locale.ROOT);
        if (articles != null) value = articles.matcher(value).replaceFirst("");
        value = ignorePunct(value);
        value = BEYOND_BMP.matcher(value).replaceAll("");
        return value.replaceAll("^ +", "").replaceAll(" +$", "");
    }

    /** Perl: Slim::Utils::Text::ignorePunct — strips punctuation, compacts and trims spaces */
    static String ignorePunct(String s) {
        if (s == null) return null;
        String orig = s;
        s = PUNCT.matcher(s).replaceAll(" ");
        s = s.replaceAll(" {2,}", " ");   // "L.A. Mix" -> "L A Mix", not "L A  Mix"
        s = s.replaceAll("^ +", "").replaceAll(" +$", "");
        return s.isEmpty() ? orig : s;
    }
}
