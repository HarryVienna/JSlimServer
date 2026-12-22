package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepositoryCustom.ArtistsFilter;
import net.haraldkreuzer.jslimserver.core.library.repository.NamedRow;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * The artists of the library as a list: which artists a filter selects, sorted by name, with "Various Artists" first
 * where the compilations count as one artist (Perl: Slim::Control::Queries artistsQuery — the decisions between the
 * parameters and its SQL).
 */
@Service
public class ArtistList {

    /**
     * Which artists: null fields are no condition. A track or an artist makes the rest void.
     *
     * @param roles    the roles in which the artists appear (Perl: role_id), null: the roles of the artists list
     * @param genreIds artists with a track of one of these genres
     * @param search   words of the name; "" is a search too (it decides which artists without album appear)
     */
    public record Filter(Long trackId, Long artistId, List<ContributorRole> roles, List<Long> genreIds, String search,
                         Long albumId, Integer year) {

        public static final Filter ALL = new Filter(null, null, null, null, null, null, null);

        public Filter {
            roles = roles != null && !roles.isEmpty() ? List.copyOf(roles) : null;
            genreIds = genreIds != null ? List.copyOf(genreIds) : null;
        }

        public Filter withRoles(List<ContributorRole> r) {
            return new Filter(trackId, artistId, r, genreIds, search, albumId, year);
        }

        public Filter withGenres(List<Long> genres) {
            return new Filter(trackId, artistId, roles, genres, search, albumId, year);
        }

        public Filter withSearch(String s) {
            return new Filter(trackId, artistId, roles, genreIds, s, albumId, year);
        }
    }

    /**
     * An artist of the list.
     *
     * @param textKey the letter the artist sorts under; " " for Various Artists at the head of the list
     */
    public record Artist(long id, String name, String textKey) {
    }

    private final ContributorRepository contributors;
    private final ContributorService contributorService;
    private final SettingsStore settings;
    private final Translations translations;
    private final SortText sortText;

    public ArtistList(ContributorRepository contributors, ContributorService contributorService,
                      SettingsStore settings, Translations translations, SortText sortText) {
        this.translations = translations;
        this.sortText = sortText;
        this.contributors = contributors;
        this.contributorService = contributorService;
        this.settings = settings;
    }

    /** How many entries the list has, Various Artists included */
    @Transactional(readOnly = true)
    public int count(Filter filter) {
        return page(filter, new ListPage.Range(0L, 0L)).total();
    }

    /** The index bar: the first letters of the names, "#" for Various Artists */
    @Transactional(readOnly = true)
    public IndexBar index(Filter filter) {
        ArtistsFilter sql = sqlFilter(filter);
        IndexBar bar = IndexBar.of(contributors.artistsIndex(sql));
        return variousArtistsCount(filter, sql) != 0 ? bar.withFirst("#", 1) : bar;
    }

    /** A part of the list; Various Artists is the first entry where the list shows it */
    @Transactional(readOnly = true)
    public ListPage<Artist> page(Filter filter, ListPage.Range range) {
        ArtistsFilter sql = sqlFilter(filter);

        // Various artist handling. Don't do if pref is off, or if we're searching, or if we have a track
        int countVa = variousArtistsCount(filter, sql);

        int count = contributors.countArtistsMatching(sql);
        int totalCount = count;
        long index = range.index() != null ? range.index() : 0;

        if (countVa != 0) {
            // don't add the VA item on subsequent queries
            countVa = index != 0 ? 0 : countVa;

            // fix the index and counts if we have to include VA — Perl: _fixCount(1, \$index, \$quantity, $count)
            totalCount++;
            if (index == 0) {
                // return one less result as we only add the additional item in the first chunk
                range = range.withQuantity((range.quantity() != null ? range.quantity() : 0) - 1);
            } else {
                // decrease the index in subsequent queries
                range = range.withIndex(index - 1);
            }
        }

        // If count is 0 but count_va is 1, set count to 1 because we'll still have a VA item to add to the results
        if (countVa != 0 && count == 0) count = 1;

        boolean valid = range.valid(count);
        // 'artists 0 1' with VA: the one place went to the VA item (quantity now 0), which a range of nothing would not
        // let through — Perl: artistsQuery forces valid
        if (countVa != 0 && index == 0 && range.quantity() != null && range.quantity() == 0) valid = true;

        List<Artist> items = new ArrayList<>();
        if (valid) {
            List<NamedRow> rows = new ArrayList<>();

            // Add VA item first if necessary
            if (countVa != 0) {
                // Unlike Perl: Perl's variousArtistsObject creates the VA contributor if it is missing
                contributorService.variousArtistsObject().ifPresent(va -> {
                    // bug 15328 - get the VA name in the language requested by the client
                    //             but only do so if the user isn't using a custom name
                    String name = va.getName();
                    String namesort = va.getNamesort();
                    // Perl: $vaName eq Slim::Utils::Strings::string('VARIOUSARTISTS') — the stored name is the
                    // server's; then $request->string — the name in the client's language
                    if (name.equals(translations.serverLookup("VARIOUSARTISTS"))) {
                        name = translations.lookup("VARIOUSARTISTS");
                        namesort = sortText.ignoreCaseArticles(name);
                    }
                    rows.add(new NamedRow(va.getId(), name, namesort));
                });
            }

            // Limit the real query
            rows.addAll(contributors.findArtists(sql, range.offset(), range.limit()));

            for (int i = 0; i < rows.size(); i++) {
                NamedRow row = rows.get(i);
                // Bug 11070: Don't display large V at beginning of browse Artists
                String textKey = countVa != 0 && i == 0 ? " " : IndexBar.keyOf(row.namesort());
                items.add(new Artist(row.id(), row.name(), textKey));
            }
        }
        return new ListPage<>(items, totalCount);
    }

    /** Perl: $sql_va — whether the list shows Various Artists, and for how many compilations */
    private int variousArtistsCount(Filter f, ArtistsFilter sql) {
        if (sql.vaPref() && f.search() == null && f.trackId() == null && f.artistId() == null && f.roles() == null) {
            // Only show VA item if there are any
            return contributors.countCompilations(sql);
        }
        return 0;
    }

    /** Perl: artistsQuery — the filter of the SQL from the parameters and the prefs */
    private ArtistsFilter sqlFilter(Filter f) {
        boolean unified = contributorService.useUnifiedArtistsList();

        // treat contributors for albums with only one ARTIST but no ALBUMARTIST the same
        boolean aaMerge = List.of(ContributorRole.ALBUMARTIST).equals(f.roles()) && !unified;

        boolean vaPref = settings.get(LibrarySettings.AREA).library().detectVariousArtists() && unified;

        // Perl: the roles are only used without track_id/artist_id
        List<Integer> roles = f.trackId() == null && f.artistId() == null
                ? contributorService.listedArtistRoles(f.roles()) : List.of();

        Long various = contributorService.variousArtistsObject().map(Contributor::getId).orElse(null);
        boolean search = f.search() != null && !f.search().isEmpty() && !"0".equals(f.search());
        return new ArtistsFilter(f.trackId(), f.artistId(), roles, f.genreIds(), f.search() != null,
                search ? SearchPatterns.of(f.search(), settings.get(LibrarySettings.AREA).browse().searchSubstring())
                        : null,
                aaMerge, vaPref, various, f.albumId(), f.year());
    }
}
