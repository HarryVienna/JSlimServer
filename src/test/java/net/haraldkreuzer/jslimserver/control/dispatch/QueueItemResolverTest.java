package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.queue.LibraryPlayback;
import net.haraldkreuzer.jslimserver.core.queue.SearchShuffle;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The search terms of playlist loadtracks/addtracks (Perl: _playlistXtracksCommand_parseSearchTerms) */
class QueueItemResolverTest {

    private final LibraryTracks libraryTracks = mock(LibraryTracks.class);
    private final TrackService trackService = mock(TrackService.class);
    private final SettingsStore settings = mock(SettingsStore.class);
    private final LibraryPlayback libraryPlayback = new LibraryPlayback(libraryTracks, mock(LibraryCatalog.class),
            trackService, mock(PlaylistService.class));
    private final QueueItemResolver resolver = new QueueItemResolver(trackService, libraryPlayback, libraryTracks, settings);

    {
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS);
        when(libraryTracks.of(any())).thenReturn(List.of());
    }

    private LibrarySelection selectionOf(String what) {
        resolver.search(what);
        ArgumentCaptor<LibrarySelection> selection = ArgumentCaptor.forClass(LibrarySelection.class);
        verify(libraryTracks).of(selection.capture());
        return selection.getValue();
    }

    @Test
    void trackIdIsTheTrack() {
        // Perl: track.id=904 → me.id (SqueezePlay and the Random Mix of the LMS load single tracks so)
        LibrarySelection selection = selectionOf("track.id=904");
        assertThat(selection.trackId()).isEqualTo(904L);
        assertThat(selection.albumId()).isNull();
    }

    @Test
    void trackIdWithTheOtherTerms() {
        LibrarySelection selection = selectionOf("track.id=904&album.id=5");
        assertThat(selection.trackId()).isEqualTo(904L);
        assertThat(selection.albumId()).isEqualTo(5L);
    }

    /**
     * Perl: playlistXtracksCommand — a search in the titles or by genre is shuffled by artist, one in the artist names
     * by album; the rule comes with the search
     */
    @Test
    void theSearchTellsHowItsTracksAreShuffled() {
        assertThat(resolver.search("contributor.namesearch=placebo").shuffle()).contains(SearchShuffle.By.ALBUM);
        assertThat(resolver.search("track.titlesearch=meds").shuffle()).contains(SearchShuffle.By.ARTIST);
        assertThat(resolver.search("genre.id=3").shuffle()).contains(SearchShuffle.By.ARTIST);
        assertThat(resolver.search("track.titlesearch=a&contributor.namesearch=b").shuffle())
                .contains(SearchShuffle.By.ALBUM);
        assertThat(resolver.search("album.id=5").shuffle()).isEmpty();
    }

    /** Perl: the sorts of the albums with the year first; the other album sorts keep the albums; else the tracks */
    @Test
    void theOrderOfASort() {
        assertThat(QueueItemResolver.order("yearalbum")).isEqualTo(LibrarySelection.Order.YEAR_FIRST);
        assertThat(QueueItemResolver.order("artflow")).isEqualTo(LibrarySelection.Order.YEAR_FIRST);
        assertThat(QueueItemResolver.order("new")).isEqualTo(LibrarySelection.Order.ALBUMS);
        assertThat(QueueItemResolver.order(null)).isEqualTo(LibrarySelection.Order.ALBUMS);
        assertThat(QueueItemResolver.order("tracknum")).isEqualTo(LibrarySelection.Order.TRACKS);
    }

    /** Perl: playlistcontrolCommand track_id — comma separated, negative for remote tracks; no number is no id */
    @Test
    void theTrackIdsGoToTheCoreInTheirOrder() {
        resolver.trackIds("3,-1,abc,2");
        verify(trackService).find(List.of(3L, -1L, 2L));
    }
}
