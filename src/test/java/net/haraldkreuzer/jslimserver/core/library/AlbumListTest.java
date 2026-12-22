package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepositoryCustom.AlbumContributor;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepositoryCustom.AlbumRow;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AlbumList batches contributor and album-artist lookups per page instead of issuing N+1 queries, and passes
 * newMusicLimit directly to {@link AlbumRepository#latestAlbumIds(AlbumSort, int)}.
 */
class AlbumListTest {

    private final AlbumRepository albums = mock(AlbumRepository.class);
    private final ContributorRepository contributors = mock(ContributorRepository.class);
    private final ContributorService contributorService = mock(ContributorService.class);
    private final SettingsStore settings = mock(SettingsStore.class);
    private final AlbumList albumList;

    AlbumListTest() {
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        when(contributorService.variousArtistsObject()).thenReturn(Optional.empty());
        when(contributorService.artistRoles(any())).thenReturn(List.of(1, 5));
        when(contributorService.albumArtistsRoles(any())).thenReturn(List.of(1, 5));
        albumList = new AlbumList(albums, contributors, contributorService, settings, TestTexts.TRANSLATIONS);
    }

    @Test
    void pageBatchesAlbumArtistsAndContributorsInOneQueryEach() {
        List<AlbumRow> rows = LongStream.rangeClosed(1, 10)
                .mapToObj(id -> new AlbumRow(id, "Album " + id, "ALBUM " + id, null, null, 2020,
                        null, false, null, 100 + id, "Track Artist", "TRACK ARTIST"))
                .toList();
        when(albums.countAlbums(any(), any())).thenReturn(10);
        when(albums.findAlbums(any(), anyLong(), anyLong())).thenReturn(rows);

        List<Contributor> mainArtists = LongStream.rangeClosed(1, 10).mapToObj(id -> {
            Contributor c = new Contributor();
            c.setId(100 + id);
            c.setName("Album Artist " + id);
            return c;
        }).toList();
        when(contributors.findAllById(any())).thenReturn(mainArtists);

        Map<Long, List<AlbumContributor>> batched = Map.of(
                1L, List.of(new AlbumContributor(101L, "Album Artist 1")),
                10L, List.of(new AlbumContributor(110L, "Album Artist 10")));
        when(albums.albumContributors(anyCollection(), anyList(), anyBoolean())).thenReturn(batched);

        ListPage<AlbumList.Album> page = albumList.page(
                AlbumList.Filter.ALL.withArtist(999L),
                AlbumSort.ALBUM,
                new ListPage.Range(0L, 10L),
                Set.of(AlbumList.Detail.ARTIST, AlbumList.Detail.ARTISTS));

        assertThat(page.total()).isEqualTo(10);
        assertThat(page.items()).hasSize(10);
        assertThat(page.items().getFirst().artistName()).isEqualTo("Album Artist 1");
        assertThat(page.items().getFirst().artists()).containsExactly(new Named(101L, "Album Artist 1"));
        assertThat(page.items().getLast().artistName()).isEqualTo("Album Artist 10");
        assertThat(page.items().getLast().artists()).containsExactly(new Named(110L, "Album Artist 10"));

        verify(contributors, times(1)).findAllById(any());
        verify(contributors, never()).findById(anyLong());
        verify(albums, times(1)).albumContributors(anyCollection(), anyList(), anyBoolean());
    }

    @Test
    void newMusicQueryPassesNewMusicLimitToRepository() {
        int limit = LibrarySettings.DEFAULTS.browse().newMusicLimit();
        when(albums.latestAlbumIds(any(), anyInt())).thenReturn(List.of(3L, 2L, 1L));
        when(albums.findAlbums(any(), anyLong(), anyLong())).thenReturn(List.of(
                new AlbumRow(3L, "Newest", "NEWEST", null, null, 2025, null, false, null, null, null, null)));

        ListPage<AlbumList.Album> page = albumList.page(
                AlbumList.Filter.ALL, AlbumSort.NEW, new ListPage.Range(0L, 1L), Set.of());

        assertThat(page.total()).isEqualTo(3);
        assertThat(page.items()).extracting(AlbumList.Album::id).containsExactly(3L);
        verify(albums).latestAlbumIds(AlbumSort.NEW, limit);
    }
}
