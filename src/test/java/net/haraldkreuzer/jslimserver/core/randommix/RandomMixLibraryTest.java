package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.core.library.AlbumList;
import net.haraldkreuzer.jslimserver.core.library.ArtistList;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog.MixTrack;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The genre filter of Random Mix (Perl: Plugin::getFilteredGenres and the condition of Mixer::getIdList). */
class RandomMixLibraryTest {

    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final RandomMixLibrary library = new RandomMixLibrary(catalog, mock(AlbumList.class),
            mock(ArtistList.class), mock(LibraryTracks.class));

    @BeforeEach
    void setUp() {
        when(catalog.allGenresSorted())
                .thenReturn(List.of(genre(1, "Jazz"), genre(2, "Pop"), genre(3, "Rock")));
    }

    private static Genre genre(long id, String name) {
        Genre genre = new Genre();
        genre.setId(id);
        genre.setName(name);
        return genre;
    }

    @Test
    void withNoGenreExcludedThereIsNoFilter() {
        assertThat(library.genreIds(null, Set.of())).isNull();
    }

    @Test
    void excludedGenresLeaveTheOthers() {
        assertThat(library.genreIds(null, Set.of("Pop"))).containsExactly(1L, 3L);
    }

    @Test
    void withAllGenresExcludedThereIsNoFilter() {
        // Perl: "If they've deselected all genres, this clause will be ignored by find, so all genres will be used."
        assertThat(library.genreIds(null, Set.of("Jazz", "Pop", "Rock"))).isNull();
    }

    @Test
    void theGenresOfACallGoFirst() {
        // Perl: include_genres of cliRequest (genres:, genre_id:)
        assertThat(library.genreIds(Set.of("Rock"), Set.of("Rock"))).containsExactly(3L);
    }

    @Test
    void theBalancedShuffleKeepsAllTracks() {
        when(catalog.mixTracks(null, null)).thenReturn(List.of(new MixTrack(1, 7L), new MixTrack(2, 7L),
                new MixTrack(3, 8L), new MixTrack(4, null)));
        assertThat(library.shuffledIds(MixType.TRACK, null, null, true, new Random(1)))
                .containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
    }
}
