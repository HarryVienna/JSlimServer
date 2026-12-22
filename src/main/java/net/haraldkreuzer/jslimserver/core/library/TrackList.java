package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TagDataFilter;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackComment;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackContributor;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackGenre;


import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The tracks of the library as a list, and what is known of each: its columns, its album, its artists by role, its
 * genres and comments (Perl: Slim::Control::Queries _getTagDataForTracks — which tracks, and the extra queries of the
 * tags A/S, G/P, k). Only audio tracks, no playlists.
 */
@Service
public class TrackList {

    /**
     * Which tracks: null fields are no condition.
     *
     * @param search   words of the title
     * @param artistId tracks of the artist (any role); Various Artists: the tracks of the compilations
     * @param roles    the roles of the artist whose name each track carries (Detail.ARTIST), null: the default roles
     * @param trackIds only these tracks (the tracks of a queue or a playlist), in no particular order
     * @param patterns  LIKE patterns on a field, any of them (the "All Songs" of a search), null: none
     */
    public record Filter(String search, Long albumId, Integer year, List<Long> genreIds, Long artistId, Long trackId,
                         List<ContributorRole> roles, List<Long> trackIds, PatternSearch patterns) {

        public static final Filter ALL = new Filter(null, null, null, null, null, null, null, null, null);

        public Filter {
            genreIds = genreIds != null ? List.copyOf(genreIds) : null;
            roles = roles != null && !roles.isEmpty() ? List.copyOf(roles) : null;
            trackIds = trackIds != null ? List.copyOf(trackIds) : null;
        }

        /** The data of these tracks */
        public static Filter of(List<Long> trackIds) {
            return new Filter(null, null, null, null, null, null, null, trackIds, null);
        }
    }

    /** The field a search of patterns looks at: the title, the name of the artist, the title of the album */
    public enum SearchField { TITLE, ARTIST, ALBUM }

    /**
     * LIKE patterns on a field, any of them (Perl: search:sql=… of the "All Songs" of a search). The artist is the one
     * the track list joins (Detail.ARTIST), the album the album of the track.
     */
    public record PatternSearch(SearchField field, List<String> patterns) {
        public PatternSearch {
            patterns = List.copyOf(patterns);
        }
    }

    /** What is read besides the track itself */
    public enum Detail {
        /** the first genre (Perl: tags g/p) */
        GENRE,
        /** the artist in one of the roles (Perl: tags a/s) */
        ARTIST,
        /** the album (Perl: tags l/q/J/C/X) */
        ALBUM,
        /** all artists by role (Perl: tags A/S) */
        ARTISTS,
        /** all genres (Perl: tags G/P) */
        GENRES,
        /** the comments (Perl: tag k) */
        COMMENTS
    }

    /**
     * A track of the list.
     *
     * @param row      the columns of the track and of the joined genre, artist and album
     * @param artists  the artists by role (Detail.ARTISTS), in the order of the roles, highest first
     * @param genres   the genres (Detail.GENRES), by name
     * @param comments the comments (Detail.COMMENTS)
     */
    public record Track(TrackTagRow row, Map<ContributorRole, List<Named>> artists, List<Named> genres,
                        List<String> comments) {
    }

    private final TrackRepository tracks;
    private final ContributorService contributorService;
    private final SettingsStore settings;

    public TrackList(TrackRepository tracks, ContributorService contributorService, SettingsStore settings) {
        this.tracks = tracks;
        this.contributorService = contributorService;
        this.settings = settings;
    }

    /** How many tracks the filter selects (Perl: tags CC) */
    @Transactional(readOnly = true)
    public int count(Filter filter) {
        return tracks.countTagData(sqlFilter(filter, null, Set.of()));
    }

    /** A part of the list, in the order given (null: the order of the query) */
    @Transactional(readOnly = true)
    public ListPage<Track> page(Filter filter, TrackSort sort, ListPage.Range range, Set<Detail> details) {
        TagDataFilter sql = sqlFilter(filter, sort, details);
        int total = tracks.countTagData(sql);
        if (!range.valid(total)) return new ListPage<>(List.of(), total);
        return new ListPage<>(read(sql, range.offset(), range.limit(), details), total);
    }

