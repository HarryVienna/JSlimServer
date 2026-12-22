package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepositoryCustom.AlbumContributor;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepositoryCustom.AlbumRow;

import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepositoryCustom.AlbumsFilter;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The albums of the library as a list: which albums a filter selects, in which order, with which details (Perl:
 * Slim::Control::Queries albumsQuery — the decisions between the parameters and its SQL).
 */
@Service
public class AlbumList {

    /**
     * Which albums: null fields are no condition. A track or an album makes the rest of the filter void (Perl:
     * "ignore everything if $track_id or $album_id was specified").
     *
     * @param search      words of the album title (Perl: search)
     * @param artistId    albums on which this artist has one of the roles; Various Artists: the compilations
     * @param roles       the roles of the artist (Perl: role_id), null: the default roles
     * @param genreIds    albums with a track of one of these genres
     * @param compilation true: only compilations, false: none
     */
    public record Filter(Long trackId, Long albumId, String search, Long artistId, List<ContributorRole> roles,
                         Integer year, List<Long> genreIds, Boolean compilation) {

        public static final Filter ALL = new Filter(null, null, null, null, null, null, null, null);

        public Filter {
            roles = roles != null && !roles.isEmpty() ? List.copyOf(roles) : null;
            genreIds = genreIds != null ? List.copyOf(genreIds) : null;
        }

        public Filter withArtist(Long artist) {
            return new Filter(trackId, albumId, search, artist, roles, year, genreIds, compilation);
        }

        public Filter withRoles(List<ContributorRole> r) {
            return new Filter(trackId, albumId, search, artistId, r, year, genreIds, compilation);
        }

        public Filter withYear(Integer y) {
            return new Filter(trackId, albumId, search, artistId, roles, y, genreIds, compilation);
        }

        public Filter withGenres(List<Long> genres) {
            return new Filter(trackId, albumId, search, artistId, roles, year, genres, compilation);
        }

        public Filter withSearch(String s) {
            return new Filter(trackId, albumId, s, artistId, roles, year, genreIds, compilation);
        }

        public Filter withCompilation(Boolean c) {
            return new Filter(trackId, albumId, search, artistId, roles, year, genreIds, c);
        }

        /** Perl: one of the parameters that bypass the cache of the new albums is true (0 is false) */
        private boolean narrowed() {
            return search != null && !search.isEmpty() && !"0".equals(search) || Boolean.TRUE.equals(compilation)
                    || nonZero(artistId) || genreIds != null || nonZero(trackId) || nonZero(albumId)
                    || year != null && year != 0;
        }

        private static boolean nonZero(Long id) {
            return id != null && id != 0;
        }
    }

    /** What an entry carries besides the album itself */
    public enum Detail {
        /** the name of the album's artist (Perl: tag a — joins the contributors) */
        ARTIST,
        /** all artists of the album (Perl: tags aa/SS) */
        ARTISTS,
        /** no list of artists for a compilation (Perl: with tag w the compilation flag is known) */
        NO_ARTISTS_OF_COMPILATIONS
    }

    /**
     * An album of the list.
     *
     * @param title       the title, with the disc number unless the discs are grouped (Perl: tag l)
     * @param plainTitle  the title as it is stored (Perl: tag t)
     * @param artwork     the id of the track with the cover, or the URL of a remote cover
     * @param artistId    the album's main artist (Perl: albums.contributor)
     * @param artistName  the name of the artist (Detail.ARTIST); the main artist if the filter names another one
     * @param textKey     the letter the album sorts under, for the orders by title or artist, else null
     * @param artists     the artists of the album (Detail.ARTISTS), null if not asked or none
     */
    public record Album(long id, String title, String plainTitle, Integer year, String artwork, Integer disc,
                        Integer discCount, Boolean compilation, Float replayGain, Long artistId, String artistName,
                        String textKey, List<Named> artists) {

        /** The cover is a remote URL, not a track of the library */
        public boolean remoteArtwork() {
            return artwork != null && artwork.matches("^https?:.*");
        }
    }

    private final AlbumRepository albums;
    private final ContributorRepository contributors;
    private final ContributorService contributorService;
    private final SettingsStore settings;
    private final Translations translations;

    public AlbumList(AlbumRepository albums, ContributorRepository contributors, ContributorService contributorService,
                     SettingsStore settings, Translations translations) {
        this.translations = translations;
        this.albums = albums;
        this.contributors = contributors;
        this.contributorService = contributorService;
        this.settings = settings;
    }

    /** How many albums the filter selects in this order (Perl: albumsQuery tags:CC) */
    @Transactional(readOnly = true)
    public int count(Filter filter, AlbumSort sort) {
        return page(filter, sort, new ListPage.Range(0L, 0L), Set.of()).total();
    }

    /** The index bar of the list; none for the latest and the random albums (Perl: $page_key, tag Z) */
    @Transactional(readOnly = true)
    public Optional<IndexBar> index(Filter filter, AlbumSort sort) {
        if (sort.picks()) return Optional.empty();
        return Optional.of(IndexBar.of(albums.albumsIndex(sqlFilter(filter, sort, null, Set.of()))));
    }

