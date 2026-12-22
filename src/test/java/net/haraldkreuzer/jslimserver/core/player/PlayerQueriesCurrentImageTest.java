package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The image of what a player plays now (Perl: Web::Graphics /music/current/cover) */
class PlayerQueriesCurrentImageTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Players players = mock(Players.class);
    private final RemoteTitles remoteTitles = mock(RemoteTitles.class);
    private final Player player = mock(Player.class);
    private final Playback playback = mock(Playback.class);
    private final PlayerQueries queries = new PlayerQueries(mailboxes, mock(PlayerSettingsService.class), players,
            remoteTitles);

    @BeforeEach
    void player() {
        when(player.id()).thenReturn(ID);
        when(player.playback()).thenReturn(Optional.of(playback));
        when(players.of(ID)).thenReturn(Optional.of(player));
        when(players.all()).thenReturn(List.of(player));
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    private void playing(QueueItem entry) {
        when(playback.currentEntry()).thenReturn(Optional.ofNullable(entry));
    }

    @Test
    void theCoverOfALibraryTrack_readInTheMailbox() {
        LibraryTrack entry = new LibraryTrack(7, "file:///a.flac");
        Track track = new Track();
        track.setCoverid("f043f743");
        AtomicReference<String> thread = new AtomicReference<>();
        when(playback.currentEntry()).thenAnswer(call -> {
            thread.set(Thread.currentThread().getName());
            return Optional.of(entry);
        });
        when(playback.trackOf(entry)).thenReturn(track);

        assertThat(queries.currentImage(ID)).isEqualTo(new CurrentImage.Cover("f043f743"));
        assertThat(mailboxes.of(ID).isCurrent()).isFalse();
        assertThat(thread.get()).isNotEqualTo(Thread.currentThread().getName());
    }

    @Test
    void aTrackWithoutCover_noEntry_anUnknownPlayer_haveNoImage() {
        LibraryTrack entry = new LibraryTrack(7, "file:///a.flac");
        playing(entry);
        when(playback.trackOf(entry)).thenReturn(new Track());
        assertThat(queries.currentImage(ID)).isEqualTo(new CurrentImage.None(false));

        playing(null);
        assertThat(queries.currentImage(ID)).isEqualTo(new CurrentImage.None(false));
        assertThat(queries.currentImage(PlayerId.of("00:04:20:dd:dd:dd"))).isEqualTo(new CurrentImage.None(false));
    }

    @Test
    void theImageOfARemoteEntry_elseTheRadio() {
        RemoteEntry radio = new RemoteEntry("http://x.org/stream", "X", null, 0);
        playing(radio);
        when(remoteTitles.image(radio)).thenReturn(Optional.of("https://x.org/logo.png"));
        assertThat(queries.currentImage(ID)).isEqualTo(new CurrentImage.Remote("https://x.org/logo.png"));

        when(remoteTitles.image(radio)).thenReturn(Optional.empty());
        assertThat(queries.currentImage(ID)).isEqualTo(new CurrentImage.None(true));
    }

    @Test
    void withoutPlayerAnyPlayer() {
        // Perl: Web::HTTP clientRandom
        RemoteEntry radio = new RemoteEntry("http://x.org/stream", "X", null, 0);
        playing(radio);
        when(remoteTitles.image(radio)).thenReturn(Optional.of("html/images/radio.png"));
        assertThat(queries.currentImageOfAnyPlayer()).isEqualTo(new CurrentImage.Remote("html/images/radio.png"));
    }
}
