package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.SearchSort;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackSearch;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The rules from a choice of the library to its track search (Perl: _playlistXtracksCommand_parseSearchTerms). */
class LibraryTracksTest {

    private static final long VARIOUS = 7;

    private final LibraryTracks tracks;
    private final TrackRepository repository = mock(TrackRepository.class);

    LibraryTracksTest() {
        ContributorService contributors = mock(ContributorService.class);
        Contributor va = new Contributor();
        va.setId(VARIOUS);
        when(contributors.variousArtistsObject()).thenReturn(Optional.of(va));
        tracks = new LibraryTracks(repository, contributors);
    }

    private TrackSearch byNames(String genre, String artist, String album, String title) {
        tracks.byNames(genre, artist, album, title);
        ArgumentCaptor<TrackSearch> search = ArgumentCaptor.forClass(TrackSearch.class);
        verify(repository).searchTrackIds(search.capture());
        return search.getValue();
    }

    @Test
    void namesAreLikeConditionsOnTheNamesThemselves() {
        // Perl: playlistXalbumCommand — { 'genre.name' => { like => [$genre] } } …, the names as given
        TrackSearch s = byNames("7%", "after the fire", "70's%", "%pie%");
        assertThat(s.genreName()).isEqualTo("7%");
        assertThat(s.contributorName()).isEqualTo("after the fire");
        assertThat(s.albumTitle()).isEqualTo("70's%");
        assertThat(s.trackTitle()).isEqualTo("%pie%");
        assertThat(s.joinAlbum()).isTrue();
        assertThat(s.sort()).isEqualTo(SearchSort.ALBUM);
        assertThat(s.nameSearch()).isNull();
        assertThat(s.genreIds()).isNull();
    }

    @Test
    void aNameWithAStarOrEmptyIsNoCondition() {
        // Perl: specified() is false for any value with a "*"; '' is no condition
        TrackSearch s = byNames("*", "Pop*", "", null);
        assertThat(s.genreName()).isNull();
        assertThat(s.contributorName()).isNull();
        assertThat(s.albumTitle()).isNull();
        assertThat(s.sort()).isNull();
    }

    @Test
    void onlyATitlePlaysInTrackOrder() {
        // Perl: me.title sets no album sort
        TrackSearch s = byNames(null, null, null, "Popcorn");
        assertThat(s.trackTitle()).isEqualTo("Popcorn");
        assertThat(s.sort()).isNull();
        assertThat(s.joinAlbum()).isFalse();
    }

    @Test
    void aNameZeroFindsNothing() {
        // Perl: _playlistXalbum_singletonRef('0') is [], { like => [] } is 0=1
        assertThat(tracks.byNames(null, null, null, "0")).isEmpty();
        assertThat(tracks.byNames("0", "Hot Butter", null, null)).isEmpty();
        verify(repository, never()).searchTrackIds(any());
    }

    private TrackSearch search(LibrarySelection selection) {
        return tracks.search(selection);
    }

    @Test
    void oneAlbumPlaysInTrackOrderWithoutJoiningTheAlbum() {
        TrackSearch s = search(LibrarySelection.ALL.withAlbum(5L));
        assertThat(s.albumId()).isEqualTo(5L);
        assertThat(s.sort()).isNull();
        assertThat(s.joinAlbum()).isFalse();
    }

    @Test
    void oneTrackIsAConditionOfItsOwn() {
        // Perl: track.id → me.id, alone or with the other terms
        TrackSearch s = search(LibrarySelection.ALL.withTrack(904L));
        assertThat(s.trackId()).isEqualTo(904L);
        assertThat(s.sort()).isNull();
        assertThat(search(LibrarySelection.ALL.withTrack(904L).withAlbum(5L)).albumId()).isEqualTo(5L);
    }

    @Test
    void anArtistPlaysByAlbum() {
        TrackSearch s = search(LibrarySelection.ALL.withArtist(12L));
        assertThat(s.contributorId()).isEqualTo(12L);
        assertThat(s.sort()).isEqualTo(SearchSort.ALBUM);
        assertThat(s.joinAlbum()).isTrue();
    }

    @Test
    void variousArtistsAreTheCompilations() {
        TrackSearch s = search(LibrarySelection.ALL.withArtist(VARIOUS));
        assertThat(s.contributorId()).isNull();
        assertThat(s.compilation()).isEqualTo(1);
        assertThat(s.joinAlbum()).isTrue();
        assertThat(s.sort()).isEqualTo(SearchSort.ALBUM);
    }

    @Test
    void anAlbumWinsOverAYear() {
        TrackSearch s = search(LibrarySelection.ALL.withAlbum(5L).withYear(2006));
        assertThat(s.albumYear()).isNull();
        assertThat(s.sort()).isNull();
    }

    @Test
    void aYearIsTheYearOfTheAlbumAndPlaysByAlbumOrYearFirst() {
        TrackSearch s = search(LibrarySelection.ALL.withYear(2006));
        assertThat(s.albumYear()).isEqualTo(2006);
        assertThat(s.joinAlbum()).isTrue();
        assertThat(s.sort()).isEqualTo(SearchSort.ALBUM);

        assertThat(search(LibrarySelection.ALL.withYear(2006).withOrder(LibrarySelection.Order.YEAR_FIRST)).sort())
                .isEqualTo(SearchSort.ALBUM_YEAR);
    }

    @Test
    void anUnknownSortKeepsTheOrderOfTheTracks() {
        TrackSearch s = search(LibrarySelection.ALL.withArtist(12L).withOrder(LibrarySelection.Order.TRACKS));
        assertThat(s.sort()).isNull();
        assertThat(s.joinAlbum()).isFalse();
    }

    @Test
    void aTitleSearchAloneHasNoAlbumSort() {
        TrackSearch s = search(LibrarySelection.ALL.withTitleSearch(List.of("%meds%")));
        assertThat(s.titleSearch()).containsExactly("%meds%");
        assertThat(s.sort()).isNull();
        assertThat(s.joinAlbum()).isFalse();
    }

    @Test
    void aGenreWithAnArtistPlaysByAlbum() {
        TrackSearch s = search(LibrarySelection.ALL.withGenres(List.of(3L)).withArtist(12L));
        assertThat(s.genreIds()).containsExactly(3L);
        assertThat(s.contributorId()).isEqualTo(12L);
        assertThat(s.sort()).isEqualTo(SearchSort.ALBUM);
        assertThat(s.joinAlbum()).isTrue();
    }
}
