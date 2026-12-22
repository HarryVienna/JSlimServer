package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;


import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TagDataFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * How many albums, artists, genres and tracks the library has — as the lists of the clients count them (Perl:
 * Slim::Schema->totals, the counts of albums/artists/genres/titles 0 1 tags:CC): the lists without a filter, the
 * artists with "Various Artists" as one more entry where the list shows it.
 */
@Service
public class LibraryTotals {

    private final AlbumList albumList;
    private final ArtistList artistList;
    private final GenreList genreList;
    private final TrackRepository trackRepository;

    public LibraryTotals(AlbumList albumList, ArtistList artistList, GenreList genreList,
                         TrackRepository trackRepository) {
        this.albumList = albumList;
        this.artistList = artistList;
        this.genreList = genreList;
        this.trackRepository = trackRepository;
    }

    public record Totals(int albums, int artists, int genres, int tracks) {
    }

    @Transactional(readOnly = true)
    public Totals totals() {
        return new Totals(albumList.count(AlbumList.Filter.ALL, AlbumSort.ALBUM), artistList.count(ArtistList.Filter.ALL),
                genreList.count(GenreList.Filter.ALL), tracks());
    }

    /** the total play time of all tracks in seconds (Perl: Slim::Schema->totalTime) */
    @Transactional(readOnly = true)
    public double totalTime() {
        Double time = trackRepository.totalTime();
        return time != null ? time : 0;
    }

    private int tracks() {
        return trackRepository.countTagData(new TagDataFilter(null, null, null, null, null, null, false, null, false,
                false, List.of(), false, null, null, null));
    }
}
