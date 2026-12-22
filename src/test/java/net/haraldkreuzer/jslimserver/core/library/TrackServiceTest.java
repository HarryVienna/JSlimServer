package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tracks by their ids (Perl: Slim::Schema->search('Track', { id => { in => … } }) and RemoteTrack by negative id) */
class TrackServiceTest {

    private final TrackRepository tracks = mock(TrackRepository.class);
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final SettingsStore settings = mock(SettingsStore.class);
    private final TrackService service;

    @TempDir
    Path folder;

    TrackServiceTest() {
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        service = new TrackService(tracks, null, null, TestProtocols.HANDLERS, remoteTracks, new SortText(settings),
                new MediaUrls(TestProtocols.HANDLERS));
        when(tracks.findByUrl(anyString())).thenReturn(Optional.empty());
        when(tracks.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static Track track(long id) {
        Track track = new Track();
        track.setId(id);
        return track;
    }

    /** Perl: playlistcontrolCommand track_id — "sort them back!"; a negative id is a remote track */
    @Test
    void theTracksInTheOrderOfTheIds_remoteOnesByTheirNegativeId_unknownOnesLeftOut() {
        RemoteTrack stream = remoteTracks.updateOrCreate("http://gm.example/fm4.mp3");
        Track two = track(2);
        Track three = track(3);
        when(tracks.findAllById(List.of(3L, 2L, 99L))).thenReturn(List.of(two, three));

        assertThat(service.find(List.of(3L, stream.id(), 2L, 99L, -12345L))).containsExactly(three, stream, two);
    }

    /** each track once, where it comes first */
    @Test
    void anIdTwiceGivesTheTrackOnce() {
        Track two = track(2);
        when(tracks.findAllById(List.of(2L))).thenReturn(List.of(two));

        assertThat(service.find(List.of(2L, 2L))).containsExactly(two);
    }

    /**
     * Perl: objectForUrl without create — what is not in the library stays out; with create a file without audio is
     * made with its title, a playlist file as a playlist without a year (Perl: playlist => 1), anything else with
     * year 0 (Perl: _preCheckAttributes)
     */
    @Test
    void findingMakesNothing_creatingMakesAPlaylistWithoutAYear() throws IOException {
        String m3u = FileUrls.fileURLFromPath(Files.writeString(folder.resolve("Mix.m3u"), "#EXTM3U"));
        assertThat(service.findItem(m3u)).isNull();
        assertThat(service.findTrack(m3u)).isNull();
        verify(tracks, never()).save(any());

        Track entry = (Track) service.findOrCreateEntry(m3u);
        assertThat(entry.getTitle()).isEqualTo("Mix");
        assertThat(entry.getContent_type()).isEqualTo("m3u");
        assertThat(entry.getYear()).isNull();

        assertThat(((Track) service.findOrCreateItem(m3u)).getYear()).isZero();
        assertThat(((Track) service.findOrCreateTrack(m3u)).getYear()).isZero();
    }
}