    /** All tracks the filter selects, in the order given (null: the order of the query) */
    @Transactional(readOnly = true)
    public List<Track> all(Filter filter, TrackSort sort, Set<Detail> details) {
        return read(sqlFilter(filter, sort, details), null, null, details);
    }

    /** Perl: _getTagDataForTracks — the filter of the SQL and the joins the details need */
    private TagDataFilter sqlFilter(Filter f, TrackSort sort, Set<Detail> details) {
        List<String> search = f.search() != null && !f.search().isEmpty() && !"0".equals(f.search())
                ? SearchPatterns.of(f.search(), settings.get(LibrarySettings.AREA).browse().searchSubstring()) : null;

        // Perl: if ( my $contributorId = $args->{contributorId} ) — VA id means compilations
        Long artistId = f.artistId() != null && f.artistId() != 0 ? f.artistId() : null;
        boolean variousArtists = artistId != null && contributorService.variousArtistsObject()
                .map(Contributor::getId).map(artistId::equals).orElse(false);

        // only albums on which the contributor has a specific role?
        List<Integer> roles = details.contains(Detail.ARTIST) ? contributorService.artistRoles(f.roles()) : List.of();

        PatternSearch p = f.patterns();
        if (p != null && p.field() == SearchField.TITLE) {
            search = search != null ? search : p.patterns();
        }
        return new TagDataFilter(search, nonZero(f.albumId()), nonZero(f.trackId()),
                f.year() != null && f.year() != 0 ? f.year() : null, f.genreIds(), artistId, variousArtists,
                f.trackIds(), details.contains(Detail.GENRE), details.contains(Detail.ARTIST), roles,
                details.contains(Detail.ALBUM), sort,
                p != null && p.field() == SearchField.ARTIST ? p.patterns() : null,
                p != null && p.field() == SearchField.ALBUM ? p.patterns() : null);
    }

    private static Long nonZero(Long id) {
        return id != null && id != 0 ? id : null;
    }

    private List<Track> read(TagDataFilter sql, Long offset, Long limit, Set<Detail> details) {
        // Results are stored by track ID, and we also store the order the data is returned in
        Map<Long, TrackTagRow> rows = new LinkedHashMap<>();
        for (TrackTagRow row : tracks.findTagData(sql, offset, limit)) rows.put(row.id(), row);
        List<Long> ids = new ArrayList<>(rows.keySet());

        // For tag A/S we have to run 1 additional query
        Map<Long, Map<ContributorRole, List<Named>>> artists = new LinkedHashMap<>();
        if (details.contains(Detail.ARTISTS)) {
            for (TrackContributor c : tracks.trackContributors(ids)) {
                artists.computeIfAbsent(c.track(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(ContributorRole.fromId(c.role()), k -> new ArrayList<>())
                        .add(new Named(c.id(), c.name()));
            }
        }

        // Same thing for G/P, multiple genres requires another query
        Map<Long, List<Named>> genres = new LinkedHashMap<>();
        if (details.contains(Detail.GENRES)) {
            for (TrackGenre g : tracks.trackGenres(ids)) {
                genres.computeIfAbsent(g.track(), k -> new ArrayList<>()).add(new Named(g.id(), g.name()));
            }
        }

        // And same for comments
        Map<Long, List<String>> comments = new LinkedHashMap<>();
        if (details.contains(Detail.COMMENTS)) {
            for (TrackComment c : tracks.trackComments(ids)) {
                comments.computeIfAbsent(c.track(), k -> new ArrayList<>()).add(c.value());
            }
        }

        List<Track> result = new ArrayList<>();
        rows.forEach((id, row) -> result.add(new Track(row, artists.getOrDefault(id, Map.of()),
                genres.getOrDefault(id, List.of()), comments.getOrDefault(id, List.of()))));
        return result;
    }

    /** The details an entry carries */
    public static Set<Detail> details(Detail... details) {
        return details.length == 0 ? Set.of() : EnumSet.of(details[0], details);
    }
}
