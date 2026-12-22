package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.DbUrls.DbItem;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.Year;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.YearRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What the db: URLs of favorites and presets name (Perl: _playlistXtracksCommand_parseDbItem). */
class DbUrlsTest {

    private final AlbumRepository albums = mock(AlbumRepository.class);
    private final ContributorRepository contributors = mock(ContributorRepository.class);
    private final GenreRepository genres = mock(GenreRepository.class);
    private final YearRepository years = mock(YearRepository.class);
    private final TrackRepository tracks = mock(TrackRepository.class);
    private final DbUrls dbUrls = new DbUrls(albums, contributors, genres, years, tracks);

    private static Album album(long id) {
        Album a = new Album();
        a.setId(id);
        return a;
    }

    private static Track track(long id, String contentType) {
        Track t = new Track();
        t.setId(id);
        t.setContent_type(contentType);
        return t;
    }

    @Test
    void anAlbumByItsEscapedTitleIsItsTracks() {
        when(albums.findFirstByTitle("70's Collection")).thenReturn(Optional.of(album(5)));

        assertThat(dbUrls.resolve("db:album.title=70's%20Collection"))
                .contains(new DbItem.Tracks(LibrarySelection.ALL.withAlbum(5L)));
    }

    @Test
    void theValueIsUtf8AndAPlusStaysAPlus() {
        Contributor c = new Contributor();
        c.setId(3L);
        when(contributors.findFirstByNameOrderByIdAsc("Björk+Friends")).thenReturn(Optional.of(c));

        assertThat(dbUrls.resolve("db:contributor.name=Bj%C3%B6rk+Friends"))
                .contains(new DbItem.Tracks(LibrarySelection.ALL.withArtist(3L)));
    }

    @Test
    void bytesThatAreNoUtf8StayLatin1() {
        assertThat(DbUrls.unescape("Bj%F6rk")).isEqualTo("Björk");
    }

    @Test
    void genreAndYearTogetherAreOneChoice() {
        Genre g = new Genre();
        g.setId(4L);
        Year y = new Year();
        y.setId(1977);
        when(genres.findByName("Rock")).thenReturn(Optional.of(g));
        when(years.findById(1977)).thenReturn(Optional.of(y));

        assertThat(dbUrls.resolve("db:genre.name=Rock&year.id=1977"))
                .contains(new DbItem.Tracks(LibrarySelection.ALL.withGenres(List.of(4L)).withYear(1977)));
    }

    @Test
    void whatIsNotInTheLibraryNamesNothing() {
        when(albums.findFirstByTitle("Gone")).thenReturn(Optional.empty());

        assertThat(dbUrls.resolve("db:album.title=Gone")).isEmpty();
        assertThat(dbUrls.resolve("db:album.nocolumn=x")).isEmpty();
        assertThat(dbUrls.resolve("db:nothing")).isEmpty();
        assertThat(dbUrls.resolve("file:///a.flac")).isEmpty();
    }

    @Test
    void aPlaylistIsAContainerAndATrackOnlyWithinTheOtherTerms() {
        Track playlist = track(9, "ssp");
        Track song = track(11, "flc");
        when(tracks.findById(9L)).thenReturn(Optional.of(playlist));
        when(tracks.findById(11L)).thenReturn(Optional.of(song));
        when(albums.findById(5L)).thenReturn(Optional.of(album(5)));

        assertThat(dbUrls.resolve("db:playlist.id=9&album.id=5")).contains(new DbItem.SavedPlaylist(playlist));
        assertThat(dbUrls.resolve("db:track.id=11&album.id=5"))
                .contains(new DbItem.Song(song, LibrarySelection.ALL.withAlbum(5L)));
    }

    @Test
    void aFolderIsNoTrack() {
        // Perl Bug 4790: a 'dir' track does not count — here folders are no tracks at all
        when(tracks.findByUrl("file:///music/")).thenReturn(Optional.empty());

        assertThat(dbUrls.resolve("db:track.url=file%3A%2F%2F%2Fmusic%2F")).isEmpty();
    }
}
