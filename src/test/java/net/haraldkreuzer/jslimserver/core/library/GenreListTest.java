package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepositoryCustom.GenresFilter;
import net.haraldkreuzer.jslimserver.core.library.repository.NamedRow;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The genres of one track (Perl: genresQuery with track_id), the query a plugin asks instead of the repository */
class GenreListTest {

    private final GenreRepository genres = mock(GenreRepository.class);
    private final ContributorService contributorService = mock(ContributorService.class);
    private final SettingsStore settings = mock(SettingsStore.class);
    private final GenreList list = new GenreList(genres, contributorService, settings);

    @Test
    void theNamesOfATracksGenres_allOfThem() {
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(contributorService.variousArtistsObject()).thenReturn(Optional.empty());
        when(genres.findGenres(any(), isNull(), isNull()))
                .thenReturn(List.of(new NamedRow(1, "Art Pop", "ART POP"), new NamedRow(2, "Rock", "ROCK")));

        assertThat(list.namesOfTrack(7)).containsExactly("Art Pop", "Rock");

        ArgumentCaptor<GenresFilter> filter = ArgumentCaptor.forClass(GenresFilter.class);
        verify(genres).findGenres(filter.capture(), isNull(), isNull());
        assertThat(filter.getValue().trackId()).isEqualTo(7L);
        assertThat(filter.getValue().search()).isNull();
    }
}
