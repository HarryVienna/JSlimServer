package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.TagSplitter;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Work;
import net.haraldkreuzer.jslimserver.core.library.entity.Year;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.WorkRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.YearRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The entries a scanned track points to, found or made: genres, a contributor by name, a work, a year (Perl:
 * Slim::Schema Genre->add, the "Various Artists" contributor, _createWork, _createYear). Shared by TrackImport,
 * AlbumAssignment, AlbumSummary and CueImport.
 */
@Component
public class LibraryEntries {

    private final GenreRepository genres;
    private final ContributorRepository contributors;
    private final WorkRepository works;
    private final YearRepository years;
    private final Translations translations;
    private final SettingsStore settings;
    private final SortText sortText;

    public LibraryEntries(GenreRepository genres, ContributorRepository contributors, WorkRepository works,
                          YearRepository years, Translations translations, SettingsStore settings,
                          SortText sortText) {
        this.settings = settings;
        this.sortText = sortText;
        this.genres = genres;
        this.contributors = contributors;
        this.works = works;
        this.years = years;
        this.translations = translations;
    }

    /**
     * Perl: Slim::Schema::Genre->add for each splitTag($genre), or the NO_GENRE genre — several tag values (a Vorbis
     * comment array) are used as they are, a single value is split on the split list
     */
    public List<Genre> genres(List<String> values) {
        List<String> names = values.isEmpty() ? List.of(translations.serverLookup("NO_GENRE"))
                : names(values, settings.get(LibrarySettings.AREA).library().splitList());
        List<Genre> found = new ArrayList<>();
        // Perl: INSERT INTO genres ... ucfirst($genreSub)
        for (String name : names) found.add(genre(ucfirst(name)));
        return found;
    }

    private Genre genre(String name) {
        return genres.findByName(name).orElseGet(() -> {
            Genre g = new Genre();
            g.setName(name);
            g.setNamesort(sortText.ignoreCaseArticles(name));
            g.setNamesearch(SortText.ignoreCase(name, true));
            return genres.save(g);
        });
    }

    /** A contributor by its name, made if missing (Perl: the "Various Artists" object) */
    public Contributor contributor(String name) {
        return contributors.findByName(name).orElseGet(() -> {
            Contributor c = new Contributor();
            c.setName(name);
            c.setNamesort(sortText.ignoreCaseArticles(name));
            c.setNamesearch(SortText.ignoreCase(name, true));
            return contributors.save(c);
        });
    }

    /** The title of the album of the tracks without one, in the server's language (Perl: the singleton "No Album") */
    String noAlbumTitle() {
        return translations.serverLookup("NO_ALBUM");
    }

    /**
     * Perl: Slim::Schema::_createYear — years have their own lookup table; a year of digits only (0 included, the
     * year of a track without one, bug 3759), so never a negative one
     */
    public void year(int year) {
        if (year >= 0 && !years.existsById(year)) {
            Year y = new Year();
            y.setId(year);
            years.save(y);
        }
    }

    /** Perl: _createWork — the work of this title and composer */
    public Work work(String title, Contributor composer) {
        var existing = composer != null
                ? works.findByTitleAndComposer(title, composer)
                : works.findByTitleAndComposerIsNull(title);
        return existing.orElseGet(() -> {
            Work w = new Work();
            w.setTitle(title);
            w.setTitlesort(sortText.ignoreCaseArticles(title));
            w.setTitlesearch(SortText.ignoreCase(title, true));
            w.setComposer(composer);
            return works.save(w);
        });
    }

    /** Delegates to {@link TagSplitter#names(List, String)}. */
    public static List<String> names(List<String> values, String splitList) {
        return TagSplitter.names(values, splitList);
    }

    /** Delegates to {@link TagSplitter#splitTag(String, String)}. */
    public static List<String> splitTag(String tag, String splitList) {
        return TagSplitter.splitTag(tag, splitList);
    }

    /** Perl: ucfirst (with "use locale") */
    static String ucfirst(String s) {
        return s == null || s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }
}
