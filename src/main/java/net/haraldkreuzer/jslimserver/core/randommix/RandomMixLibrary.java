package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.core.library.AlbumList;
import net.haraldkreuzer.jslimserver.core.library.ArtistList;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog.MixTrack;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.Shuffles;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * What a Random Mix takes from the library (Perl: Slim::Plugin::RandomPlay::Mixer getIdList, getRandomYear, findAndAdd;
 * Plugin getFilteredGenres): the ids of a kind of mix with the genre filter, shuffled, and the queue items of the
 * chosen ones.
 */
@Component
public class RandomMixLibrary {

    private final LibraryCatalog catalog;
    private final AlbumList albums;
    private final ArtistList artists;
    private final LibraryTracks libraryTracks;

    public RandomMixLibrary(LibraryCatalog catalog, AlbumList albums, ArtistList artists,
                            LibraryTracks libraryTracks) {
        this.catalog = catalog;
        this.albums = albums;
        this.artists = artists;
        this.libraryTracks = libraryTracks;
    }

    /** The genres of the library by name, sorted (Perl: getGenres) */
    @Transactional(readOnly = true)
    public List<String> genreNames() {
        return catalog.allGenresSorted().stream().map(Genre::getName).toList();
    }

    /**
     * Perl: getFilteredGenres and the condition of getIdList — "Only look for genre tracks if we have some, but not
     * all genres selected": the ids of the genres the mix takes, null for no filter.
     *
     * @param only     the genres a client named for this mix (Perl: include_genres), null: the setting
     * @param excluded the genres of the setting no mix takes (Perl: exclude_genres)
     */
    @Transactional(readOnly = true)
    public List<Long> genreIds(Set<String> only, Set<String> excluded) {
        List<Genre> all = catalog.allGenresSorted();
        List<Long> included = all.stream()
                .filter(genre -> only != null ? only.contains(genre.getName()) : !excluded.contains(genre.getName()))
                .map(Genre::getId)
                .toList();
        return included.isEmpty() || included.size() == all.size() ? null : included;
    }

    /**
     * Perl: getIdList — the ids of the kind, shuffled: the tracks (of the year), with the balanced shuffle if asked
     * (Perl: useBalancedShuffle), or the albums or artists (Perl: the queries albums and artists with genre_id)
     */
    @Transactional(readOnly = true)
    public List<Long> shuffledIds(MixType type, List<Long> genreIds, Integer year, boolean balanced, Random random) {
        return switch (type) {
            case TRACK, YEAR -> shuffledTracks(catalog.mixTracks(genreIds, type == MixType.YEAR ? year : null),
                    balanced, random);
            case ALBUM -> shuffled(albums.page(AlbumList.Filter.ALL.withGenres(genreIds), AlbumSort.ALBUM,
                    ListPage.Range.ALL, AlbumList.details()).items().stream().map(AlbumList.Album::id).toList(), random);
            case CONTRIBUTOR -> shuffled(artists.page(ArtistList.Filter.ALL.withGenres(genreIds), ListPage.Range.ALL)
                    .items().stream().map(ArtistList.Artist::id).toList(), random);
        };
    }

    /** Perl: getRandomYear — the years of the tracks with the genre filter, in random order */
    @Transactional(readOnly = true)
    public List<Integer> shuffledYears(List<Long> genreIds, Random random) {
        List<Integer> years = new ArrayList<>(catalog.mixYears(genreIds));
        Shuffles.fisherYates(years, random);
        return years;
    }

    /**
     * Perl: findAndAdd — playlist loadtracks|addtracks track.id=, album.id=, contributor.id=: the tracks of the
     * chosen ids, in the order they play
     */
    @Transactional(readOnly = true)
    public List<QueueItem> items(MixType type, List<Long> ids) {
        List<QueueItem> items = new ArrayList<>();
        if (type.byTracks()) {
            Map<Long, Track> byId = new HashMap<>();
            catalog.tracksByIds(ids).forEach(track -> byId.put(track.getId(), track));
            for (Long id : ids) {
                Track track = byId.get(id);
                if (track != null) items.add(new LibraryTrack(track.getId(), track.getUrl()));
            }
        } else {
            for (Long id : ids) {
                LibrarySelection selection = type == MixType.ALBUM
                        ? LibrarySelection.ALL.withAlbum(id) : LibrarySelection.ALL.withArtist(id);
                libraryTracks.of(selection).forEach(t -> items.add(new LibraryTrack(t.getId(), t.getUrl())));
            }
        }
        return items;
    }

    private static List<Long> shuffledTracks(List<MixTrack> found, boolean balanced, Random random) {
        if (!balanced) return shuffled(found.stream().map(MixTrack::trackId).toList(), random);
        Map<Long, Object> artistOf = new LinkedHashMap<>();
        // a track without primary artist is a group of its own
        for (MixTrack track : found) artistOf.put(track.trackId(),
                track.artistId() != null ? track.artistId() : "track-" + track.trackId());
        return Shuffles.balanced(artistOf, random);
    }

    private static List<Long> shuffled(List<Long> ids, Random random) {
        List<Long> list = new ArrayList<>(ids);
        Shuffles.fisherYates(list, random);
        return list;
    }
}