    /**
     * A part of the list. The latest albums (added, changed) are at most as many as the pref newMusicLimit says, a page of random
     * albums at most itemsPerPage.
     */
    @Transactional(readOnly = true)
    public ListPage<Album> page(Filter filter, AlbumSort sort, ListPage.Range range, Set<Detail> details) {
        LibrarySettings library = settings.get(LibrarySettings.AREA);
        boolean narrowed = filter.narrowed();
        // ignore everything if $track_id or $album_id was specified
        boolean filtered = filter.trackId() == null && filter.albumId() == null;

        Long limit = null;
        List<Long> latestAlbumIds = null;
        int latestAlbumIdsCount = 0;

        if (filtered && sort.byTime()) {
            limit = (long) library.browse().newMusicLimit();
            range = capped(range, limit);

            // Unlike Perl: Perl takes the ids from its cache of the new albums, and not while scanning; Java has no
            // cache and reads at most newMusicLimit ids each time
            if (!narrowed) {
                List<Long> ids = albums.latestAlbumIds(sort, limit.intValue());
                latestAlbumIdsCount = ids.size();

                long start = range.index() != null ? range.index() : 0;
                // Perl: $start + scalar($quantity || scalar($limit)-1) — the slice is inclusive
                long end = start + (range.quantity() != null && range.quantity() != 0 ? range.quantity() : limit - 1);
                if (end >= ids.size()) end = ids.size() - 1;
                latestAlbumIds = start <= end ? ids.subList((int) start, (int) end + 1) : List.of();

                // reset $index, as we're already limiting results using the id list
                range = range.withIndex(0);
            }
        } else if (filtered && sort == AlbumSort.RANDOM) {
            limit = (long) library.browse().itemsPerPage();
            range = capped(range, limit);
        }

        AlbumsFilter sql = sqlFilter(filter, sort, latestAlbumIds, details);

        int count = 0;
        if (latestAlbumIds != null) {
            count = limit < latestAlbumIdsCount ? limit.intValue() : latestAlbumIdsCount;
            limit = null;
        }
        // Perl: $count ||= query — also when the id list was empty
        if (count == 0) count = albums.countAlbums(sql, limit);

        List<Album> items = new ArrayList<>();
        if (range.valid(count)) {
            // Limit the real query
            if (limit != null && range.quantity() == null) {
                range = new ListPage.Range(range.index() != null && range.index() != 0 ? range.index() : 0L, limit);
            }

            boolean groupDiscs = library.library().groupDiscs();
            List<Integer> artistsRoles = details.contains(Detail.ARTISTS)
                    ? contributorService.albumArtistsRoles(filter.roles()) : null;
            Long various = contributorService.variousArtistsObject().map(Contributor::getId).orElse(null);

            List<AlbumRow> rows = albums.findAlbums(sql, range.offset(), range.limit());
            Map<Long, String> albumArtistNames = loadAlbumArtistNames(rows, filter, details);
            Map<Long, List<AlbumContributor>> contributorsByAlbum = loadAlbumContributors(
                    rows, filter, details, artistsRoles, various);

            for (AlbumRow row : rows) {
                items.add(album(row, filter, sort, details, groupDiscs, albumArtistNames, contributorsByAlbum));
            }
        }
        return new ListPage<>(items, count);
    }

    /** Batches Bug-17542 album-artist lookups for rows whose main contributor differs from filter.artistId */
    private Map<Long, String> loadAlbumArtistNames(List<AlbumRow> rows, Filter filter, Set<Detail> details) {
        if (!details.contains(Detail.ARTIST) || filter.artistId() == null) return Map.of();
        Set<Long> needed = new LinkedHashSet<>();
        for (AlbumRow row : rows) {
            if (row.contributor() != null && !filter.artistId().equals(row.contributor())) {
                needed.add(row.contributor());
            }
        }
        if (needed.isEmpty()) return Map.of();
        Map<Long, String> names = new HashMap<>();
        for (Contributor c : contributors.findAllById(needed)) {
            if (c.getId() != null && c.getName() != null) names.put(c.getId(), c.getName());
        }
        return names;
    }

    /** Batches Detail.ARTISTS lookups for all eligible albums on the page */
    private Map<Long, List<AlbumContributor>> loadAlbumContributors(List<AlbumRow> rows, Filter filter,
                                                                    Set<Detail> details, List<Integer> artistsRoles,
                                                                    Long various) {
        if (artistsRoles == null) return Map.of();
        boolean skipCompilations = details.contains(Detail.NO_ARTISTS_OF_COMPILATIONS);
        List<Long> albumIds = new ArrayList<>();
        for (AlbumRow row : rows) {
            boolean compilationKnown = skipCompilations && Boolean.TRUE.equals(row.compilation());
            long albumContributor = row.contributor() != null ? row.contributor() : 0;
            if ((various == null || albumContributor != various) && !compilationKnown) {
                albumIds.add(row.id());
            }
        }
        if (albumIds.isEmpty()) return Map.of();
        return albums.albumContributors(albumIds, artistsRoles, filter.roles() != null);
    }

