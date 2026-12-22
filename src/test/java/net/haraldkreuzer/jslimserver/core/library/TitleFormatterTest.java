package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackComment;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackContributor;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackGenre;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The values of a track in a title format (Perl: the element subs of Slim::Music::TitleFormatter init) */
class TitleFormatterTest {

    private final TrackRepository repository = mock(TrackRepository.class);
    private final TitleFormatter formatter = new TitleFormatter(repository, TestTexts.TRANSLATIONS,
            TestTexts.DATE_FORMATS, TestProtocols.HANDLERS);

    @Test
    void theNineFormatsOfTheServer() {
        Track track = track();
        artists(new TrackContributor(1, "Radiohead", "RADIOHEAD", 7, ContributorRole.ARTIST.getId()));

        assertThat(List.of("TITLE", "DISC-TRACKNUM. TITLE", "TRACKNUM. TITLE", "TRACKNUM. ARTIST - TITLE",
                "TRACKNUM. TITLE (ARTIST)", "TRACKNUM. TITLE - ARTIST - ALBUM", "TRACKNUM. TITLE from ALBUM by ARTIST",
                "TITLE (ARTIST)", "ARTIST - TITLE").stream().map(format -> formatter.format(track, format)))
                .containsExactly("Lucky", "2-11. Lucky", "11. Lucky", "11. Radiohead - Lucky", "11. Lucky (Radiohead)",
                        "11. Lucky - Radiohead - OK Computer", "11. Lucky from OK Computer by Radiohead",
                        "Lucky (Radiohead)", "Radiohead - Lucky");
    }

    @Test
    void theDisc_notTheFirstOfAnAlbumWithOne() {
        Track track = track();
        track.setDisc(1);
        assertThat(formatter.format(track, "DISC-TRACKNUM")).isEqualTo("1-11");
        assertThat(formatter.format(track, "DISCC")).isEqualTo("2");

        track.getAlbum().setDiscc(1);
        assertThat(formatter.format(track, "DISC-TRACKNUM")).isEqualTo("11");
        assertThat(formatter.format(track, "DISCC")).isEmpty();
    }

    @Test
    void noAlbum_noArtist_noGenre_areNone() {
        Track track = track();
        track.getAlbum().setTitle("No Album");
        artists(new TrackContributor(1, "No Artist", "NO ARTIST", 7, ContributorRole.ARTIST.getId()));
        when(repository.trackGenres(anyList())).thenReturn(List.of(new TrackGenre(4, "No Genre", 7)));

        assertThat(formatter.format(track, "TITLE (ARTIST) - ALBUM - GENRE")).isEqualTo("Lucky");
    }

    @Test
    void theArtistsAndTrackArtists_eachOnce_elseThePrimaryArtist() {
        Track track = track();
        artists(new TrackContributor(2, "Thom Yorke", "YORKE THOM", 7, ContributorRole.TRACKARTIST.getId()),
                new TrackContributor(3, "Nigel Godrich", "GODRICH NIGEL", 7, ContributorRole.COMPOSER.getId()),
                new TrackContributor(1, "Radiohead", "RADIOHEAD", 7, ContributorRole.ARTIST.getId()),
                new TrackContributor(2, "Thom Yorke", "YORKE THOM", 7, ContributorRole.ARTIST.getId()));
        assertThat(formatter.format(track, "ARTIST / ARTISTSORT / COMPOSER / CONDUCTOR"))
                .isEqualTo("Thom Yorke & Radiohead / YORKE THOM & RADIOHEAD / Nigel Godrich");

        artists();
        Contributor primary = new Contributor();
        primary.setName("Radiohead");
        track.setPrimaryArtist(primary);
        assertThat(formatter.format(track, "ARTIST - ARTISTSORT")).isEqualTo("Radiohead");
    }

