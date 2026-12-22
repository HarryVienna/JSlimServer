package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.LibraryNames.AlbumCaption;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The names of library objects by id, for the messages about them (Perl: playlistcontrolCommand's info and artwork) */
class LibraryNamesTest {

    private final GenreRepository genres = mock(GenreRepository.class);
    private final ContributorRepository contributors = mock(ContributorRepository.class);
    private final AlbumRepository albums = mock(AlbumRepository.class);
    private final LibraryNames names = new LibraryNames(genres, contributors, albums);

    private static Genre genre(long id, String name) {
        Genre genre = new Genre();
        genre.setId(id);
        genre.setName(name);
        return genre;
    }

    @Test
    void theGenresInTheOrderOfTheIds_unknownOnesLeftOut() {
        when(genres.findAllById(List.of(4L, 3L, 9L))).thenReturn(List.of(genre(3, "Pop"), genre(4, "Rock")));

        assertThat(names.genres(List.of(4L, 3L, 9L))).containsExactly("Rock", "Pop");
    }

    @Test
    void theArtist() {
        Contributor placebo = new Contributor();
        placebo.setName("Placebo");
        when(contributors.findById(7L)).thenReturn(Optional.of(placebo));

        assertThat(names.artist(7)).contains("Placebo");
        assertThat(names.artist(8)).isEmpty();
    }

    /** Perl: $album->title, $album->contributors->first->name, $album->artwork */
    @Test
    void theAlbumWithItsArtistAndCover() {
        Contributor placebo = new Contributor();
        placebo.setName("Placebo");
        Album meds = new Album();
        meds.setTitle("Meds");
        meds.setContributor(placebo);
        meds.setArtwork("ab9d3250");
        Album noArtist = new Album();
        noArtist.setTitle("Untitled");
        when(albums.findById(5L)).thenReturn(Optional.of(meds));
        when(albums.findById(6L)).thenReturn(Optional.of(noArtist));

        assertThat(names.album(5)).contains(new AlbumCaption("Meds", "Placebo", "ab9d3250"));
        assertThat(names.album(6)).contains(new AlbumCaption("Untitled", null, null));
        assertThat(names.album(7)).isEmpty();
    }
}
