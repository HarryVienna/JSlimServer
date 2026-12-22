package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.SearchSort;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackSearch;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The tracks a choice from the library plays, in the order they play (Perl: Slim::Control::Commands
 * _playlistXtracksCommand_parseSearchTerms — the rules between the terms and the track search). Only audio tracks.
 */
@Service
public class LibraryTracks {

    private final TrackRepository trackRepository;
    private final ContributorService contributorService;

    public LibraryTracks(TrackRepository trackRepository, ContributorService contributorService) {
        this.trackRepository = trackRepository;
        this.contributorService = contributorService;
    }

    /** The tracks of the selection, in the order they play */
    @Transactional(readOnly = true)
    public List<Track> of(LibrarySelection selection) {
        List<Long> ids = trackRepository.searchTrackIds(search(selection));
        Map<Long, Track> byId = new HashMap<>();
        trackRepository.findAllById(ids).forEach(t -> byId.put(t.getId(), t));
        List<Track> tracks = new ArrayList<>();
        for (Long id : ids) {
            Track t = byId.get(id);
            if (t != null) tracks.add(t);
        }
        return tracks;
    }

    /**
     * Perl: playlistXalbumCommand — the tracks whose genre, artist, album and title are LIKE the given names, in the
     * order they play. A name is a condition only if it is given, not empty and without a "*" (Perl: specified, ne
     * ''); a given name that is false in Perl ("0") makes it find nothing (Perl: { like => [] }, that is 0=1).
     */
    @Transactional(readOnly = true)
    public List<Track> byNames(String genre, String artist, String album, String title) {
        String[] names = {genre, artist, album, title};
        for (int i = 0; i < names.length; i++) {
            if (names[i] == null || names[i].isEmpty() || names[i].contains("*")) names[i] = null;
            else if (names[i].equals("0")) return List.of();
        }
        return of(LibrarySelection.ALL.withNames(
                new LibrarySelection.NamesLike(names[0], names[1], names[2], names[3])));
    }

    /** Perl: the rules of _playlistXtracksCommand_parseSearchTerms, from the terms to the search */
    TrackSearch search(LibrarySelection s) {
        Long albumId = s.albumId();
        Long artistId = s.artistId();
        Integer year = s.year();
        Integer compilation = s.compilation();
        LibrarySelection.NamesLike names = s.names() != null ? s.names()
                : new LibrarySelection.NamesLike(null, null, null, null);

        // the conditions on the album table join it (Perl: album.* — not album.id, which is the track's album)
        boolean joinAlbum = compilation != null || s.albumSearch() != null || names.album() != null;

        // a list that spans albums plays by album (Perl: the join mapping of genre., album., year., contributor.)
        boolean hasRoles = s.roles() != null && !s.roles().isEmpty();
        SearchSort sort = joinAlbum || s.genreIds() != null || year != null || artistId != null || hasRoles
                || s.artistSearch() != null || names.genre() != null || names.artist() != null
                ? SearchSort.ALBUM : null;
        if (sort == SearchSort.ALBUM && s.order() == LibrarySelection.Order.YEAR_FIRST) sort = SearchSort.ALBUM_YEAR;

        // Various Artists are the compilations (Perl: contributor.id of the VA object → album.compilation = 1)
        Long various = contributorService.variousArtistsObject().map(c -> c.getId()).orElse(null);
        if (artistId != null && various != null && artistId.equals(various)) {
            compilation = 1;
            joinAlbum = true;
        }
        // Bug 2271 - allow VA albums
        if (compilation != null && compilation == 1) artistId = null;

        List<Integer> roleIds = hasRoles ? contributorService.artistRoles(s.roles()) : null;

        // there is no explicit relationship between Track and Year: an album wins, else the year of the album
        if (albumId != null && year != null) {
            year = null;
        } else if (year != null) {
            joinAlbum = true;
        }

        // a sort the server does not know: the order of the tracks (Perl: order_by with the raw value, not ported)
        if (s.order() == LibrarySelection.Order.TRACKS) sort = null;

        if (sort == SearchSort.ALBUM || sort == SearchSort.ALBUM_YEAR) {
            // no album sort for one album; else the album has to be joined for the sort (Bug: 3629)
            if (albumId != null) sort = null;
            else joinAlbum = true;
        }

        return new TrackSearch(s.trackId(), albumId, artistId, roleIds, s.genreIds(), year, compilation, s.titleSearch(),
                s.artistSearch(), s.albumSearch(), names.genre(), names.artist(), names.album(), names.title(),
                joinAlbum, sort, s.offset(), s.limit());
    }
}