    @Test
    void theFirstGenre_theComments() {
        Track track = track();
        when(repository.trackGenres(anyList())).thenReturn(List.of(new TrackGenre(4, "Alternative", 7),
                new TrackGenre(5, "Rock", 7)));
        when(repository.trackComments(anyList())).thenReturn(List.of(new TrackComment(7, "engFirst"),
                new TrackComment(7, "second")));

        assertThat(formatter.format(track, "GENRE: COMMENT")).isEqualTo("Alternative: First / second");
    }

    @Test
    void theAudioValues() {
        Track track = track();
        assertThat(formatter.format(track, "CT, BITRATE, DURATION, SECS, SAMPLERATE, LOSSLESS"))
                .isEqualTo("FLAC, 905kbps CBR, 4:19, 259.5, 44100, 1");
    }

    @Test
    void thePartsOfThePath() {
        Track track = track();
        Path file = Path.of(System.getProperty("java.io.tmpdir"), "music", "11 Lucky.flac").toAbsolutePath();
        track.setUrl(FileUrls.fileURLFromPath(file));

        assertThat(formatter.format(track, "FILE | EXT | FILE.EXT")).isEqualTo("11 Lucky | flac | 11 Lucky.flac");
        String volume = formatter.format(track, "VOLUME");
        assertThat(volume + formatter.format(track, "PATH") + "11 Lucky.flac").isEqualTo(file.toString());
        assertThat(formatter.format(track, "PATH")).endsWith("music" + File.separator);
    }

    @Test
    void anEscapedCharacterAndTheWordsOfTheServer() {
        assertThat(formatter.format(track(), "TITLE%2F%TRACKNUM FROM ALBUM BY")).isEqualTo("Lucky/11 from OK Computer by");
    }

    @Test
    void theStandardTitle_aPlaylistOrRemoteUrlByItsTitleAlone() {
        Track track = track();
        assertThat(formatter.standardTitle(track, "TRACKNUM. TITLE")).isEqualTo("11. Lucky");
        assertThat(formatter.standardTitle(track, null)).isEqualTo("Lucky");

        track.setUrl("http://radio.example/stream.mp3");
        assertThat(formatter.standardTitle(track, "TRACKNUM. TITLE")).isEqualTo("Lucky");

        Track playlist = track();
        playlist.setContent_type("m3u");
        assertThat(formatter.standardTitle(playlist, "TRACKNUM. TITLE")).isEqualTo("Lucky");
    }

    @Test
    void whatAStreamTells() {
        RemoteMetadata told = new RemoteMetadata("Portishead", "Roads", null, "logo.png", "MP3 Radio", 128_000);
        assertThat(List.of("TITLE", "TRACKNUM. TITLE (ARTIST)", "TITLE from ALBUM by ARTIST", "ARTIST - TITLE",
                "TITLE (CT, BITRATE)", "TITLE FROM ARTIST").stream().map(format -> formatter.format(told, format)))
                .containsExactly("Roads", "Roads (Portishead)", "Roads by Portishead", "Portishead - Roads",
                        "Roads (MP3 Radio, 128kbps CBR)", "Roads from Portishead");

        assertThat(formatter.format(new RemoteMetadata(null, null, null, null, null, null), "TITLE (ARTIST)")).isEmpty();
    }

    private void artists(TrackContributor... contributors) {
        when(repository.trackContributors(anyList())).thenReturn(List.of(contributors));
    }

    private static Track track() {
        Album album = new Album();
        album.setTitle("OK Computer");
        album.setTitlesort("OK COMPUTER");
        album.setDiscc(2);
        Track track = new Track();
        track.setId(7L);
        track.setTitle("Lucky");
        track.setTracknum(11);
        track.setDisc(2);
        track.setAlbum(album);
        track.setContent_type("flc");
        track.setBitrate(905_000f);
        track.setSecs(259.5);
        track.setSamplerate(44100);
        track.setLossless(true);
        track.setUrl("file:///music/11%20Lucky.flac");
        return track;
    }
}
