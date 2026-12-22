package net.haraldkreuzer.jslimserver.core.i18n;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The texts of the server in all languages (Perl: Slim::Utils::Strings), in the files under resources/strings/ (format
 * of the LMS's strings.txt): core/strings.txt first (the LMS server's, reduced to the tokens the server uses), then the other files of the core
 * (core/*.txt — the texts of LMS modules the core has taken over, e.g. favorites, rescan) and of the plugins
 * (plugins/&lt;id&gt;/strings.txt); later definitions win (Perl: loadStrings). A token missing in a language has its English text (Perl: storeString with $failsafeLang).
 * <p>
 * Every text is asked for in a language:
 * <ul>
 *   <li>the current one ({@link #language()}): the language of the work being done when one is set — a client's
 *   request runs in the language the client asked for ({@link #inLanguage}; Perl: $client->languageOverride and
 *   $request->setLanguageOverride for the time of the request, read by $client->string and $request->string) —,
 *   else the server's;</li>
 *   <li>the server's ({@link #serverLanguage()}): the setting, read at each call, so a change of the language takes
 *   effect at once (Perl: setLanguage reloads the strings). Texts that are data keep it, whoever asks: names in the
 *   library (No Artist, Various Artists, Untitled), the separator of thousands, kbps (Perl:
 *   Slim::Utils::Strings::string);</li>
 *   <li>or an explicit one.</li>
 * </ul>
 * <p>
 * Unlike Perl: Perl keeps only the current and the failsafe language (and caches them in a file); here all languages
 * are kept, which the language of a request needs.
 */
@Component
public class Translations {

    private static final Logger LOGGER = LoggerFactory.getLogger(Translations.class);

    private static final Pattern TOKEN_LINE = Pattern.compile("^(\\S+)$");
    private static final Pattern STRING_LINE = Pattern.compile("^\\t(\\S*)\\t(.+)$");
    /** A file of a plugin: strings/plugins/&lt;id&gt;/… */
    private static final Pattern PLUGIN_FILE = Pattern.compile("strings/plugins/([a-z0-9]+)/");

    /** The language of the work being done, bound for its time (Perl: languageOverride) */
    private static final ScopedValue<Language> CURRENT = ScopedValue.newInstance();

    private static final String LANGUAGE_CHOICES = "LANGUAGE_CHOICES";

    /** The texts of the strings files, read once: they are resources and never change */
    private static volatile Map<String, Map<Language, String>> classpathTexts;

    /** The name of each language in itself, from LANGUAGE_CHOICES of the server's strings.txt; read with the texts */
    private static volatile Map<Language, String> classpathLanguageNames;

    private final Supplier<Language> serverLanguage;
    private final Map<String, Map<Language, String>> texts;
    private final Set<Language> languages;

    public Translations(SettingsStore settings) {
        this.serverLanguage = () -> Language.of(settings.get(ServerSettings.AREA).text().language());
        this.texts = classpathTexts();
        this.languages = texts.values().stream().flatMap(byLanguage -> byLanguage.keySet().stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * The languages a user chooses from, each by its own name ("Deutsch", "English" …), as the LMS offers them (Perl:
     * languageOptions — the token LANGUAGE_CHOICES, which is no text of its own: Perl's loadStrings leaves it out)
     */
    public Map<Language, String> languageNames() {
        classpathTexts();
        return classpathLanguageNames;
    }

    /** The languages there are texts in */
    public Set<Language> languages() {
        return languages;
    }

    /** Perl: getLanguage — the language of the server */
    public Language serverLanguage() {
        return serverLanguage.get();
    }

    /** The current language: the one of the work being done ({@link #inLanguage}), else the server's */
    public Language language() {
        return CURRENT.isBound() ? CURRENT.get() : serverLanguage();
    }

    /**
     * Does the work in this language: every text asked for in the current language while it runs (on this thread)
     * is in it (Perl: languageOverride, set for the time of a client's request and reset after it)
     */
    public void inLanguage(Language language, Runnable work) {
        ScopedValue.where(CURRENT, language).run(work);
    }

    /** Perl: getString($token, @args) — the text in the current language, the token itself if there is none */
    public String text(String token, Object... args) {
        return text(language(), token, args);
    }

    /**
     * Perl: $client->string($token, @args) on the client's display — the text in the current language, in its short
     * form (TOKEN_ABBR) where the form wants it and there is one (Perl: Slim::Display::Boom::string)
     */
    public String text(TextForm form, String token, Object... args) {
        return text(form == TextForm.SHORT && exists(token + "_ABBR") ? token + "_ABBR" : token, args);
    }

    /**
     * Perl: $client->string($token, @args) — the text for a player's device, short where its display is narrow; a
     * player before its first HELO has no device (null)
     */
    public String text(DeviceProfile device, String token, Object... args) {
        return text(TextForm.of(device), token, args);
    }

    /** Perl: getString — the text in this language, the token itself if there is none (a lower case one never is) */
    public String text(Language language, String token, Object... args) {
        // Perl: we don't have lowercase tokens
        if (token.chars().anyMatch(c -> Character.isLowerCase(c) || Character.isWhitespace(c))) return token;
        String text = find(language, token);
        return format(text != null ? text : token, args);
    }

    /** Perl: $client->string($token, @args) — the text in the current language, null if the token has none */
    public String lookup(String token, Object... args) {
        return lookup(language(), token, args);
    }

    /** Perl: string — the text in this language, null if the token has none */
    public String lookup(Language language, String token, Object... args) {
        String text = find(language, token);
        if (text == null) {
            LOGGER.debug("missing string {}", token);
            return null;
        }
        return format(text, args);
    }

    /**
     * Perl: Slim::Utils::Strings::string($token, @args) — the text in the server's language whatever the current
     * one is, null if the token has none: for texts that are data (names in the library, kbps)
     */
    public String serverLookup(String token, Object... args) {
        return lookup(serverLanguage(), token, args);
    }

    /** Perl: stringExists($token) — in the current language */
    public boolean exists(String token) {
        return exists(language(), token);
    }

    /** Perl: stringExists — the token has a text in this language or in English */
    public boolean exists(Language language, String token) {
        return find(language, token) != null;
    }

    /**
     * Perl: Slim::Utils::Misc::delimitThousands($len) — 1234567 as 1,234,567 with the separator of the server's
     * language (THOUSANDS_SEP, Perl: Slim::Utils::Strings::string)
     */
    public String delimitThousands(long value) {
        if (value == 0) return "0";
        String sep = text(serverLanguage(), "THOUSANDS_SEP");
        String digits = String.valueOf(Math.abs(value));
        StringBuilder grouped = new StringBuilder();
        int head = digits.length() % 3 == 0 ? 3 : digits.length() % 3;
        grouped.append(digits, 0, head);
        for (int i = head; i < digits.length(); i += 3) grouped.append(sep).append(digits, i, i + 3);
        return (value < 0 ? "-" : "") + grouped;
    }

    private String find(Language language, String token) {
        Map<Language, String> byLanguage = texts.get(token.toUpperCase(Locale.ROOT));
        if (byLanguage == null) return null;
        String text = byLanguage.get(language);
        return text != null ? text : byLanguage.get(Language.EN);
    }

    private static String format(String text, Object... args) {
        return args.length > 0 ? String.format(text, args) : text;
    }

    // =================================================================================================================
    // Reading the strings files
    // =================================================================================================================

    private static Map<String, Map<Language, String>> classpathTexts() {
        Map<String, Map<Language, String>> texts = classpathTexts;
        if (texts == null) {
            synchronized (Translations.class) {
                texts = classpathTexts;
                if (texts == null) classpathTexts = texts = load();
            }
        }
        return texts;
    }

    /** Perl: loadStrings — the server's strings first, then the core's other files and the plugins' */
    private static Map<String, Map<Language, String>> load() {
        Map<String, Map<Language, String>> texts = new HashMap<>();
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:strings/**/*.txt");
            Arrays.sort(files, Comparator.comparingInt(Translations::rank)
                    .thenComparing(r -> String.valueOf(r.getDescription())));
            for (Resource file : files) loadFile(file, pluginOf(file), texts);
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't read the strings files", e);
        }
        // Perl: languageOptions reads LANGUAGE_CHOICES apart from the texts
        Map<Language, String> names = texts.remove(LANGUAGE_CHOICES);
        classpathLanguageNames = names == null ? Map.of() : Map.copyOf(names);
        texts.replaceAll((token, byLanguage) -> Map.copyOf(byLanguage));
        LOGGER.info("Loaded {} strings", texts.size());
        return Map.copyOf(texts);
    }

    private static boolean isServerFile(Resource r) {
        return path(r).contains("strings/core/strings.txt");
    }

    /**
     * The order of the files: the server's strings.txt, the core's other files, then the plugins' — whatever jar they
     * are in (the description of a file in a jar begins with the jar's path, so it cannot decide the order)
     */
    private static int rank(Resource r) {
        if (isServerFile(r)) return 0;
        return pluginOf(r) == null ? 1 : 2;
    }

    private static String path(Resource r) {
        return String.valueOf(r.getDescription()).replace('\\', '/');
    }

    /** The plugin a file belongs to — strings/plugins/&lt;id&gt;/…: its id; null for a file of the core */
    static String pluginOf(Resource r) {
        Matcher m = PLUGIN_FILE.matcher(path(r));
        return m.find() ? m.group(1) : null;
    }

    /**
     * A plugin defines only its own texts: PLUGIN_&lt;ID&gt;… and SETUP_PLUGIN_&lt;ID&gt;_… — so that a plugin (later
     * also one in a jar of its own) cannot replace a text of the core or of another plugin
     */
    static boolean ownsToken(String plugin, String token) {
        String id = plugin.toUpperCase(Locale.ROOT);
        return token.equals("PLUGIN_" + id) || token.startsWith("PLUGIN_" + id + "_")
                || token.startsWith("SETUP_PLUGIN_" + id + "_");
    }

    /** Perl: loadFile and parseStrings — a token line, then one line per language: tab, language, tab, text */
    private static void loadFile(Resource file, String plugin, Map<String, Map<Language, String>> texts)
            throws IOException {
        String token = "";
        Map<Language, String> byLanguage = new HashMap<>();
        Language language = Language.EN;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int number = 0;
            while ((line = in.readLine()) != null) {
                number++;
                // Perl: skip comments and lines containing nothing but whitespace
                if (line.startsWith("#") || line.isBlank()) continue;
                Matcher m;
                if ((m = TOKEN_LINE.matcher(line)).matches()) {
                    store(token, byLanguage, texts, plugin, file);
                    token = m.group(1);
                    byLanguage = new HashMap<>();
                } else if ((m = STRING_LINE.matcher(line)).matches()) {
                    if (!m.group(1).isEmpty()) language = Language.of(m.group(1));
                    // Perl: multi-line strings are joined with "\n"
                    byLanguage.merge(language, m.group(2), (a, b) -> a + "\n" + b);
                } else {
                    LOGGER.warn("Parsing line {} of {}: {}", number, file.getDescription(), line);
                }
            }
        }
        store(token, byLanguage, texts, plugin, file);
    }

    /** Perl: storeString — a later file replaces the token's texts; a plugin's file only its own (ownsToken) */
    private static void store(String token, Map<Language, String> byLanguage, Map<String, Map<Language, String>> texts,
                              String plugin, Resource file) {
        if (token.isEmpty() || byLanguage.isEmpty()) return;
        // the names of the languages only from the server's file; load() takes them apart from the texts
        if (LANGUAGE_CHOICES.equals(token) && (plugin != null || !isServerFile(file))) return;
        if (plugin != null && !ownsToken(plugin, token)) {
            String id = plugin.toUpperCase(Locale.ROOT);
            LOGGER.warn("{}: {} is no text of plugin {} (PLUGIN_{}_… or SETUP_PLUGIN_{}_…), left out",
                    file.getDescription(), token, plugin, id, id);
            return;
        }
        texts.put(token, byLanguage);
    }
}
