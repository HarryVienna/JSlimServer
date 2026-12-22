package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackSearch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The track search of playlist loadtracks/addtracks (Perl: _playlistXtracksCommand_parseSearchTerms) on an in-memory
 * H2 database — the context and database of {@link TrackRepositoryMixTest}, the data its own.
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:trackrepositorymixtest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class TrackRepositorySearchTest {

    @Autowired TrackRepository tracks;
    @Autowired JdbcTemplate jdbc;

    private long rock;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM genre_track");
        jdbc.update("DELETE FROM contributor_track");
        jdbc.update("DELETE FROM tracks");
        jdbc.update("DELETE FROM genres");
        jdbc.update("DELETE FROM contributors");
        jdbc.update("DELETE FROM albums");
        jdbc.update("INSERT INTO genres (name, namesort) VALUES ('Rock', 'ROCK')");
        rock = jdbc.queryForObject("SELECT id FROM genres WHERE name = 'Rock'", Long.class);
        track(1, true, rock);
        track(2, true, null);
        track(3, false, null);   // no audio: a playlist or directory
    }

    /** the database is shared with TrackRepositoryMixTest, which does not know the contributors of tracks */
    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM contributor_track");
    }

    private void track(long id, boolean audio, Long genre) {
        jdbc.update("INSERT INTO tracks (id, url, title, titlesort, content_type, audio) VALUES (?, ?, ?, ?, ?, ?)",
                id, "file:///music/" + id, "Track " + id, "TRACK " + id, audio ? "mp3" : "ssp", audio);
        if (genre != null) jdbc.update("INSERT INTO genre_track (genre, track) VALUES (?, ?)", genre, id);
    }

    private static TrackSearch search(Long trackId, List<Long> genreIds) {
        return new TrackSearch(trackId, null, null, genreIds, null, null, null, null, null, null, null, null, null,
                false, null, null, null);
    }

    @Test
    void trackIdFindsTheTrack() {
        // Perl: track.id → me.id
        assertThat(tracks.searchTrackIds(search(2L, null))).containsExactly(2L);
    }

    @Test
    void trackIdWithAnotherTerm_onlyIfThatTakesIt() {
        assertThat(tracks.searchTrackIds(search(1L, List.of(rock)))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(search(2L, List.of(rock)))).isEmpty();
    }

    @Test
    void trackIdOfNoAudioTrack_nothing() {
        // Perl: "on search, only grab audio items"
        assertThat(tracks.searchTrackIds(search(3L, null))).isEmpty();
    }

    // -----------------------------------------------------------------------------------------------------------------
    // the names LIKE (Perl: playlistXalbumCommand — genre.name, contributor.name, album.title, me.title)
    // -----------------------------------------------------------------------------------------------------------------

    private static TrackSearch names(String genre, String artist, String album, String title) {
        return new TrackSearch(null, null, null, null, null, null, null, null, null, genre, artist, album, title,
                album != null, null, null, null);
    }

    /** track 1: Rock and Électro, by "Hot Butter" on "70's Collection", "Popcorn"; track 2: "Pop", "Pop Corner \x" */
    private void namedTracks() {
        jdbc.update("INSERT INTO genres (name, namesort) VALUES ('Électro', 'ELECTRO'), ('Pop', 'POP')");
        long electro = jdbc.queryForObject("SELECT id FROM genres WHERE name = 'Électro'", Long.class);
        long pop = jdbc.queryForObject("SELECT id FROM genres WHERE name = 'Pop'", Long.class);
        jdbc.update("INSERT INTO genre_track (genre, track) VALUES (?, 1), (?, 2)", electro, pop);
        jdbc.update("INSERT INTO contributors (name, namesort) VALUES ('Hot Butter', 'HOT BUTTER')");
        long butter = jdbc.queryForObject("SELECT id FROM contributors WHERE name = 'Hot Butter'", Long.class);
        jdbc.update("INSERT INTO contributor_track (role, contributor, track) VALUES (1, ?, 1)", butter);
        jdbc.update("INSERT INTO albums (title, titlesort) VALUES ('70''s Collection', '70S COLLECTION')");
        long album = jdbc.queryForObject("SELECT id FROM albums", Long.class);
        jdbc.update("UPDATE tracks SET album = ?, title = 'Popcorn' WHERE id = 1", album);
        jdbc.update("UPDATE tracks SET title = 'Pop Corner \\x' WHERE id = 2");
    }

    @Test
    void genreNameLike_aTrackOfTwoGenresOnce() {
        namedTracks();
        assertThat(tracks.searchTrackIds(names("Rock", null, null, null))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(names("%", null, null, null))).containsExactly(1L, 2L);
        assertThat(tracks.searchTrackIds(names("p_p", null, null, null))).containsExactly(2L);
        assertThat(tracks.searchTrackIds(names("Po", null, null, null))).isEmpty();
    }

    @Test
    void namesLikeIgnoreCase_alsoBeyondAscii() {
        // Unlike Perl: SQLite in Perl ignores the case of ASCII letters only
        namedTracks();
        assertThat(tracks.searchTrackIds(names("électro", null, null, null))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(names(null, "hot%", null, null))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(names(null, "%BUTTER", null, null))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(names(null, null, "70's%", null))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(names(null, null, null, "%cORN"))).containsExactly(1L);
        assertThat(tracks.searchTrackIds(names(null, null, null, "%corn%"))).containsExactly(1L, 2L);
    }

    @Test
    void namesLikeWithoutEscapeCharacter() {
        // SQLite's LIKE has no escape character: a backslash is a backslash
        namedTracks();
        assertThat(tracks.searchTrackIds(names(null, null, null, "% \\x"))).containsExactly(2L);
    }

    @Test
    void artistWithRoleIdsFiltersToMatchingContributorRole() {
        jdbc.update("INSERT INTO contributors (name, namesort) VALUES ('Johann Bach', 'JOHANN BACH')");
        long bach = jdbc.queryForObject("SELECT id FROM contributors WHERE name = 'Johann Bach'", Long.class);
        // track 1: artist (role 1), track 2: composer (role 2)
        jdbc.update("INSERT INTO contributor_track (role, contributor, track) VALUES (1, ?, 1), (2, ?, 2)", bach, bach);

        TrackSearch allRoles = new TrackSearch(null, null, bach, null, null, null, null, null, null, null, null, null,
                null, null, false, null, null, null);
        TrackSearch onlyComposer = new TrackSearch(null, null, bach, List.of(2), null, null, null, null, null, null,
                null, null, null, null, false, null, null, null);
        TrackSearch onlyArtist = new TrackSearch(null, null, bach, List.of(1), null, null, null, null, null, null,
                null, null, null, null, false, null, null, null);

        assertThat(tracks.searchTrackIds(allRoles)).containsExactly(1L, 2L);
        assertThat(tracks.searchTrackIds(onlyComposer)).containsExactly(2L);
        assertThat(tracks.searchTrackIds(onlyArtist)).containsExactly(1L);
    }
}
