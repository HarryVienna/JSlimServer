package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepositoryCustom.GenresFilter;
import net.haraldkreuzer.jslimserver.core.library.repository.NamedRow;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * The genres of the library as a list, sorted by name (Perl: Slim::Control::Queries genresQuery).
 */
@Service
public class GenreList {

    /**
     * Which genres: null fields are no condition. A track makes the rest void, then the genres.
     *
     * @param search   words of the name
     * @param artistId genres of the artist's tracks; Various Artists: of the compilations
     * @param genreIds only these genres
     */
    public record Filter(String search, Integer year, Long artistId, Long albumId, Long trackId, List<Long> genreIds) {

        public static final Filter ALL = new Filter(null, null, null, null, null, null);

        public Filter {
            genreIds = genreIds != null ? List.copyOf(genreIds) : null;
        }

        public Filter withSearch(String s) {
            return new Filter(s, year, artistId, albumId, trackId, genreIds);
        }
    }

    /** A genre of the list; textKey: the letter it sorts under */
    public record Genre(long id, String name, String textKey) {
    }

    private final GenreRepository genres;
    private final ContributorService contributorService;
    private final SettingsStore settings;

    public GenreList(GenreRepository genres, ContributorService contributorService, SettingsStore settings) {
        this.genres = genres;
        this.contributorService = contributorService;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public int count(Filter filter) {
        return genres.countGenres(sqlFilter(filter));
    }

    /** The index bar: the first letters of the names */
    @Transactional(readOnly = true)
    public IndexBar index(Filter filter) {
        return IndexBar.of(genres.genresIndex(sqlFilter(filter)));
    }

    @Transactional(readOnly = true)
    public ListPage<Genre> page(Filter filter, ListPage.Range range) {
        GenresFilter sql = sqlFilter(filter);
        int count = genres.countGenres(sql);

        List<Genre> items = new ArrayList<>();
        if (range.valid(count)) {
            for (NamedRow row : genres.findGenres(sql, range.offset(), range.limit())) {
                items.add(new Genre(row.id(), row.name(), IndexBar.keyOf(row.namesort())));
            }
        }
        return new ListPage<>(items, count);
    }

    /** The names of a track's genres, sorted like the list (Perl: genresQuery with track_id) */
    @Transactional(readOnly = true)
    public List<String> namesOfTrack(long trackId) {
        Filter filter = new Filter(null, null, null, null, trackId, null);
        return genres.findGenres(sqlFilter(filter), null, null).stream().map(NamedRow::name).toList();
    }

    /** Perl: genresQuery — search on namesearch; the artist Various Artists means the compilations */
    private GenresFilter sqlFilter(Filter f) {
        Long various = contributorService.variousArtistsObject().map(Contributor::getId).orElse(null);
        List<String> search = f.search() != null && !f.search().isEmpty()
                ? SearchPatterns.of(f.search(), settings.get(LibrarySettings.AREA).browse().searchSubstring()) : null;
        return new GenresFilter(search, f.year(), f.artistId(), f.albumId(), f.trackId(), f.genreIds(), various);
    }
}
