package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.plugin.ActionResult;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * End-to-end unit tests across {@link SoloistManager}, {@link SpotifyProtocol} and {@link SpotifyCommandBridge}:
 * takeover, gapless track changes, manual buffering flush, paused bridge edge cases, handback, disconnect grace
 * period, skip/seek delegation, plugin API key actions and OS guard.
 */
class SpotifyIntegrationTest {

    private static final PlayerId PLAYER_ID = PlayerId.of("00:04:20:12:34:56");
    private static final String SPOTIFY_URL = SpotifyProtocol.url(PLAYER_ID);
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(1_797_286_020_000L), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    private final Players players = mock(Players.class);
    private final PlayerQueries queries = mock(PlayerQueries.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    private final PlayerSettingsService playerSettingsService = mock(PlayerSettingsService.class);
    private final SettingsStore settingsStore = mock(SettingsStore.class);
    private final Player player = mock(Player.class);
    private final Playback playback = mock(Playback.class);
    private final Display display = mock(Display.class);
    private final AudioCapture audioCapture = mock(AudioCapture.class);
    private final SoloistWebSocketClient wsClient = mock(SoloistWebSocketClient.class);

    private SoloistManager manager;
    private SpotifyProtocol protocol;
    private SpotifyCommandBridge bridge;
    private final AtomicReference<SoloistSession> createdSession = new AtomicReference<>();
    /** The sessions' clock, advanced by the tests ({@link #advance}) */
    private Instant now = FIXED_CLOCK.instant();
    private final Clock clock = new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    /** The timers set in the player's mailbox, in order */
    private final List<Runnable> timers = new ArrayList<>();

    private PlayerSettings currentPlayerSettings;
    private PlayerSpotifySettings currentSpotifyPlayerSettings;

    @BeforeEach
    void setUp() throws Exception {
        currentPlayerSettings = PlayerSettings.defaults(DeviceProfile.CLIENT)
                .withName("Wohnzimmer")
                .withPower(PlayerSettings.defaults(DeviceProfile.CLIENT).power().withOn(true))
                .withAudio(PlayerSettings.defaults(DeviceProfile.CLIENT).audio().withVolume(50));
        currentSpotifyPlayerSettings = PlayerSpotifySettings.DEFAULTS;

        when(player.id()).thenReturn(PLAYER_ID);
        when(player.profile()).thenReturn(DeviceProfile.CLIENT);
        when(player.connected()).thenReturn(true);
        when(player.playback()).thenReturn(Optional.of(playback));
        when(player.find(any())).thenReturn(Optional.of(display));
        when(players.of(PLAYER_ID)).thenReturn(Optional.of(player));
        when(players.all()).thenReturn(List.of(player));

        when(mailboxes.of(PLAYER_ID)).thenReturn(mailbox);
        doAnswer(inv -> {
            inv.<Runnable>getArgument(0).run();
            return null;
        }).when(mailbox).post(any());
        when(mailbox.schedule(any(), any())).thenAnswer(inv -> {
            timers.add(inv.getArgument(0));
            return mock(ScheduledFuture.class);
        });

        when(settingsStore.directory()).thenReturn(tempDir);
        when(settingsStore.get(SpotifySettings.AREA))
                .thenReturn(SpotifySettings.DEFAULTS.withApiKey("test-api-key"));
        when(playerSettingsService.get(PlayerSettings.AREA, PLAYER_ID))
                .thenAnswer(inv -> currentPlayerSettings);
        when(playerSettingsService.get(PlayerSpotifySettings.AREA, PLAYER_ID))
                .thenAnswer(inv -> currentSpotifyPlayerSettings);

        when(wsClient.send(any())).thenReturn(true);
        when(audioCapture.sinkName()).thenReturn("jslim_000420123456");
        when(audioCapture.openPcmStream(eq(SPOTIFY_URL), eq("Wohnzimmer")))
                .thenReturn(new RemoteStream(SPOTIFY_URL, "audio/x-raw-s24le;rate=44100;channels=2", 2117,
                        "Wohnzimmer", new ByteArrayInputStream(new byte[]{1, 2, 3})));

        SoloistManager.SessionFactory factory = (id, config, settings, callbacks) -> {
            SoloistSession session = new SoloistSession(id, config, audioCapture, callbacks,
                    (cmd, env) -> cmd.contains("setup-api-key") ? immediateSuccessProcess() : idleProcess(),
                    Map.of(), clock, Duration.ofMillis(10), Duration.ofMillis(50), wsClient);
            createdSession.set(session);
            return session;
        };

        manager = new SoloistManager(players, queries, control, mailboxes, playerSettingsService, settingsStore,
                TestTexts.TRANSLATIONS, true, Duration.ofMillis(60), factory);
        protocol = new SpotifyProtocol(manager);
        bridge = new SpotifyCommandBridge(manager, playerSettingsService);
    }

    private static PlayerStatus statusWith(PlayerStatus.Mode mode, int volume, boolean muted, int tracks) {
        return new PlayerStatus("Wohnzimmer", true, "127.0.0.1:1", true, true, null, mode, false, null, null,
                new PlayerStatus.Mixer(volume, muted, 0, 0, 0, true, false, false, false),
                0, 0, null, null, tracks, 0, 0, 1, false, false, false);
    }

    @Test
    void takeoverGaplessTrackChangeVolumeLoopProtectionAndProtocolDelegation() throws Exception {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        assertThat(session).isNotNull();
        assertThat(session.config().deviceName()).isEqualTo("Wohnzimmer");

        SoloistEvent.TrackInfo trackA = new SoloistEvent.TrackInfo(
                "spotify:track:a", "Track A", "Artist A", "Album A", "https://cover/a", 200_000L);
        SoloistEvent.TrackInfo trackB = new SoloistEvent.TrackInfo(
                "spotify:track:b", "Track B", "Artist B", "Album B", "https://cover/b", 180_000L);

        // 1. Player currently plays local album -> Spotify starts -> Takeover loads spotifyconnect://<id>
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 50, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(new LibraryTrack(1L, "file:///local.flac")));

        session.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackA,
                new SoloistEvent.Position(5_000L, FIXED_CLOCK.millis(), 1.0), 50, true, true));

        ArgumentCaptor<PlayerCommand> cmdCaptor = ArgumentCaptor.forClass(PlayerCommand.class);
        verify(control).execute(eq(PLAYER_ID), cmdCaptor.capture());
        assertThat(cmdCaptor.getValue()).isInstanceOf(PlayerCommand.Internal.class);
        PlayerCommand.Internal internal = (PlayerCommand.Internal) cmdCaptor.getValue();
        assertThat(internal.source()).isEqualTo(PlayerCommand.Source.PLUGIN);
        assertThat(internal.command()).isInstanceOf(PlayerCommand.Load.class);
        PlayerCommand.Load load = (PlayerCommand.Load) internal.command();
        assertThat(load.items()).hasSize(1);
        assertThat(load.items().getFirst().url()).isEqualTo(SPOTIFY_URL);

        // 2. Player is now playing Spotify Connect -> verify protocol stream, metadata & timeline
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));

        try (RemoteStream pcm = protocol.openStream(SPOTIFY_URL, t -> { }).orElseThrow()) {
            assertThat(pcm.format()).isEqualTo("s24le");
        }
        assertThat(protocol.metadata(new RemoteMetadata.Source(SPOTIFY_URL, "Track A", "s24le", 2117000, null)))
                .contains(new RemoteMetadata("Artist A", "Track A", "Album A", "https://cover/a", "Spotify Connect", null));
        assertThat(protocol.playbackState(SPOTIFY_URL))
                .contains(new ExternalPlaybackState(5.0, 200.0, true));

        // 3. Gapless track change -> notifies title WITHOUT reloading the queue
        session.handleEvent(new SoloistEvent.TrackChanged(trackB));
        verify(control).notifyStreamTitle(PLAYER_ID, SPOTIFY_URL, "Track B");
        verify(control, times(1)).execute(eq(PLAYER_ID), any()); // still only the initial Load

        // 3b. Soloist reported 50 like the player: nothing to send at takeover; the same volume changes nothing
        verify(wsClient, never()).send(SoloistCommand.setVolume(50));
        session.handleEvent(new SoloistEvent.VolumeChanged(50));
        verify(control, times(1)).execute(eq(PLAYER_ID), any()); // still only the initial Load

        // 3c. Manual skip/seek: buffering smoothly pauses the player; playing restarts the stream via Jump(0, false)
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.BUFFERING));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PAUSE, 50, false, 1));
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
        ArgumentCaptor<PlayerCommand> allCmds = ArgumentCaptor.forClass(PlayerCommand.class);
        verify(control, times(3)).execute(eq(PLAYER_ID), allCmds.capture());
        assertThat(((PlayerCommand.Internal) allCmds.getAllValues().get(1)).command())
                .isEqualTo(new PlayerCommand.Pause(true));
        assertThat(((PlayerCommand.Internal) allCmds.getAllValues().get(2)).command())
                .isEqualTo(new PlayerCommand.Jump(0, false, false));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 50, false, 1));

        // 4. Protocol skip & seek delegate to Soloist WebSocket commands
        assertThat(protocol.handleSkip(PLAYER_ID, SPOTIFY_URL, 1)).isTrue();
        assertThat(protocol.handleSkip(PLAYER_ID, SPOTIFY_URL, -1)).isTrue();
        assertThat(protocol.handleSeek(PLAYER_ID, SPOTIFY_URL, 42.5, false)).isTrue();
        verify(wsClient).send(SoloistCommand.skipNext());
        verify(wsClient).send(SoloistCommand.skipPrev());
        verify(wsClient).send(SoloistCommand.seek(42_500L));

        // 5. A volume change on the player is shown in the Spotify app
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(75));
        bridge.executed(player, new PlayerCommand.SetVolume(75, false), Optional.empty());
        verify(wsClient).send(SoloistCommand.setVolume(75));

        // 6. Loop protection: PLUGIN-sourced Pause is NOT echoed back to Soloist
        when(playback.isPaused()).thenReturn(true);
        bridge.executed(player, new PlayerCommand.Pause(true), Optional.of(PlayerCommand.Source.PLUGIN));
        verify(wsClient, never()).send(SoloistCommand.pause());

        // 7. Handback: user starts a local album even during BUFFERING -> pauses Soloist while session stays alive
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.BUFFERING));
        bridge.executed(player, new PlayerCommand.Load(
                List.of(new LibraryTrack(99L, "file:///other.flac")), 0, null, false, PlayerCommand.Origin.LIBRARY),
                Optional.empty());
        verify(wsClient).send(SoloistCommand.pause());
        assertThat(manager.session(PLAYER_ID)).isPresent();

        // 9. Clean shutdown closes session and unloads audio capture
        manager.shutdown();
        assertThat(manager.session(PLAYER_ID)).isEmpty();
        verify(audioCapture).close();
    }

    private void advance(Duration duration) {
        now = now.plus(duration);
    }

    private void verifyPlayerVolumeSet(int volume, int times) {
        verify(control, times(times)).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(volume, false)));
    }

    /**
     * Soloist confirms each volume late and out of order. Reports while the player's volume holds are echoes: they
     * neither turn the player back nor make the alarm loud; after the hold Soloist gets the player's volume again.
     * (Seen on a Radio: alarm at 21 went to 100, turning the knob down jumped 28 → 39 → 28 → 47.)
     */
    @Test
    void lateReportsOfOlderVolumes_doNotTurnThePlayerBack() {
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(21));
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();

        // The alarm starts Spotify at 21; the app was at 100, and its report of that comes after the takeover
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 21, false, 0));
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 100, true, true));
        verify(wsClient).send(SoloistCommand.setVolume(21));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 21, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        session.handleEvent(new SoloistEvent.VolumeChanged(100));
        verifyPlayerVolumeSet(100, 0);

        // The knob turns 45 → 28: late confirmations of 39, and of 47 700 ms later, are no changes in the app
        advance(Duration.ofSeconds(60));
        for (int volume : new int[]{45, 39, 28}) {
            currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(volume));
            bridge.executed(player, new PlayerCommand.SetVolume(volume, false), Optional.empty());
            advance(Duration.ofMillis(20));
        }
        session.handleEvent(new SoloistEvent.VolumeChanged(39));
        advance(Duration.ofMillis(700));
        session.handleEvent(new SoloistEvent.VolumeChanged(47));
        verifyPlayerVolumeSet(39, 0);
        verifyPlayerVolumeSet(47, 0);

        // After the hold Soloist is at 47: it gets the player's 28 once more
        advance(SoloistSession.PLAYER_VOLUME_HOLD);
        timers.getLast().run();
        verify(wsClient, times(2)).send(SoloistCommand.setVolume(28));

        // Its echo changes nothing; a change in the app after that is the app's
        session.handleEvent(new SoloistEvent.VolumeChanged(28));
        advance(SoloistSession.PLAYER_VOLUME_HOLD);
        session.handleEvent(new SoloistEvent.VolumeChanged(60));
        verifyPlayerVolumeSet(60, 1);

        manager.shutdown();
    }

    /** The player taking the app's volume sends nothing, so it starts no hold: quick clicks in the app all arrive */
    @Test
    void quickClicksInTheApp_allArrive() {
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(30));
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 30, false, 0));
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 30, true, true));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 30, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));

        for (int volume : new int[]{35, 40, 45}) {
            session.handleEvent(new SoloistEvent.VolumeChanged(volume));
            verifyPlayerVolumeSet(volume, 1);
            currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(volume));
            bridge.executed(player, new PlayerCommand.SetVolume(volume, false), Optional.of(PlayerCommand.Source.PLUGIN));
            advance(Duration.ofMillis(100));
        }
        verify(wsClient, never()).send(SoloistCommand.setVolume(45));

        manager.shutdown();
    }

    @Test
    void volumeIsThePlayersAndTheSpotifyAppControlsIt() {
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(30));
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();

        // Takeover: the player's volume wins and is shown in the app (the app may have been at 100)
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 30, false, 0));
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 100, true, true));
        verify(wsClient).send(SoloistCommand.setVolume(30));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 30, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));

        // Its echo right after does not touch the player
        session.handleEvent(new SoloistEvent.VolumeChanged(30));
        verify(control, never()).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(30, false)));

        // The app changes the volume: the player takes it (as PLUGIN, so the bridge sends nothing back)
        advance(SoloistSession.PLAYER_VOLUME_HOLD);
        session.handleEvent(new SoloistEvent.VolumeChanged(62));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(62, false)));
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(62));
        bridge.executed(player, new PlayerCommand.SetVolume(62, false), Optional.of(PlayerCommand.Source.PLUGIN));
        verify(wsClient, never()).send(SoloistCommand.setVolume(62));

        // The player reports the volume it was given back as a user command (mixer volume): not sent to Soloist,
        // and the next click in the app right after still arrives
        bridge.executed(player, new PlayerCommand.SetVolume(62, false), Optional.empty());
        verify(wsClient, never()).send(SoloistCommand.setVolume(62));
        session.handleEvent(new SoloistEvent.VolumeChanged(69));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(69, false)));
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(69));
        session.handleEvent(new SoloistEvent.VolumeChanged(62));
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(62));

        // The same volume again changes nothing
        session.handleEvent(new SoloistEvent.VolumeChanged(62));
        verify(control, times(2)).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(62, false)));

        // The player changes the volume (button, WebUI): the app shows it; a muted player shows its level
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(-45));
        bridge.executed(player, new PlayerCommand.SetVolume(45, false), Optional.empty());
        verify(wsClient).send(SoloistCommand.setVolume(45));

        // Muted: a change in the app to the muted level still is a change (it unmutes, like any volume change)
        advance(SoloistSession.PLAYER_VOLUME_HOLD);
        session.handleEvent(new SoloistEvent.VolumeChanged(50));
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(-45));
        session.handleEvent(new SoloistEvent.VolumeChanged(45));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(45, false)));

        // Another device has Spotify: a volume change on the player is not sent ...
        session.handleEvent(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"));
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(40));
        bridge.executed(player, new PlayerCommand.SetVolume(40, false), Optional.empty());
        verify(wsClient, never()).send(SoloistCommand.setVolume(40));
        // ... but follows when Spotify plays here again, even if the player is already playing (Play on the player)
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 40, false, 1));
        session.handleEvent(new SoloistEvent.DeviceChanged(true, "Wohnzimmer"));
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
        verify(wsClient).send(SoloistCommand.setVolume(40));

        // A player that does not play Spotify ignores the app's volume
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(new LibraryTrack(1L, "file:///local.flac")));
        session.handleEvent(new SoloistEvent.VolumeChanged(90));
        verify(control, never()).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetVolume(90, false)));

        manager.shutdown();
    }

    @Test
    void playlistCanBeBookmarkedAndStartedDirectlyViaSpotifyUriProtocol() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        SpotifyUriProtocol uriProtocol = new SpotifyUriProtocol(manager);
        String playlistUri = "spotify:playlist:37i9dQZEVXcUELAUJj45OP";
        var playlist = new SoloistEvent.ContextInfo(playlistUri, "playlist", "Discover Weekly", null);
        var track = new SoloistEvent.TrackInfo("spotify:track:1", "Green Breaking", "Clark", "In Camera",
                "https://i.scdn.co/image/cover", 230_000L);

        // Before login, playing a spotify: URI is cleanly ignored (no command sent, no stream loaded)
        assertThat(uriProtocol.isRemote()).isFalse();
        assertThat(uriProtocol.overridePlayback(PLAYER_ID, playlistUri, null)).isTrue();
        verify(wsClient, never()).send(SoloistCommand.play(playlistUri));
        verify(control, never()).execute(eq(PLAYER_ID), any());

        // Logged in (even while inactive): starting a favorite/preset/alarm URI sends play(uri) and waits for Soloist
        // to actually report PLAYING (no premature silent stream, even if command_result arrives while still inactive)
        session.handleEvent(new SoloistEvent.AuthState(true, false, "Wohnzimmer"));
        currentPlayerSettings = currentPlayerSettings.withAudio(currentPlayerSettings.audio().withVolume(35));
        assertThat(uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0)).isTrue();
        verify(wsClient).send(SoloistCommand.play(playlistUri));
        verify(control, never()).execute(eq(PLAYER_ID), any());
        session.handleEvent(new SoloistEvent.CommandResult("play"));
        verify(control, never()).execute(eq(PLAYER_ID), any());

        // Once Soloist reports PLAYING, the standard takeover loads spotifyconnect:// with real metadata, alarm fade-in
        // and player volume, and SpotifyProtocol.bookmark exposes the player-independent playlist URI + cover
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, track, playlist,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 100, true, true));
        verify(wsClient).send(SoloistCommand.setVolume(35));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.Load(List.of(new RemoteEntry(SPOTIFY_URL, "Green Breaking",
                        "https://i.scdn.co/image/cover", 230.0)),
                        0, null, false, PlayerCommand.Origin.ITEM, 20.0)));
        assertThat(protocol.bookmark(SPOTIFY_URL)).contains(new net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler.Bookmark(
                playlistUri, "Discover Weekly", "https://i.scdn.co/image/cover"));

        // Switching to another spotify:playlist:... via preset does NOT make the bridge pause Soloist ...
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        bridge.executed(player, new PlayerCommand.Load(
                List.of(RemoteEntry.of("spotify:playlist:other")), 0, null, false, PlayerCommand.Origin.ITEM),
                Optional.empty());
        verify(wsClient, never()).send(SoloistCommand.pause());

        // ... and when Soloist stays PLAYING without going through BUFFERING, command_result("play") still reloads
        // spotifyconnect:// once the queue holds the spotify:playlist:other placeholder
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 35, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of("spotify:playlist:other")));
        assertThat(uriProtocol.overridePlayback(PLAYER_ID, "spotify:playlist:other", null)).isTrue();
        verify(wsClient).send(SoloistCommand.play("spotify:playlist:other"));
        session.handleEvent(new SoloistEvent.CommandResult("play"));
        verify(control, times(2)).execute(eq(PLAYER_ID), any());

        manager.shutdown();
    }

    @Test
    void failedOrExpiredSpotifyUriPlayDiscardsPendingFadeInWithoutLoadingSilentStream() {
        AtomicReference<Instant> now = new AtomicReference<>(FIXED_CLOCK.instant());
        Clock mutableClock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        SoloistManager timedManager = new SoloistManager(players, queries, control, mailboxes, playerSettingsService,
                settingsStore, TestTexts.TRANSLATIONS, true, Duration.ofMillis(60),
                (id, config, settings, callbacks) -> {
                    SoloistSession s = new SoloistSession(id, config, audioCapture, callbacks,
                            (cmd, env) -> cmd.contains("setup-api-key") ? immediateSuccessProcess() : idleProcess(),
                            Map.of(), mutableClock, Duration.ofMillis(10), Duration.ofMillis(50), wsClient);
                    createdSession.set(s);
                    return s;
                },
                (script, dir, timeout) -> new Subprocesses.CommandResult(0, "", ""),
                mutableClock, Duration.ZERO, Duration.ofHours(12));

        timedManager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        SpotifyUriProtocol uriProtocol = new SpotifyUriProtocol(timedManager);
        session.handleEvent(new SoloistEvent.AuthState(true, false, "Wohnzimmer"));

        // 1. Deleted/invalid playlist -> Soloist returns error -> player never loads spotifyconnect://
        assertThat(uriProtocol.overridePlayback(PLAYER_ID, "spotify:playlist:deleted", 30.0)).isTrue();
        session.handleEvent(new SoloistEvent.Error("context not found"));
        verify(control, never()).execute(eq(PLAYER_ID), any());

        // Later phone takeover must NOT inherit the discarded 30 s alarm fade-in
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, mutableClock.millis(), 1.0), 50, true, true));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.Load(List.of(new RemoteEntry(SPOTIFY_URL, "Spotify Connect", null, 0.0)),
                        0, null, false, PlayerCommand.Origin.ITEM, null)));

        // 2. Expired pending play (no response from Soloist within TTL) -> later takeover also has fadeIn == null
        session.handleEvent(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"));
        assertThat(uriProtocol.overridePlayback(PLAYER_ID, "spotify:playlist:timeout", 45.0)).isTrue();
        now.set(now.get().plus(SoloistManager.PENDING_PLAY_TTL).plusSeconds(1));
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, mutableClock.millis(), 1.0), 50, true, true));
        verify(control, times(2)).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.Load(List.of(new RemoteEntry(SPOTIFY_URL, "Spotify Connect", null, 0.0)),
                        0, null, false, PlayerCommand.Origin.ITEM, null)));

        timedManager.shutdown();
    }

    @Test
    void abortingPendingSpotifyUriPlayOnLoadClearStopPauseOrPowerOffPausesSoloistAndDropsFadeIn() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        SpotifyUriProtocol uriProtocol = new SpotifyUriProtocol(manager);
        String playlistUri = "spotify:playlist:37i9dQZEVXcUELAUJj45OP";
        session.handleEvent(new SoloistEvent.AuthState(true, false, "Wohnzimmer"));
        // Queue holds the spotify:playlist:... placeholder (not yet spotifyconnect://) and Soloist is still inactive
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(playlistUri)));

        // 1. User immediately switches to a radio station -> cancels pending play and pauses Soloist;
        // a late PLAYING arriving shortly afterwards in the mailbox must NOT hijack the radio station!
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0);
        bridge.executed(player, new PlayerCommand.Load(
                List.of(RemoteEntry.of("http://radio.example/stream")), 0, null, false, PlayerCommand.Origin.ITEM),
                Optional.empty());
        verify(wsClient, times(1)).send(SoloistCommand.pause());
        assertThat(manager.cancelPendingPlay(PLAYER_ID)).isFalse();
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 50, true, true));
        verify(control, never()).execute(eq(PLAYER_ID), any());
        verify(wsClient, times(2)).send(SoloistCommand.pause());
        session.handleEvent(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"));

        // 2. Clear -> cancels pending play and pauses Soloist
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0);
        bridge.executed(player, new PlayerCommand.Clear(), Optional.empty());
        verify(wsClient, times(3)).send(SoloistCommand.pause());
        assertThat(manager.cancelPendingPlay(PLAYER_ID)).isFalse();

        // 3. Stop -> cancels pending play and pauses Soloist; Stop when Spotify plays on ANOTHER device does NOT pause it
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0);
        bridge.executed(player, new PlayerCommand.Stop(), Optional.empty());
        verify(wsClient, times(4)).send(SoloistCommand.pause());
        assertThat(manager.cancelPendingPlay(PLAYER_ID)).isFalse();
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        bridge.executed(player, new PlayerCommand.Stop(), Optional.empty());
        verify(wsClient, times(4)).send(SoloistCommand.pause());
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(playlistUri)));

        // 4. Pause (explicit pause 1 and toggle pause) -> cancels pending play and pauses Soloist; pause 0 does not
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0);
        bridge.executed(player, new PlayerCommand.Pause(false), Optional.empty());
        verify(wsClient, times(4)).send(SoloistCommand.pause());
        bridge.executed(player, new PlayerCommand.Pause(true), Optional.empty());
        verify(wsClient, times(5)).send(SoloistCommand.pause());
        assertThat(manager.cancelPendingPlay(PLAYER_ID)).isFalse();

        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0);
        bridge.executed(player, new PlayerCommand.Pause(null), Optional.empty());
        verify(wsClient, times(6)).send(SoloistCommand.pause());
        assertThat(manager.cancelPendingPlay(PLAYER_ID)).isFalse();

        // 5. Power off -> cancels pending play and pauses Soloist; a late PLAYING must NOT turn playback back on
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 20.0);
        currentPlayerSettings = currentPlayerSettings.withPower(currentPlayerSettings.power().withOn(false));
        bridge.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty());
        verify(wsClient, times(7)).send(SoloistCommand.pause());
        assertThat(manager.cancelPendingPlay(PLAYER_ID)).isFalse();
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 50, true, true));
        verify(control, never()).execute(eq(PLAYER_ID), any());
        verify(wsClient, times(8)).send(SoloistCommand.pause());

        // 6. Mixed Load list starting with a non-Spotify item pauses Soloist, whereas starting on the Spotify URI does not
        bridge.executed(player, new PlayerCommand.Load(
                List.of(RemoteEntry.of("http://radio.example/stream"), RemoteEntry.of(playlistUri)),
                0, null, false, PlayerCommand.Origin.ITEM), Optional.empty());
        verify(wsClient, times(9)).send(SoloistCommand.pause());
        bridge.executed(player, new PlayerCommand.Load(
                List.of(RemoteEntry.of("http://radio.example/stream"), RemoteEntry.of(playlistUri)),
                1, null, false, PlayerCommand.Origin.ITEM), Optional.empty());
        verify(wsClient, times(9)).send(SoloistCommand.pause());

        manager.shutdown();
    }

    @Test
    void showsBriefDisplayErrorWhenSpotifyUriCannotBeStarted() {
        SpotifyUriProtocol uriProtocol = new SpotifyUriProtocol(manager);
        String playlistUri = "spotify:playlist:37i9dQZEVXcUELAUJj45OP";

        // 1. No session yet (Spotify Connect not enabled for this player) -> brief display message
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, null);

        // 2. Session exists, but not logged in -> brief display message
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, null);

        // 3. Logged in, Soloist rejects URI with error -> brief display message
        session.handleEvent(new SoloistEvent.AuthState(true, false, "Wohnzimmer"));
        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, null);
        session.handleEvent(new SoloistEvent.Error("context not found"));

        ArgumentCaptor<DisplayParts> shown = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display, times(3)).showBriefly(shown.capture(), eq(0));
        assertThat(shown.getAllValues()).extracting(p -> p.line.get(0))
                .containsOnly(TestTexts.TRANSLATIONS.text(DeviceProfile.CLIENT, "PLUGIN_SPOTIFY_MODULE_NAME"));
        assertThat(shown.getAllValues()).extracting(p -> p.line.get(1)).containsExactly(
                TestTexts.TRANSLATIONS.text(DeviceProfile.CLIENT, "PLUGIN_SPOTIFY_ERROR_NOT_ENABLED"),
                TestTexts.TRANSLATIONS.text(DeviceProfile.CLIENT, "PLUGIN_SPOTIFY_ERROR_NOT_LOGGED_IN"),
                TestTexts.TRANSLATIONS.text(DeviceProfile.CLIENT, "PLUGIN_SPOTIFY_ERROR_PLAY_FAILED"));

        manager.shutdown();
    }

    @Test
    void shuffleAndRepeatSyncBidirectionallyAndFollowPlayerOnPlayUri() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();

        // 1. Phone takeover with shuffle=true and repeat=CONTEXT -> player UI reflects Spotify's options (no echo back)
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 50, false, 0));
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 50, true, true,
                new SoloistEvent.Options(true, SoloistEvent.RepeatMode.CONTEXT)));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.TRACKS.ordinal())));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetRepeat(PlayerSettings.Repeat.PLAYLIST.ordinal())));
        verify(wsClient, never()).send(SoloistCommand.setShuffle(true));
        verify(wsClient, never()).send(SoloistCommand.setRepeatContext(true));

        // Player now plays Spotify with shuffle=TRACKS, repeat=PLAYLIST
        currentPlayerSettings = currentPlayerSettings.withPlayback(currentPlayerSettings.playback()
                .withShuffle(PlayerSettings.Shuffle.TRACKS).withRepeat(PlayerSettings.Repeat.PLAYLIST));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 50, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));

        // 2. Spotify app changes options (shuffle=false, repeat=TRACK) -> player follows; duplicate event is ignored
        session.handleEvent(new SoloistEvent.OptionsChanged(new SoloistEvent.Options(false, SoloistEvent.RepeatMode.TRACK)));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.OFF.ordinal())));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetRepeat(PlayerSettings.Repeat.SONG.ordinal())));
        currentPlayerSettings = currentPlayerSettings.withPlayback(currentPlayerSettings.playback()
                .withShuffle(PlayerSettings.Shuffle.OFF).withRepeat(PlayerSettings.Repeat.SONG));
        session.handleEvent(new SoloistEvent.OptionsChanged(new SoloistEvent.Options(false, SoloistEvent.RepeatMode.TRACK)));
        verify(control, times(1)).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.OFF.ordinal())));

        // 3. User toggles shuffle/repeat on the player -> forwarded to Soloist; echo does not loop back
        currentPlayerSettings = currentPlayerSettings.withPlayback(currentPlayerSettings.playback()
                .withShuffle(PlayerSettings.Shuffle.TRACKS).withRepeat(PlayerSettings.Repeat.PLAYLIST));
        bridge.executed(player, new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.TRACKS.ordinal()), Optional.empty());
        bridge.executed(player, new PlayerCommand.SetRepeat(PlayerSettings.Repeat.PLAYLIST.ordinal()), Optional.empty());
        verify(wsClient).send(SoloistCommand.setShuffle(true));
        verify(wsClient).send(SoloistCommand.setRepeatTrack(false));
        verify(wsClient).send(SoloistCommand.setRepeatContext(true));
        session.handleEvent(new SoloistEvent.OptionsChanged(new SoloistEvent.Options(true, SoloistEvent.RepeatMode.CONTEXT)));
        verify(control, times(1)).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN,
                new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.TRACKS.ordinal())));

        // 4. While another device has Spotify, player shuffle/repeat changes are NOT sent to Soloist
        session.handleEvent(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"));
        currentPlayerSettings = currentPlayerSettings.withPlayback(currentPlayerSettings.playback()
                .withShuffle(PlayerSettings.Shuffle.OFF).withRepeat(PlayerSettings.Repeat.OFF));
        bridge.executed(player, new PlayerCommand.SetShuffle(PlayerSettings.Shuffle.OFF.ordinal()), Optional.empty());
        bridge.executed(player, new PlayerCommand.SetRepeat(PlayerSettings.Repeat.OFF.ordinal()), Optional.empty());
        verify(wsClient, never()).send(SoloistCommand.setShuffle(false));
        verify(wsClient, never()).send(SoloistCommand.setRepeatContext(false));

        // 5. Alarm / favorite / preset via playUri: player's shuffle (TRACKS) & repeat (OFF) win over Soloist's options
        SpotifyUriProtocol uriProtocol = new SpotifyUriProtocol(manager);
        String playlistUri = "spotify:playlist:37i9dQZEVXcUELAUJj45OP";
        currentPlayerSettings = currentPlayerSettings.withPlayback(currentPlayerSettings.playback()
                .withShuffle(PlayerSettings.Shuffle.TRACKS).withRepeat(PlayerSettings.Repeat.OFF));
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 50, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(playlistUri)));

        uriProtocol.overridePlayback(PLAYER_ID, playlistUri, 15.0);
        session.handleEvent(new SoloistEvent.PlaybackState(SoloistEvent.Status.PLAYING, null, null,
                new SoloistEvent.Position(0L, FIXED_CLOCK.millis(), 1.0), 50, true, true,
                new SoloistEvent.Options(false, SoloistEvent.RepeatMode.CONTEXT)));
        verify(wsClient, times(2)).send(SoloistCommand.setShuffle(true));
        verify(wsClient).send(SoloistCommand.setRepeatContext(false));

        manager.shutdown();
    }

    @Test
    void staysPassiveOnUnsupportedOperatingSystems() {
        SoloistManager passive = new SoloistManager(players, queries, control, mailboxes, playerSettingsService,
                settingsStore, TestTexts.TRANSLATIONS, false, Duration.ofMillis(60),
                (id, cfg, settings, cb) -> { throw new AssertionError("must not create session"); });

        passive.reconcilePlayer(PLAYER_ID);

        assertThat(passive.session(PLAYER_ID)).isEmpty();
        assertThat(passive.statusResult()).isEqualTo(new ActionResult.Done("PLUGIN_SPOTIFY_STATUS_PASSIVE"));
        passive.shutdown();
    }

    @Test
    void bridgeHandlesExplicitPauseJumpAndSpotifyLoadWhilePausedWithoutDoubleSkip() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.isPaused()).thenReturn(false);

        // Soloist is PAUSED (so player is STOPPED, isPaused() == false)
        session.handleEvent(new SoloistEvent.DeviceChanged(true, "Wohnzimmer"));
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));

        // Bug 1: explicit pause 1 on a stopped Spotify player must send pause, NOT play
        bridge.executed(player, new PlayerCommand.Pause(true), Optional.empty());
        verify(wsClient).send(SoloistCommand.pause());
        verify(wsClient, never()).send(SoloistCommand.play());

        // Bug 2: Next/Prev/Jump while paused must skip & resume Soloist
        bridge.executed(player, new PlayerCommand.Jump(1, true, false), Optional.empty());
        verify(wsClient).send(SoloistCommand.skipNext());
        verify(wsClient, times(1)).send(SoloistCommand.play());

        bridge.executed(player, new PlayerCommand.Jump(-1, true, false), Optional.empty());
        verify(wsClient).send(SoloistCommand.skipPrev());
        verify(wsClient, times(2)).send(SoloistCommand.play());

        // Bug 3: explicitly loading spotifyconnect://<id> (e.g. from Favorites) resumes Soloist
        bridge.executed(player, new PlayerCommand.Load(
                List.of(RemoteEntry.of(SPOTIFY_URL)), 0, null, false, PlayerCommand.Origin.ITEM), Optional.empty());
        verify(wsClient, times(3)).send(SoloistCommand.play());

        // No double-skip: when Soloist is already PLAYING, PlayerControl.jump already delegated via handleSkip
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
        bridge.executed(player, new PlayerCommand.Jump(1, true, false), Optional.empty());
        verify(wsClient, times(1)).send(SoloistCommand.skipNext());

        manager.shutdown();
    }

    @Test
    void powerOffPausesAndPowerOnResumesSoloistAsThePlayerSettingDecides() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        when(playback.currentEntry()).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        session.handleEvent(new SoloistEvent.DeviceChanged(true, "Wohnzimmer"));
        PlayerSettings on = currentPlayerSettings;
        PlayerSettings off = on.withPower(on.power().withOn(false));

        // Power off while Spotify plays -> pause Soloist
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
        currentPlayerSettings = off;
        bridge.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty());
        verify(wsClient, times(1)).send(SoloistCommand.pause());

        // Power off also pauses when Soloist's status is not PLAYING (the case that left Soloist running)
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
        bridge.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty());
        verify(wsClient, times(2)).send(SoloistCommand.pause());

        // Power on with "play at power on": the core plays again -> resume Soloist
        currentPlayerSettings = on;
        when(playback.isPlaying(false)).thenReturn(true);
        bridge.executed(player, new PlayerCommand.SetPower(true, false), Optional.empty());
        verify(wsClient, times(1)).send(SoloistCommand.play());

        // Power on without playing ("nothing at power on") -> Soloist stays paused
        when(playback.isPlaying(false)).thenReturn(false);
        bridge.executed(player, new PlayerCommand.SetPower(true, false), Optional.empty());
        verify(wsClient, times(1)).send(SoloistCommand.play());

        // Another device has Spotify now -> neither pause nor play
        session.handleEvent(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"));
        currentPlayerSettings = off;
        bridge.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty());
        currentPlayerSettings = on;
        when(playback.isPlaying(false)).thenReturn(true);
        bridge.executed(player, new PlayerCommand.SetPower(true, false), Optional.empty());
        verify(wsClient, times(2)).send(SoloistCommand.pause());
        verify(wsClient, times(1)).send(SoloistCommand.play());

        // A player that does not play Spotify is left alone
        session.handleEvent(new SoloistEvent.DeviceChanged(true, "Wohnzimmer"));
        when(playback.currentEntry()).thenReturn(Optional.of(new LibraryTrack(1L, "file:///local.flac")));
        currentPlayerSettings = off;
        bridge.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty());
        verify(wsClient, times(2)).send(SoloistCommand.pause());

        manager.shutdown();
    }

    @Test
    void soloistPausedWhilePlayerIsOffAndPausedStopsThePlaybackAndItsCapture() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        session.handleEvent(new SoloistEvent.DeviceChanged(true, "Wohnzimmer"));
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));

        // Power off with "pause": the status for the clients says STOP (power is off), the playback is only paused
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 50, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));
        when(playback.isStopped()).thenReturn(false);

        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN, new PlayerCommand.Stop()));

        // Already stopped (power off with "stop"): nothing more to do
        when(playback.isStopped()).thenReturn(true);
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
        session.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PAUSED));
        verify(control, times(1)).execute(PLAYER_ID,
                new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN, new PlayerCommand.Stop()));

        manager.shutdown();
    }

    @Test
    void disconnectGracePeriodKeepsSessionOnBriefDropAndStopsAfterGraceOrForget() throws Exception {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session = createdSession.get();
        assertThat(manager.session(PLAYER_ID)).contains(session);

        // Brief Wi-Fi drop followed by reconnect cancels grace stop -> same session stays alive
        when(player.connected()).thenReturn(false);
        manager.onDisconnected(new PlayerEvent.Disconnected(PLAYER_ID));
        Thread.sleep(20);
        when(player.connected()).thenReturn(true);
        manager.onReconnected(new PlayerEvent.Reconnected(PLAYER_ID));
        Thread.sleep(90);
        assertThat(manager.session(PLAYER_ID)).containsSame(session);

        // Sustained disconnect stops session after grace period expires
        when(player.connected()).thenReturn(false);
        manager.onDisconnected(new PlayerEvent.Disconnected(PLAYER_ID));
        long deadline = System.currentTimeMillis() + 2000;
        while (manager.session(PLAYER_ID).isPresent() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(manager.session(PLAYER_ID)).isEmpty();

        // Forgotten stops immediately without waiting for grace period
        when(player.connected()).thenReturn(true);
        manager.reconcilePlayer(PLAYER_ID);
        assertThat(manager.session(PLAYER_ID)).isPresent();
        manager.onForgotten(new PlayerEvent.Forgotten(PLAYER_ID));
        deadline = System.currentTimeMillis() + 2000;
        while (manager.session(PLAYER_ID).isPresent() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(manager.session(PLAYER_ID)).isEmpty();
        manager.shutdown();
    }

    private static Process immediateSuccessProcess() {
        return new Process() {
            @Override public java.io.OutputStream getOutputStream() { return new java.io.ByteArrayOutputStream(); }
            @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public java.io.InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() { return 0; }
            @Override public boolean waitFor(long timeout, java.util.concurrent.TimeUnit unit) { return true; }
            @Override public int exitValue() { return 0; }
            @Override public void destroy() { }
        };
    }

    @Test
    void playerRenameRestartsSessionWithNewDeviceName() {
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession first = createdSession.get();
        assertThat(first.config().deviceName()).isEqualTo("Wohnzimmer");

        currentPlayerSettings = currentPlayerSettings.withName("Küche");
        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession second = createdSession.get();
        assertThat(second).isNotSameAs(first);
        assertThat(second.config().deviceName()).isEqualTo("Küche");

        manager.shutdown();
    }

    @Test
    void multiPlayerSwitchingIsolatesCoversAndResumesWhenSwitchingBack() {
        PlayerId player2Id = PlayerId.of("00:04:20:1f:67:9a");
        String spotifyUrl2 = SpotifyProtocol.url(player2Id);
        Player player2 = mock(Player.class);
        PlayerMailbox mailbox2 = mock(PlayerMailbox.class);
        PlayerSettings settings2 = PlayerSettings.defaults(DeviceProfile.CLIENT).withName("Boom");

        when(player2.id()).thenReturn(player2Id);
        when(player2.connected()).thenReturn(true);
        when(player2.playback()).thenReturn(Optional.of(mock(Playback.class)));
        when(players.of(player2Id)).thenReturn(Optional.of(player2));
        when(players.all()).thenReturn(List.of(player, player2));
        when(mailboxes.of(player2Id)).thenReturn(mailbox2);
        doAnswer(inv -> {
            inv.<Runnable>getArgument(0).run();
            return null;
        }).when(mailbox2).post(any());
        when(mailbox2.schedule(any(), any())).thenReturn(mock(ScheduledFuture.class));
        when(playerSettingsService.get(PlayerSettings.AREA, player2Id)).thenReturn(settings2);
        when(playerSettingsService.get(PlayerSpotifySettings.AREA, player2Id)).thenReturn(PlayerSpotifySettings.DEFAULTS);

        manager.reconcilePlayer(PLAYER_ID);
        SoloistSession session1 = manager.session(PLAYER_ID).orElseThrow();
        manager.reconcilePlayer(player2Id);
        SoloistSession session2 = manager.session(player2Id).orElseThrow();

        SoloistEvent.TrackInfo trackA = new SoloistEvent.TrackInfo(
                "spotify:track:a", "Track A", "Artist A", "Album A", "https://cover/a", 200_000L);
        SoloistEvent.TrackInfo trackB = new SoloistEvent.TrackInfo(
                "spotify:track:b", "Track B", "Artist B", "Album B", "https://cover/b", 180_000L);

        // 1. Player 1 starts playing Track A (Player 2 receives inactive broadcast)
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 50, false, 0));
        when(queries.status(player2Id)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 50, false, 0));

        session1.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackA,
                new SoloistEvent.Position(1_000L, FIXED_CLOCK.millis(), 1.0), 100, true, true));
        session2.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackA,
                new SoloistEvent.Position(1_000L, FIXED_CLOCK.millis(), 1.0), 100, false, true));

        assertThat(protocol.metadata(new RemoteMetadata.Source(SPOTIFY_URL, "Track A", "s24le", 2117000, null)))
                .map(RemoteMetadata::cover).contains("https://cover/a");
        assertThat(protocol.metadata(new RemoteMetadata.Source(spotifyUrl2, "Spotify", "s24le", 2117000, null)))
                .isEmpty();

        // Player 1 now has spotifyconnect in its queue and is playing
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 50, false, 1));
        when(queries.queued(PLAYER_ID, 0)).thenReturn(Optional.of(RemoteEntry.of(SPOTIFY_URL)));

        // 2. Switch to Player 2 playing Track B (Spotify broadcasts Track B to both, active=false on Player 1)
        session1.handleEvent(new SoloistEvent.DeviceChanged(false, "Wohnzimmer"));
        session1.handleEvent(new SoloistEvent.TrackChanged(trackB));
        session1.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackB,
                new SoloistEvent.Position(2_000L, FIXED_CLOCK.millis(), 1.0), 100, false, true));
        session2.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackB,
                new SoloistEvent.Position(2_000L, FIXED_CLOCK.millis(), 1.0), 100, true, true));

        // Player 1 was stopped and keeps its OWN Track A cover (no Track B cover leak!)
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN, new PlayerCommand.Stop()));
        assertThat(protocol.metadata(new RemoteMetadata.Source(SPOTIFY_URL, "Track A", "s24le", 2117000, null)))
                .map(RemoteMetadata::cover).contains("https://cover/a");
        // Player 2 loaded Spotify Connect and shows Track B
        assertThat(protocol.metadata(new RemoteMetadata.Source(spotifyUrl2, "Track B", "s24le", 2117000, null)))
                .map(RemoteMetadata::cover).contains("https://cover/b");

        // Player 1 is now STOPPED on spotifyconnect; Player 2 is PLAYING on spotifyconnect
        when(queries.status(PLAYER_ID)).thenReturn(statusWith(PlayerStatus.Mode.STOP, 50, false, 1));
        when(queries.status(player2Id)).thenReturn(statusWith(PlayerStatus.Mode.PLAY, 50, false, 1));
        when(queries.queued(player2Id, 0)).thenReturn(Optional.of(RemoteEntry.of(spotifyUrl2)));

        // 3. Switch BACK to Player 1 playing Track B -> Player 2 stops, Player 1 resumes cleanly with Play
        session2.handleEvent(new SoloistEvent.DeviceChanged(false, "Boom"));
        session2.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackB,
                new SoloistEvent.Position(8_000L, FIXED_CLOCK.millis(), 1.0), 100, false, true));
        session1.handleEvent(new SoloistEvent.DeviceChanged(true, "Wohnzimmer"));
        session1.handleEvent(new SoloistEvent.TrackChanged(trackB));
        session1.handleEvent(new SoloistEvent.PlaybackChanged(SoloistEvent.Status.PLAYING));
        session1.handleEvent(new SoloistEvent.PlaybackState(
                SoloistEvent.Status.PLAYING, trackB,
                new SoloistEvent.Position(8_000L, FIXED_CLOCK.millis(), 1.0), 100, true, true));

        verify(control).execute(player2Id, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN, new PlayerCommand.Stop()));
        verify(control).execute(PLAYER_ID, new PlayerCommand.Internal(PlayerCommand.Source.PLUGIN, new PlayerCommand.Play()));
        assertThat(protocol.metadata(new RemoteMetadata.Source(SPOTIFY_URL, "Track B", "s24le", 2117000, null)))
                .map(RemoteMetadata::cover).contains("https://cover/b");

        manager.shutdown();
    }

    private static Process idleProcess() {
        return new Process() {
            private volatile boolean alive = true;
            @Override public java.io.OutputStream getOutputStream() { return new java.io.ByteArrayOutputStream(); }
            @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public java.io.InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() throws InterruptedException {
                synchronized (this) {
                    while (alive) wait();
                }
                return 0;
            }
            @Override public int exitValue() { return 0; }
            @Override public boolean isAlive() { return alive; }
            @Override public void destroy() {
                synchronized (this) {
                    alive = false;
                    notifyAll();
                }
            }
        };
    }
}