    /** Perl: Force quantity to not exceed max */
    private static ListPage.Range capped(ListPage.Range range, long limit) {
        return range.quantity() != null && range.quantity() > limit ? range.withQuantity(limit) : range;
    }

    /** Perl: albumsQuery — the filter of the SQL from the parameters and the prefs */
    private AlbumsFilter sqlFilter(Filter f, AlbumSort sort, List<Long> latestAlbumIds, Set<Detail> details) {
        List<String> search = null;
        Long contributorId = null;
        boolean joinContributorAlbum = false;
        List<Integer> roles = List.of();
        Boolean compilation = f.compilation();

        // ignore everything if $track_id or $album_id was specified
        if (f.trackId() == null && f.albumId() == null) {
            if (f.search() != null && !f.search().isEmpty()) {
                search = SearchPatterns.of(f.search(), settings.get(LibrarySettings.AREA).browse().searchSubstring());
            }

            if (f.artistId() != null) {
                // handle the case where we're asked for the VA id => return compilations
                Long various = contributorService.variousArtistsObject().map(Contributor::getId).orElse(null);
                if (f.artistId().equals(various)) {
                    compilation = true;
                } else {
                    contributorId = f.artistId();
                    joinContributorAlbum = true;
                    // only albums on which the contributor has a specific role?
                    roles = contributorService.artistRoles(f.roles());
                }
            } else if (f.roles() != null) {
                joinContributorAlbum = true;
                roles = contributorService.artistRoles(f.roles());
            }
        }

        return new AlbumsFilter(f.trackId(), f.albumId(), search, contributorId, joinContributorAlbum, roles, sort,
                latestAlbumIds, f.year(), f.genreIds(), compilation, details.contains(Detail.ARTIST));
    }

    /** Perl: albumsQuery — one entry of albums_loop */
    private Album album(AlbumRow row, Filter filter, AlbumSort sort, Set<Detail> details, boolean groupDiscs,
                        Map<Long, String> albumArtistNames, Map<Long, List<AlbumContributor>> contributorsByAlbum) {
        // Little function to construct nice title from title/disc counts
        String title = groupDiscs ? row.title() : addDiscNumberToAlbumTitle(row.title(), row.disc(), row.discc());

        String artistName = null;
        if (details.contains(Detail.ARTIST)) {
            artistName = row.contributorName();

            // Bug 17542: If the album artist is different from the current track's artist,
            // use the album artist instead of the track artist (if available)
            if (filter.artistId() != null && row.contributor() != null && !filter.artistId().equals(row.contributor())) {
                String albumArtist = albumArtistNames.get(row.contributor());
                if (albumArtist != null && !albumArtist.isEmpty() && !"0".equals(albumArtist)) artistName = albumArtist;
            }
        }

        // the letter of the index bar; none for the other orders (new, by year, random — as in Perl)
        String textKey = switch (sort) {
            case ARTFLOW, ARTISTALBUM -> IndexBar.keyOf(row.contributorNamesort());
            case ALBUM -> IndexBar.keyOf(row.titlesort());
            default -> null;
        };

        List<AlbumContributor> rawArtists = contributorsByAlbum.get(row.id());
        List<Named> artists = rawArtists != null && !rawArtists.isEmpty()
                ? rawArtists.stream().map(a -> new Named(a.id(), a.name())).toList()
                : null;

        return new Album(row.id(), title, row.title(), row.year(), row.artwork(), row.disc(), row.discc(),
                row.compilation(), row.replayGain(), row.contributor(), artistName, textKey, artists);
    }

    /** The details an entry carries */
    public static Set<Detail> details(Detail... details) {
        return details.length == 0 ? Set.of() : EnumSet.of(details[0], details);
    }

    /**
     * Perl: Slim::Music::Info::addDiscNumberToAlbumTitle — unless groupdiscs is set: append
     * " (Disc n of m)" to multi-disc album titles, unless the title already names the disc.
     */
    private String addDiscNumberToAlbumTitle(String title, Integer discNum, Integer discCount) {
        // If it seems like there is only one disc in the set, avoid adding "disc 1 of 1"
        if (discNum == null || discNum <= 0) return title;

        if (discCount != null) {
            if (discCount == 1) return title;
            if (discCount < 1) discCount = null; // errornous count
        }

        String discWord = translations.serverLookup("DISC");

        if (Pattern.compile("\\b((" + Pattern.quote(discWord) + ")|(Disc))\\s+\\d+", Pattern.CASE_INSENSITIVE)
                .matcher(title).find()) {
            return title;
        }

        if (discCount != null) {
            // add spaces to discNum to help plain text sorting
            int discCountLen = String.valueOf(discCount).length();
            return title + String.format(" (%s %" + discCountLen + "d %s %d)", discWord, discNum,
                    translations.serverLookup("OF"), discCount);
        }
        return title + " (" + discWord + " " + discNum + ")";
    }
}
