package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepositoryCustom.AlbumContributor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies batched album-contributor queries (highest role per album and by-contributor ordering) and bounded
 * {@link AlbumRepositoryCustom#latestAlbumIds(AlbumSort, int)} against H2.
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:albumrepositorybatchtest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class AlbumRepositoryBatchTest {

    @Autowired AlbumRepository albums;
    @Autowired JdbcTemplate jdbc;

    private long album1, album2, album3;
    private long artistA, artistB, artistC;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM contributor_album");
        jdbc.update("DELETE FROM tracks");
        jdbc.update("DELETE FROM albums");
        jdbc.update("DELETE FROM contributors");

        artistA = contributor("Artist A");
        artistB = contributor("Artist B");
        artistC = contributor("Artist C");

        album1 = album("Album 1", artistA);
        album2 = album("Album 2", artistB);
        album3 = album("Album 3", artistC);

        // album1 has role 1 (ARTIST) and role 5 (ALBUMARTIST): highest role is 5
        link(album1, artistA, 1);
        link(album1, artistB, 5);
        // album2 has only role 1 (two contributors)
        link(album2, artistB, 1);
        link(album2, artistC, 1);
        // album3 has role 2 (COMPOSER) outside [1, 5]
        link(album3, artistC, 2);

        track(1, album1, 1000L);
        track(2, album2, 3000L);
        track(3, album3, 2000L);
    }

    private long contributor(String name) {
        jdbc.update("INSERT INTO contributors (name, namesort) VALUES (?, ?)", name, name.toUpperCase());
        return jdbc.queryForObject("SELECT id FROM contributors WHERE name = ?", Long.class, name);
    }

    private long album(String title, long contributorId) {
        jdbc.update("INSERT INTO albums (title, titlesort, contributor) VALUES (?, ?, ?)",
                title, title.toUpperCase(), contributorId);
        return jdbc.queryForObject("SELECT id FROM albums WHERE title = ?", Long.class, title);
    }

    private void link(long albumId, long contributorId, int role) {
        jdbc.update("INSERT INTO contributor_album (album, contributor, role) VALUES (?, ?, ?)",
                albumId, contributorId, role);
    }

    /** A track added at the time; its file is the newer the older the track is, which does not matter */
    private void track(long id, long albumId, long added) {
        jdbc.update("INSERT INTO tracks (id, url, title, album, added_time, file_timestamp, audio) "
                + "VALUES (?, ?, ?, ?, ?, ?, TRUE)",
                id, "file:///music/" + id + ".flac", "Track " + id, albumId, added, 10_000L - added);
    }

    @Test
    void albumContributorsHighestRoleReturnsMaxRolePerAlbumInOneBatch() {
        Map<Long, List<AlbumContributor>> result = albums.albumContributors(
                List.of(album1, album2, album3), List.of(1, 5), false);

        assertThat(result.get(album1)).containsExactly(new AlbumContributor(artistB, "Artist B"));
        assertThat(result.get(album2)).containsExactly(
                new AlbumContributor(artistB, "Artist B"),
                new AlbumContributor(artistC, "Artist C"));
        assertThat(result).doesNotContainKey(album3);
    }

    @Test
    void albumContributorsByContributorReturnsAllMatchingRolesOrderedByRoleDesc() {
        Map<Long, List<AlbumContributor>> result = albums.albumContributors(
                List.of(album1, album2, album3), List.of(1, 5), true);

        assertThat(result.get(album1)).containsExactly(
                new AlbumContributor(artistB, "Artist B"),
                new AlbumContributor(artistA, "Artist A"));
        assertThat(result.get(album2)).containsExactly(
                new AlbumContributor(artistB, "Artist B"),
                new AlbumContributor(artistC, "Artist C"));
        assertThat(result).doesNotContainKey(album3);
    }

    @Test
    void latestAlbumIdsRespectsLimitAndOrdersNewestFirst() {
        assertThat(albums.latestAlbumIds(AlbumSort.NEW, 2)).containsExactly(album2, album3);
        assertThat(albums.latestAlbumIds(AlbumSort.NEW, 10)).containsExactly(album2, album3, album1);
        assertThat(albums.latestAlbumIds(AlbumSort.NEW, 0)).isEmpty();
    }

    /** An album is as old as its oldest track, whichever was read first */
    @Test
    void aTrackAddedLaterMakesNoNewAlbum() {
        track(4, album1, 9000L);
        track(5, album2, 500L);
        assertThat(albums.latestAlbumIds(AlbumSort.NEW, 10)).containsExactly(album3, album1, album2);
    }

    /** One edited file is enough */
    @Test
    void theAlbumWithTheLastModifiedFileIsTheLastChanged() {
        assertThat(albums.latestAlbumIds(AlbumSort.CHANGED, 10)).containsExactly(album1, album3, album2);
        jdbc.update("INSERT INTO tracks (id, url, title, album, added_time, file_timestamp) "
                        + "VALUES (4, 'file:///4', 'Track 4', ?, 1, 20000)",
                album2);
        assertThat(albums.latestAlbumIds(AlbumSort.CHANGED, 2)).containsExactly(album2, album1);
    }
}
