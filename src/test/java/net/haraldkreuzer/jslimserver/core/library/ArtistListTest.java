package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.NamedRow;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The artists list with Various Artists at its head (Perl: Queries.pm artistsQuery with _fixCount): the entry comes
 * only in the first part, the later parts move up by one.
 */
class ArtistListTest {

    private static final long VA = 100;

    private final ContributorRepository contributors = mock(ContributorRepository.class);
    private final ContributorService contributorService = mock(ContributorService.class);
    private final SettingsStore settings = mock(SettingsStore.class);
    private final ArtistList artists;

    ArtistListTest() {
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        SortText sortText = new SortText(settings);
        artists = new ArtistList(contributors, contributorService, settings, TestTexts.TRANSLATIONS, sortText);

        Contributor va = new Contributor();
        va.setId(VA);
        va.setName("Various Artists");
        va.setNamesort("VARIOUS ARTISTS");
        when(contributorService.useUnifiedArtistsList()).thenReturn(true);
        when(contributorService.variousArtistsObject()).thenReturn(Optional.of(va));
        when(contributorService.listedArtistRoles(any())).thenReturn(List.of(1, 5));

        // five artists, two compilations
        when(contributors.countArtistsMatching(any())).thenReturn(5);
        when(contributors.countCompilations(any())).thenReturn(2);
        when(contributors.findArtists(any(), anyLong(), anyLong())).thenAnswer(call -> {
            long offset = call.getArgument(1), limit = call.getArgument(2);
            return LongStream.range(offset, Math.min(offset + limit, 5))
                    .mapToObj(i -> new NamedRow(i + 1, "Artist " + (i + 1), "ARTIST " + (i + 1))).toList();
        });
    }

    private List<Long> ids(long index, long quantity) {
        return artists.page(ArtistList.Filter.ALL, new ListPage.Range(index, quantity)).items().stream()
                .map(ArtistList.Artist::id).toList();
    }

    @Test
    void variousArtistsComesFirst_inPlaceOfTheLastOfTheFirstPart() {
        ListPage<ArtistList.Artist> page = artists.page(ArtistList.Filter.ALL, new ListPage.Range(0L, 3L));

        assertThat(page.total()).isEqualTo(6);
        assertThat(page.items()).extracting(ArtistList.Artist::id).containsExactly(VA, 1L, 2L);
        // Bug 11070: no large V at the beginning of the list
        assertThat(page.items().getFirst().textKey()).isEqualTo(" ");
        assertThat(page.items().get(1).textKey()).isEqualTo("A");
    }

    @Test
    void theLaterPartsMoveUpByOne_acrossTheBorder() {
        assertThat(ids(3, 3)).containsExactly(3L, 4L, 5L);
        assertThat(ids(5, 3)).containsExactly(5L);
        // the whole list in parts of three: every artist once
        assertThat(Stream.of(ids(0, 3), ids(3, 3)).flatMap(List::stream))
                .containsExactly(VA, 1L, 2L, 3L, 4L, 5L);
    }

    @Test
    void artists01_withVariousArtists_isOnlyVariousArtists() {
        // Perl: "XXX for 'artists 0 1' with VA we need to force valid to 1"
        assertThat(ids(0, 1)).containsExactly(VA);
    }

    @Test
    void aSearchShowsNoVariousArtists() {
        ListPage<ArtistList.Artist> page = artists.page(ArtistList.Filter.ALL.withSearch("art"),
                new ListPage.Range(0L, 3L));

        assertThat(page.total()).isEqualTo(5);
        assertThat(page.items()).extracting(ArtistList.Artist::id).containsExactly(1L, 2L, 3L);
    }

    @Test
    void withoutCompilationsThereIsNoVariousArtists() {
        when(contributors.countCompilations(any())).thenReturn(0);

        assertThat(artists.page(ArtistList.Filter.ALL, new ListPage.Range(0L, 3L)).total()).isEqualTo(5);
        assertThat(ids(0, 3)).containsExactly(1L, 2L, 3L);
    }
}
