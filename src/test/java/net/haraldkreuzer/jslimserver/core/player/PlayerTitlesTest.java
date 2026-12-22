package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.TitleFormatter;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The title format a player has chosen (Perl: standardTitleFormat($client)) */
class PlayerTitlesTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");

    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final TrackRepository tracks = mock(TrackRepository.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final PlayerTitles titles = new PlayerTitles(settings, TestTexts.DEFAULT_SETTINGS, new TitleFormatter(
            tracks, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS, TestProtocols.HANDLERS), catalog);

    @Test
    void theFormatTheCurrentPositionPointsTo_inTheListOfTheServer() {
        Track track = new Track();
        track.setId(7L);
        track.setTitle("Lucky");
        track.setTracknum(11);
        track.setUrl("file:///music/11%20Lucky.flac");

        // the defaults: positions 5, 1, 3, 6, 0 of the server's formats, the fifth chosen: 0, TITLE
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1, 3, 6, 0), 4));
        assertThat(titles.standardTitle(ID, track)).isEqualTo("Lucky");

        // position 3 of the server's: TRACKNUM. ARTIST - TITLE, without an artist the text before the title is its
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1, 3, 6, 0), 2));
        assertThat(titles.standardTitle(ID, track)).isEqualTo("11 - Lucky");

        // a position that points to no format: the title
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1, 30), 2));
        assertThat(titles.standardTitle(ID, track)).isEqualTo("Lucky");
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1), 2));
        assertThat(titles.standardTitle(ID, track)).isEqualTo("Lucky");
    }

    @Test
    void aTrackById_noneForAnUnknownIdOrAnEmptyText() {
        Track track = new Track();
        track.setId(7L);
        track.setTitle("Lucky");
        track.setTracknum(11);
        track.setUrl("file:///music/11%20Lucky.flac");
        when(catalog.track(7L)).thenReturn(Optional.of(track));
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1, 3, 6, 0), 2));

        assertThat(titles.standardTitle(ID, 7)).contains("11 - Lucky");
        assertThat(titles.standardTitle(ID, 8)).isEmpty();
        track.setTitle(null);
        track.setTracknum(null);
        assertThat(titles.standardTitle(ID, 7)).isEmpty();
    }

    @Test
    void whatPlaysOnAStream_noneIfItTellsNothingOfTheFormat() {
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1, 3, 6, 0), 2));
        assertThat(titles.streamTitle(ID, new RemoteMetadata("Portishead", "Roads", null, null, null, null)))
                .contains("Portishead - Roads");
        assertThat(titles.streamTitle(ID, new RemoteMetadata(null, null, null, "icon.png", "MP3", 128_000))).isEmpty();

        // a position that points to no format: the title
        formats(new PlayerSettings.Display.TitleFormats(List.of(5, 1), 2));
        assertThat(titles.streamTitle(ID, new RemoteMetadata("Portishead", "Roads", null, null, null, null)))
                .contains("Roads");
    }

    private void formats(PlayerSettings.Display.TitleFormats formats) {
        PlayerSettings defaults = PlayerSettings.defaults(DeviceProfiles.of(10, 60, ID, ""));
        when(settings.get(PlayerSettings.AREA, ID))
                .thenReturn(defaults.withDisplay(defaults.display().withTitleFormats(formats)));
    }
}
