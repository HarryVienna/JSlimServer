package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Status queries report elapsed time, duration and seekability from {@link ExternalPlaybackState} when present. */
class PlayerQueriesExternalStateTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:aa:bb:cc");

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    @Test
    @SuppressWarnings("unchecked")
    void statusSongUsesExternalPlaybackStateInsteadOfEngineElapsedTime() {
        ProtocolHandler external = new ProtocolHandler() {
            @Override
            public Set<String> protocols() {
                return Set.of("ext");
            }

            @Override
            public boolean isRemote() {
                return true;
            }

            @Override
            public Optional<ExternalPlaybackState> playbackState(String url) {
                return Optional.of(new ExternalPlaybackState(69.5, 221.583, true));
            }
        };

        Song song = Song.create(0, RemoteEntry.of("ext://00:04:20:aa:bb:cc"), null, null, TestProtocols.of(external));

        PlaybackEngine<Song> engine = mock(PlaybackEngine.class);
        when(engine.playingSongElapsed()).thenReturn(2845.0);
        when(engine.playingSongDuration()).thenAnswer(inv -> song.getDuration());

        Playback playback = mock(Playback.class);
        when(playback.playingSong()).thenReturn(song);
        when(playback.engine()).thenReturn(engine);
        when(playback.playingSongElapsed()).thenCallRealMethod();
        when(playback.playingSongDuration()).thenCallRealMethod();
        when(playback.playingSongLeft()).thenCallRealMethod();
        when(playback.currentTitle(0)).thenReturn("Twenty Twenty-Three");
        when(playback.isPlaying()).thenReturn(true);

        assertThat(playback.playingSongElapsed()).isEqualTo(69.5);
        assertThat(playback.playingSongLeft()).isCloseTo(221.583 - 69.5, org.assertj.core.data.Offset.offset(0.001));

        Player player = mock(Player.class);
        when(player.id()).thenReturn(ID);
        when(player.connected()).thenReturn(true);
        when(player.profile()).thenReturn(DeviceProfile.CLIENT);
        when(player.playback()).thenReturn(Optional.of(playback));
        when(player.remoteAddress()).thenReturn(Optional.empty());
        when(player.signalStrength()).thenReturn(Optional.empty());
        when(player.sequenceNumber()).thenReturn(Optional.empty());

        Players players = mock(Players.class);
        when(players.of(ID)).thenReturn(Optional.of(player));

        PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
        when(settingsService.get(PlayerSettings.AREA, ID))
                .thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT).withPower(
                        PlayerSettings.defaults(DeviceProfile.CLIENT).power().withOn(true)));

        PlayerQueries queries = new PlayerQueries(mailboxes, settingsService, players, mock(RemoteTitles.class));
        PlayerStatus status = queries.status(ID);

        assertThat(status).isNotNull();
        assertThat(status.song()).isEqualTo(new PlayerStatus.Song(true, "Twenty Twenty-Three", 69.5, 221.583, true));
    }
}
