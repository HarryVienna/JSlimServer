package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The names of library objects by their id, for the messages about them (Perl: playlistcontrolCommand — the info line
 * and artwork of the popup; RandomPlay chooseGenre). An id that names nothing has no name.
 */
@Component
public class LibraryNames {

    /**
     * An album as a message shows it (Perl: $album->title, $album->contributors->first->name, $album->artwork)
     *
     * @param artist  the album's main artist, null for none
     * @param artwork the cover of the album, null for none
     */
    public record AlbumCaption(String title, String artist, String artwork) {
    }

    private final GenreRepository genres;
    private final ContributorRepository contributors;
    private final AlbumRepository albums;

    public LibraryNames(GenreRepository genres, ContributorRepository contributors, AlbumRepository albums) {
        this.genres = genres;
        this.contributors = contributors;
        this.albums = albums;
    }

    /** The names of the genres in the order of their ids */
    @Transactional(readOnly = true)
    public List<String> genres(List<Long> ids) {
        Map<Long, String> names = genres.findAllById(ids).stream()
                .collect(Collectors.toMap(Genre::getId, Genre::getName, (a, b) -> a));
        return ids.stream().map(names::get).filter(Objects::nonNull).toList();
    }

    /** The name of the artist */
    @Transactional(readOnly = true)
    public Optional<String> artist(long id) {
        return contributors.findById(id).map(Contributor::getName);
    }

    /** The album as a message shows it */
    @Transactional(readOnly = true)
    public Optional<AlbumCaption> album(long id) {
        return albums.findById(id).map(album -> new AlbumCaption(album.getTitle(),
                Optional.ofNullable(album.getContributor()).map(Contributor::getName).orElse(null),
                album.getArtwork()));
    }
}
