package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackArtist;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tracks and years of Random Mix (Perl: RandomPlay Mixer::getIdList, getRandomYear) on a private in-memory H2
 * database: no playlists or directories, the genre filter, the year.
 */
@SpringBootTest(properties = {
        "application.autoStart=false",
        "spring.datasource.url=jdbc:h2:mem:trackrepositorymixtest;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE"
})
class TrackRepositoryMixTest {

    @Autowired TrackRepository tracks;
    @Autowired JdbcTemplate jdbc;

    private long rock;
    private long jazz;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM genre_track");
        jdbc.update("DELETE FROM tracks");
        jdbc.update("DELETE FROM genres");
        jdbc.update("DELETE FROM contributors");
        rock = genre("Rock");
        jazz = genre("Jazz");
        long artist = contributor("Artist");
        track(1, "mp3", 1990, artist, rock);
        track(2, "flc", 2000, null, jazz);
        track(3, "mp3", null, artist, rock);
        track(4, "ssp", 1990, null, rock);   // a saved playlist
        track(5, "dir", null, null, null);   // a directory
        track(6, "cpl", 2000, null, jazz);   // a playlist entry
        track(7, "cue", 2000, null, jazz);   // a CUE sheet
        track(8, "cur", 2000, artist, rock); // the base audio file referenced by a CUE sheet
    }

    private long genre(String name) {
        jdbc.update("INSERT INTO genres (name, namesort) VALUES (?, ?)", name, name.toUpperCase());
        return jdbc.queryForObject("SELECT id FROM genres WHERE name = ?", Long.class, name);
    }

    private long contributor(String name) {
        jdbc.update("INSERT INTO contributors (name, namesort) VALUES (?, ?)", name, name.toUpperCase());
        return jdbc.queryForObject("SELECT id FROM contributors WHERE name = ?", Long.class, name);
    }

    private void track(long id, String contentType, Integer year, Long artist, Long genre) {
        jdbc.update("INSERT INTO tracks (id, url, title, content_type, release_year, primary_artist, audio) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", id, "file:///music/" + id, "Track " + id, contentType, year, artist,
                !contentType.equals("ssp") && !contentType.equals("dir") && !contentType.equals("cpl")
                        && !contentType.equals("cue") && !contentType.equals("cur"));
        if (genre != null) jdbc.update("INSERT INTO genre_track (genre, track) VALUES (?, ?)", genre, id);
    }

    @Test
    void theMixTakesTracksButNoPlaylistsOrDirectories() {
        assertThat(tracks.mixTracks(null, null)).extracting(TrackArtist::trackId).containsExactly(1L, 2L, 3L);
    }

    @Test
    void tagDataExcludesCueSheetsAndReferencedBaseFiles() {
        var filter = new TrackRepositoryCustom.TagDataFilter(
                null, null, null, null, null, null, false, null,
                false, false, null, false, null, null, null);
        assertThat(tracks.countTagData(filter)).isEqualTo(3);
        assertThat(tracks.findTagData(filter, 0L, 100L)).hasSize(3);
    }

    @Test
    void theTracksComeWithTheirPrimaryArtist() {
        assertThat(tracks.mixTracks(null, null)).extracting(TrackArtist::artistId)
                .containsExactly(contributorId(), null, contributorId());
    }

    @Test
    void theGenreFilterAndTheYearNarrowIt() {
        assertThat(tracks.mixTracks(List.of(rock), null)).extracting(TrackArtist::trackId).containsExactly(1L, 3L);
        assertThat(tracks.mixTracks(null, 2000)).extracting(TrackArtist::trackId).containsExactly(2L);
        assertThat(tracks.mixTracks(List.of(rock, jazz), 1990)).extracting(TrackArtist::trackId).containsExactly(1L);
    }

    @Test
    void theYearsAreThoseOfTheMixTracks() {
        assertThat(tracks.mixYears(null)).containsExactly(1990, 2000);
        assertThat(tracks.mixYears(List.of(jazz))).containsExactly(2000);
    }

    private long contributorId() {
        return jdbc.queryForObject("SELECT id FROM contributors WHERE name = 'Artist'", Long.class);
    }
}
