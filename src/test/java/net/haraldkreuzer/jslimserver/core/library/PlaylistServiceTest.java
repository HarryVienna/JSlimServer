package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A saved playlist by its title (Perl: playlistcontrolCommand playlist_name — the first of that title) */
class PlaylistServiceTest {

    private final TrackRepository tracks = mock(TrackRepository.class);
    private final PlaylistService service = new PlaylistService(null, tracks, null);

    @Test
    void thePlaylistOfTheTitle() {
        Track mix = new Track();
        when(tracks.findFirstByTitleOrderByIdAsc("Mix")).thenReturn(Optional.of(mix));

        assertThat(service.byTitle("Mix")).containsSame(mix);
        assertThat(service.byTitle("Other")).isEmpty();
    }
}
