package net.haraldkreuzer.jslimserver.core.player;

import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylistPosition;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylists;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.PlayQueue;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * The Perl logic of the player commands (Commands.pm playcontrol, mixer, power, sleep, playlist …) against a mocked
 * Playback and the player's stored settings.
 */
class PlayerControlTest {

    private static final PlayerId PLAYER = PlayerId.of("00:04:20:cc:cc:cc");

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final SavedPlaylistPosition savedPlaylistPosition = mock(SavedPlaylistPosition.class);
    private final Players players = new Players();
    private final PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
    private final List<Object> events = new ArrayList<>();
    private final ApplicationEventPublisher publisher = events::add;
    /** A listener of the executed commands (the alarm clock, Random Mix) */
    private final CommandListener listener = mock(CommandListener.class);
    private final ObjectProvider<CommandListener> listeners = listenersOf(listener);
    /** The fades end at once: what is asked for is kept in {@link #fadeCalls} */
    private final VolumeFades fades = mock(VolumeFades.class);
    private final List<Double> fadeCalls = new ArrayList<>();
    private final SavedPlaylists savedPlaylists = mock(SavedPlaylists.class);
    private final PlayerControl control = new PlayerControl(mailboxes, savedPlaylistPosition, players,
            settingsService, publisher, listeners, fades, savedPlaylists);

    /** The stored settings of the player; every change is kept in {@link #changes} */
    private PlayerSettings settings;
    private final List<PlayerSettings> changes = new ArrayList<>();
    private Playback playback;
    private Player player;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        doAnswer(call -> {
            fadeCalls.add(call.getArgument(1));
            Runnable done = call.getArgument(2);
            if (done != null) done.run();
            return null;
        }).when(fades).fade(any(), anyDouble(), any());
        playback = mock(Playback.class);
        connect(DeviceProfile.CLIENT);
        settings = PlayerSettings.defaults(DeviceProfile.CLIENT);
        power(true);
        when(settingsService.get(PlayerSettings.AREA, PLAYER)).thenAnswer(call -> settings);
        when(settingsService.update(eq(PlayerSettings.AREA), eq(PLAYER), any())).thenAnswer(call -> {
            settings = ((UnaryOperator<PlayerSettings>) call.getArgument(2)).apply(settings);
            changes.add(settings);
            return settings;
        });
    }

    @AfterEach
    void stopMailboxes() {
        mailboxes.shutdown();
    }

    /** the player with its playback, attached in its mailbox as at its HELO */
    private void connect(DeviceProfile profile) {
        player = players.connect(PLAYER, TestDevice.silent(), profile, "0");
        mailboxes.of(PLAYER).run(() -> player.playback(playback));
    }

    private void power(boolean on) {
        settings = settings.withPower(settings.power().withOn(on));
    }

    private void volume(int volume, boolean muted) {
        settings = settings.withAudio(settings.audio().withVolume(volume))
                .withPlayback(settings.playback().withMuted(muted));
    }

    @Test
    void mixerControlsStayWithinTheDevicesRange() {
        DeviceProfile boom = new DeviceProfile("boom", "boom", "Squeezebox Boom",
                DeviceProfile.CLIENT.formats(), DeviceProfile.CLIENT.maxSampleRate(),
                DeviceProfile.CLIENT.maxSampleSize(),
                DeviceProfile.CLIENT.features(), DeviceProfile.CLIENT.mixer().withBass(new DeviceProfile.Range(-23, 23))
                .withTreble(new DeviceProfile.Range(-23, 23)).withXl(new DeviceProfile.Range(0, 3)),
                DeviceProfile.CLIENT.volumeCurve(), DeviceProfile.Display.BOOM, DeviceProfile.Home.BOOM);
        connect(boom);
        settings = PlayerSettings.defaults(boom).withAudio(PlayerSettings.defaults(boom).audio().withBass(20));

        control.execute(PLAYER, new PlayerCommand.SetMixer(MixerControl.BASS, 2, true));
        control.execute(PLAYER, new PlayerCommand.SetMixer(MixerControl.BASS, 5, true));
        control.execute(PLAYER, new PlayerCommand.SetMixer(MixerControl.TREBLE, -30, false));
        control.execute(PLAYER, new PlayerCommand.SetMixer(MixerControl.STEREO_XL, 2, false));

        assertThat(changes).extracting(s -> s.audio().bass()).containsExactly(22, 23, 23, 23);
        assertThat(changes.get(2).audio().treble()).isEqualTo(-23);
        assertThat(changes.get(3).audio().stereoXl()).isEqualTo(2);
    }

    @Test
    void playingSwitchesAPlayerThatIsOffOnWithoutResumingByItself() {
        // Perl: Source::playmode play/resume — if (!$client->power()) {$client->power(1);}
        when(playback.count()).thenReturn(1);
        when(playback.isStopped()).thenReturn(true);
        power(false);

        control.execute(PLAYER, new PlayerCommand.Play());

        assertThat(events).contains(new PlayerEvent.PowerChanged(PLAYER, true));
        verify(playback).play(0, (Double) null);
    }

    @Test
    void unknownPlayerIsNotExecuted() {
        assertThat(control.execute(PlayerId.of("00:04:20:dd:dd:dd"), new PlayerCommand.Stop())).isFalse();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CommandListener> listenersOf(CommandListener... beans) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        for (int i = 0; i < beans.length; i++) factory.addBean("listener" + i, beans[i]);
        return factory.getBeanProvider(CommandListener.class);
    }

    @Test
    void theListenersHearTheCommandWithItsSourceButWithoutWrappers() {
        // Perl: subscribers get the request with its source ('ALARM', 'PLUGIN_RANDOMPLAY'); none for the user's
        PlayerCommand pause = new PlayerCommand.Pause(true);
        control.execute(PLAYER, new PlayerCommand.FromController(pause, 7, null, null));
        control.execute(PLAYER, new PlayerCommand.Internal(PlayerCommand.Source.ALARM, new PlayerCommand.Stop()));

        verify(listener).executed(player, pause, Optional.empty());
        verify(listener).executed(player, new PlayerCommand.Stop(), Optional.of(PlayerCommand.Source.ALARM));
        verify(playback).stop();
    }

    @Test
    void onlyACommandThatWasDoneIsHeard() {
        // Perl: a request is notified only when it is done; powerCommand returns before ($newpower == $client->power),
        // playlistJumpCommand in an empty playlist (count || return)
        power(true);
        control.execute(PLAYER, new PlayerCommand.FromController(new PlayerCommand.SetPower(true, false), 7, null, null));
        playlistOf(0, 0);
        control.execute(PLAYER, new PlayerCommand.Jump(1, true, false));
        verify(listener, never()).executed(any(), any(), any());

        PlayerCommand off = new PlayerCommand.SetPower(false, false);
        control.execute(PLAYER, off);
        verify(listener).executed(player, off, Optional.empty());
    }

    @Test
    void theListenersHearTheStartBeforeWhatTheCommandCauses_thenWhetherItWasDone() {
        // Perl: execute queues the notification of a command before its function runs; one that did nothing is taken
        // back
        power(true);
        PlayerCommand on = new PlayerCommand.SetPower(true, false);
        control.execute(PLAYER, on);
        var skipped = inOrder(listener);
        skipped.verify(listener).starting(player, on, Optional.empty(), false);
        skipped.verify(listener).skipped(player, on, Optional.empty());

        PlayerCommand off = new PlayerCommand.SetPower(false, false);
        doAnswer(call -> events.add("starting")).when(listener).starting(player, off, Optional.empty(), false);
        doAnswer(call -> events.add("executed")).when(listener).executed(player, off, Optional.empty());
        events.clear();
        control.execute(PLAYER, off);
        assertThat(events).containsSubsequence("starting", new PlayerEvent.PowerChanged(PLAYER, false), "executed");
        verify(listener, never()).skipped(player, off, Optional.empty());

        PlayerCommand announced = new PlayerCommand.SetPower(true, false);
        control.executeAnnounced(PLAYER, announced);
        verify(listener).starting(player, announced, Optional.empty(), true);
    }

    @Test
    void pauseTogglesFromPlayAndResumesWhenPaused() {
        when(playback.isPlaying(false)).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Pause(null));
        verify(playback).pause();

        when(playback.isPlaying(false)).thenReturn(false);
        when(playback.isPaused()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Pause(null));
        verify(playback).resume(null);
    }

    @Test
    void pauseOnlyFromPlay() {
        when(playback.isStopped()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Pause(true));
        verify(playback, never()).pause();
    }

    @Test
    void pauseZeroStartsAStoppedPlayer() {
        playlistOf(3, 1);
        when(playback.isStopped()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Pause(false));

        verify(playback).play(1, (Double) null);
    }

    // =================================================================================================================
    // Perl: the showBriefly(currentSongLines) of playcontrolCommand and playlistJumpCommand
    // =================================================================================================================

    private List<Object> statuses() {
        return events.stream().filter(e -> e instanceof PlayerEvent.StatusShown).toList();
    }

    @Test
    void pauseResumeAndStopShowTheStatusWhenTheyChangeIt() {
        when(playback.isPlaying(false)).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Pause(true));
        when(playback.isPlaying(false)).thenReturn(false);
        when(playback.isPaused()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Play());
        control.execute(PLAYER, new PlayerCommand.Stop());
        assertThat(statuses()).containsExactly(new PlayerEvent.StatusShown(PLAYER, false, null, true),
                new PlayerEvent.StatusShown(PLAYER, false, null, true), new PlayerEvent.StatusShown(PLAYER, false, null, true));

        // Perl: if ($curmode ne $wantmode) — nothing changes, nothing shows
        events.clear();
        when(playback.isPaused()).thenReturn(false);
        when(playback.isStopped()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Pause(true));
        control.execute(PLAYER, new PlayerCommand.Stop());
        assertThat(statuses()).isEmpty();
    }

    /**
     * Perl: playcontrolCommand compares the play mode — a player that buffers (or plays its line in, which never
     * leaves buffering) is in play mode: play and pause 0 change nothing, pause goes to the engine
     */
    @Test
    void whileBuffering_playAndResumeDoNothing_pauseGoesToTheEngine() {
        playlistOf(3, 1);
        when(playback.isPlaying(false)).thenReturn(true);
        when(playback.isPlaying()).thenReturn(false);

        control.execute(PLAYER, new PlayerCommand.Play());
        control.execute(PLAYER, new PlayerCommand.Pause(false));
        verify(playback, never()).jump(anyInt());
        verify(playback, never()).play(anyInt(), (Double) any());
        verify(playback, never()).resume((Double) any());

        control.execute(PLAYER, new PlayerCommand.Pause(true));
        verify(playback).pause();
    }

    /** Perl: Bug 6813 — play of a stopped player goes through playlist jump, with its status */
    @Test
    void playOfAStoppedPlayerJumps() {
        playlistOf(3, 1);
        when(playback.isStopped()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.Play());
        verify(playback).jump(1);
        verify(playback).play(1, (Double) null);
        assertThat(statuses()).containsExactly(new PlayerEvent.StatusShown(PLAYER, true, null, true));
    }

    @Test
    void aJumpShowsTheStatusWithItsIcon() {
        playlistOf(5, 2);
        control.execute(PLAYER, new PlayerCommand.Jump(1, true, false));
        control.execute(PLAYER, new PlayerCommand.Jump(0, true, false));
        control.execute(PLAYER, new PlayerCommand.Jump(-1, true, false));
        control.execute(PLAYER, new PlayerCommand.Jump(4, false, false));
        assertThat(statuses()).containsExactly(
                new PlayerEvent.StatusShown(PLAYER, true, PlayerEvent.StatusShown.IconStyle.FWD, true),
                new PlayerEvent.StatusShown(PLAYER, true, PlayerEvent.StatusShown.IconStyle.REW, true),
                new PlayerEvent.StatusShown(PLAYER, true, PlayerEvent.StatusShown.IconStyle.REW, true),
                new PlayerEvent.StatusShown(PLAYER, true, null, true));
    }

    /** Perl: execute(["pause", 1, undef, 1]) — powering off pauses without the popup */
    @Test
    void powerOffPausesWithoutThePopup() {
        when(playback.isPlaying()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.SetPower(false, false));
        assertThat(statuses()).containsExactly(new PlayerEvent.StatusShown(PLAYER, false, null, false));
    }

    @Test
    void relativeVolume() {
        volume(30, false);
        control.execute(PLAYER, new PlayerCommand.SetVolume(5, true));
        assertThat(settings.audio().volume()).isEqualTo(35);
        assertThat(events).containsExactly(new PlayerEvent.VolumeChanged(PLAYER, 35));
    }

    @Test
    void volumeChangeWhileMutedUnmutesAndStartsFromZero() {
        volume(-30, true);

        control.execute(PLAYER, new PlayerCommand.SetVolume(5, true));

        assertThat(settings.playback().muted()).isFalse();
        assertThat(settings.audio().volume()).isEqualTo(5);
        assertThat(events).contains(new PlayerEvent.MutingChanged(PLAYER, false));
    }

    @Test
    void mutingKeepsTheVolumeNegative() {
        volume(30, false);

        control.execute(PLAYER, new PlayerCommand.SetMuting(null));

        assertThat(settings.playback().muted()).isTrue();
        assertThat(settings.audio().volume()).isEqualTo(-30);
        assertThat(events).contains(new PlayerEvent.MutingChanged(PLAYER, true));
        // Perl: fade_volume(-0.3125, \&_mixer_mute) — muted at the end of the fade
        assertThat(fadeCalls).containsExactly(-0.3125);
    }

    @Test
    void mutingWaitsForTheEndOfTheFade() {
        volume(30, false);
        doNothing().when(fades).fade(any(), anyDouble(), any());

        control.execute(PLAYER, new PlayerCommand.SetMuting(true));

        assertThat(settings.playback().muted()).isFalse();
        assertThat(settings.audio().volume()).isEqualTo(30);
    }

    @Test
    void unmutingClearsTheMuteAtOnceAndTurnsTheVolumePositiveAfterTheFade() {
        volume(-30, true);
        List<Runnable> done = new ArrayList<>();
        doAnswer(call -> done.add(call.getArgument(2))).when(fades).fade(any(), anyDouble(), any());

        control.execute(PLAYER, new PlayerCommand.SetMuting(false));
        assertThat(settings.playback().muted()).isFalse();
        assertThat(settings.audio().volume()).isEqualTo(-30);
        verify(fades).fade(player, 0.3125, done.getFirst());

        mailboxes.of(PLAYER).run(done.getFirst());
        assertThat(settings.audio().volume()).isEqualTo(30);
    }

    @Test
    void unmutingTurnsTheVolumePositive() {
        volume(-30, true);

        control.execute(PLAYER, new PlayerCommand.SetMuting(false));

        assertThat(settings.playback().muted()).isFalse();
        assertThat(settings.audio().volume()).isEqualTo(30);
    }

    @Test
    void mutingAMutedPlayerDoesNothing() {
        volume(-30, true);
        control.execute(PLAYER, new PlayerCommand.SetMuting(true));
        assertThat(changes).isEmpty();
    }

    @Test
    void powerToggles() {
        control.execute(PLAYER, new PlayerCommand.SetPower(null, false));
        // Perl: Player::power — remember whether it played, stop (execute(["stop"]): its status), off
        verify(playback).stop();
        assertThat(changes).hasSize(2);
        assertThat(settings.power().on()).isFalse();
        assertThat(events).containsExactly(new PlayerEvent.StatusShown(PLAYER, false, null, true),
                new PlayerEvent.PowerChanged(PLAYER, false));
    }

    @Test
    void powerOffPausesMidTrackUnlessItShouldStop() {
        // Perl: Player::power — PauseOff: pause a playing player, so that power on goes on where it was
        when(playback.isPlaying()).thenReturn(true);
        control.execute(PLAYER, new PlayerCommand.SetPower(false, false));
        verify(playback).pause();
        verify(playback, never()).stop();

        // StopOff: stop
        power(true);
        settings = settings.withPower(settings.power().withOnResume(PlayerSettings.PowerOnResume.STOP_OFF_PLAY_ON));
        control.execute(PLAYER, new PlayerCommand.SetPower(false, false));
        verify(playback).stop();
    }

    @Test
    void powerOnResumesWhatPlayedAtPowerOff() {
        power(false);
        settings = settings.withPlayback(settings.playback().withPlayingAtPowerOff(true));
        when(playback.count()).thenReturn(3);
        when(playback.playingSongIndex()).thenReturn(1);
        when(playback.isStopped()).thenReturn(true);
        when(playback.hasCurrentEntry()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));

        assertThat(events).contains(new PlayerEvent.PowerChanged(PLAYER, true));
        verify(playback).play(1, (Double) null);
    }

    @Test
    void powerOnResumesARadioStreamToo() {
        // Perl: Player::resumeOnPower — "play even if current playlist item is a remote url (bug 7426)": the entry
        // counts, not a library track
        power(false);
        settings = settings.withPlayback(settings.playback().withPlayingAtPowerOff(true));
        when(playback.count()).thenReturn(1);
        when(playback.isStopped()).thenReturn(true);
        when(playback.currentTrack()).thenReturn(null);
        when(playback.hasCurrentEntry()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));

        verify(playback).play(0, (Double) null);
    }

    /** A Boom: a device with a line in of its own */
    private static DeviceProfile withLineIn() {
        return new DeviceProfile("boom", "boom", "Squeezebox Boom",
                DeviceProfile.CLIENT.formats(), DeviceProfile.CLIENT.maxSampleRate(),
                DeviceProfile.CLIENT.maxSampleSize(),
                EnumSet.of(DeviceProfile.Feature.LINE_IN), DeviceProfile.CLIENT.mixer(),
                DeviceProfile.CLIENT.volumeCurve(), DeviceProfile.Display.BOOM, DeviceProfile.Home.BOOM);
    }

    @Test
    void powerOnPlaysTheInputThatIsTheCurrentEntry() {
        // Perl: Boom::power — "Start playing line in on power on, if line in was selected before", without
        // playingAtPowerOff (an input does not count as playing)
        connect(withLineIn());
        power(false);
        playlistOf(2, 1);
        when(playback.isStopped()).thenReturn(true);
        when(playback.playsInput()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));

        verify(playback).play(1, (Double) null);
    }

    @Test
    void powerOnResetsBeforeItLooksForTheInput() {
        // Perl: Player::power → resumeOnPower ("playlist jump 0 1 1") first, then Boom::power looks at the URL: the
        // first entry is no input, nothing plays (measured against the LMS 8.3.0)
        connect(withLineIn());
        power(false);
        settings = settings.withPower(settings.power().withOnResume(PlayerSettings.PowerOnResume.STOP_OFF_RESET_ON));
        playlistOf(2, 1);
        when(playback.isStopped()).thenReturn(true);
        AtomicBoolean inputIsCurrent = new AtomicBoolean(true);
        when(playback.playsInput()).thenAnswer(call -> inputIsCurrent.get());
        doAnswer(call -> {
            inputIsCurrent.set(false);
            return null;
        }).when(playback).resetSongqueue(0);

        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));

        verify(playback).resetSongqueue(0);
        verify(playback, never()).play(anyInt(), nullable(Double.class));
    }

    @Test
    void aPlayerWithoutInputsDoesNotPlayAnInputEntryAtPowerOn() {
        // Perl: only Boom::power and Transporter::power do it
        power(false);
        playlistOf(1, 0);
        when(playback.isStopped()).thenReturn(true);
        when(playback.playsInput()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));

        verify(playback, never()).play(anyInt(), nullable(Double.class));
    }

    @Test
    void powerOnWithoutAnEntryDoesNotPlay() {
        power(false);
        settings = settings.withPlayback(settings.playback().withPlayingAtPowerOff(true));
        when(playback.isStopped()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));

        verify(playback, never()).play(anyInt(), nullable(Double.class));
    }

    @Test
    void powerToTheSameStateDoesNothing() {
        control.execute(PLAYER, new PlayerCommand.SetPower(true, false));
        assertThat(events).isEmpty();
    }

    @Test
    void sleepFadesOutBeforeThePowerOff_andACancelBringsTheVolumeBack() {
        // Perl: _sleepStartFade — fade_volume(-$fadeDuration), the last 60 s at most, here 2 s - 1
        doNothing().when(fades).fade(any(), anyDouble(), any());
        control.execute(PLAYER, new PlayerCommand.Sleep(Duration.ofSeconds(2)));

        verify(fades, timeout(5000)).fade(player, -1.0, null);

        control.execute(PLAYER, new PlayerCommand.Sleep(Duration.ZERO));
        verify(fades).reset(player);
    }

    @Test
    void sleepSetsTheTimersAndZeroCancelsThem() {
        control.execute(PLAYER, new PlayerCommand.Sleep(Duration.ofSeconds(900)));

        assertThat(player.sleepMinutes()).isEqualTo(15.0);
        assertThat(player.sleepTime()).isGreaterThan(System.currentTimeMillis() / 1000.0 + 890);
        assertThat(events).contains(new PlayerEvent.SleepChanged(PLAYER, Duration.ofSeconds(900)));

        control.execute(PLAYER, new PlayerCommand.Sleep(Duration.ZERO));
        verify(fades, never()).reset(any());

        assertThat(player.sleepMinutes()).isZero();
        assertThat(player.sleepTime()).isZero();
        assertThat(events).contains(new PlayerEvent.SleepChanged(PLAYER, Duration.ZERO));
    }

    @Test
    void sleepAtTheEndOfTheSongSleepsWhatIsLeftOfIt_onlyWhilePlaying() {
        // Perl: Jive.pm endOfTrackSleepCommand — playingSongDuration - songTime
        when(playback.isPlaying()).thenReturn(false);
        control.execute(PLAYER, new PlayerCommand.SleepEndOfTrack());
        assertThat(player.sleepMinutes()).isZero();
        assertThat(events).isEmpty();

        when(playback.isPlaying()).thenReturn(true);
        when(playback.playingSongLeft()).thenReturn(150.5);
        control.execute(PLAYER, new PlayerCommand.SleepEndOfTrack());

        assertThat(player.sleepMinutes() * 60).isEqualTo(150.5);
        assertThat(events).contains(new PlayerEvent.SleepChanged(PLAYER, Duration.ofMillis(150500)));
        control.execute(PLAYER, new PlayerCommand.Sleep(Duration.ZERO));
    }

    @Test
    void aControllersCommandKeepsTheSeqNoAndUsesItsSequenceOnce() {
        List<VolumeSequence> seen = new ArrayList<>();
        // the gain frame takes the sequence while the command runs (DeviceSettings, on the settings change)
        events.clear();
        ApplicationEventPublisher taking = event -> {
            if (event instanceof PlayerEvent.VolumeChanged) seen.add(player.takeSequence());
        };
        PlayerControl control = new PlayerControl(mailboxes, savedPlaylistPosition, players, settingsService, taking,
                listeners, fades, savedPlaylists);
        volume(30, false);

        control.execute(PLAYER, new PlayerCommand.FromController(new PlayerCommand.SetVolume(40, false), 7, "radio", 3));
        control.execute(PLAYER, new PlayerCommand.SetVolume(45, false));

        assertThat(seen).containsExactly(new VolumeSequence(7, "radio", 3), new VolumeSequence(7, null, null));
        assertThat(player.sequenceNumber()).hasValue(7);
    }

    private void playlistOf(int count, int playing) {
        when(playback.count()).thenReturn(count);
        when(playback.playingSongIndex()).thenReturn(playing);
    }

    @Test
    void jumpPlusOneSkipsWhilePlaying() {
        playlistOf(5, 2);
        control.execute(PLAYER, new PlayerCommand.Jump(1, true, false));
        verify(playback).skip();
    }

    @Test
    void jumpWrapsAroundTheQueue() {
        playlistOf(5, 4);
        when(playback.isStopped()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Jump(2, true, false));

        verify(playback).jump(1);
        verify(playback).play(1, (Double) null);
    }

    @Test
    void jumpWithNoPlayOnlySelectsWhenStopped() {
        playlistOf(5, 0);
        when(playback.isStopped()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Jump(3, false, true));

        verify(playback).resetSongqueue(3);
        verify(playback, never()).play(anyInt(), nullable(Double.class));
    }

    @Test
    void jumpPowersOnWithoutResuming() {
        playlistOf(5, 0);
        power(false);

        control.execute(PLAYER, new PlayerCommand.Jump(2, false, false));

        assertThat(events).contains(new PlayerEvent.PowerChanged(PLAYER, true));
    }

    @Test
    void moveMarksTheSavedPlaylistModified() {
        playlistOf(5, 0);
        control.execute(PLAYER, new PlayerCommand.Move(0, 3));
        verify(playback).move(0, 3, 1);
        verify(playback).modified(true);
        verify(playback).refresh(null);
    }

    @Test
    void shuffleAndRepeatCycleWithoutAValue() {
        playlistOf(5, 0);
        when(playback.shuffle()).thenReturn(2);
        when(playback.repeat()).thenReturn(1);

        control.execute(PLAYER, new PlayerCommand.SetShuffle(null));
        control.execute(PLAYER, new PlayerCommand.SetRepeat(null));

        verify(playback).shuffle(0);
        verify(playback).reshuffle(false);
        verify(playback).repeat(2);
    }

    private static final List<QueueItem> ALBUM = List.of(
            new LibraryTrack(1, "file:///a.flac"), new LibraryTrack(2, "file:///b.flac"),
            new LibraryTrack(3, "file:///c.flac"));

    @Test
    void loadReplacesTheQueueAndPlaysTheStartEntry() {
        playlistOf(3, 0);

        control.execute(PLAYER, new PlayerCommand.Load(ALBUM, 2, null, false, Origin.LIBRARY));

        var order = inOrder(playback);
        order.verify(playback).stopAndClear();
        order.verify(playback).add(ALBUM, false);
        order.verify(playback).reshuffle(true);
        order.verify(playback).play(2, (Double) null);
        verify(playback).modified(false);
    }

    @Test
    void loadOfASavedPlaylistResumesWhereItWasLeft() {
        playlistOf(3, 0);
        Track saved = new Track();
        saved.setContent_type("m3u");
        when(savedPlaylistPosition.read(saved)).thenReturn(1);

        control.execute(PLAYER, new PlayerCommand.Load(ALBUM, null, saved, false, Origin.LIBRARY));

        verify(playback).loaded(saved);
        verify(playback).jump(1);
        verify(playback).play(1, (Double) null);
    }

    @Test
    void loadWithShufflePlaysTheStartEntryFirst() {
        // bug 14662: the entry 0 is at position 2 of the shuffled order
        playlistOf(3, 0);
        PlayQueue queue = mock(PlayQueue.class);
        when(playback.queue()).thenReturn(queue);
        when(playback.shuffle()).thenReturn(1);
        when(queue.shuffleList()).thenReturn(List.of(1, 2, 0));

        control.execute(PLAYER, new PlayerCommand.Load(ALBUM, 0, null, false, Origin.LIBRARY));

        var order = inOrder(playback);
        order.verify(playback).play(2, (Double) null);
        order.verify(playback).reshuffle(false);
    }

    @Test
    void loadOfAnItemStartsAtAPositionInPlayingOrder() {
        playlistOf(3, 0);
        when(playback.shuffle()).thenReturn(1);

        control.execute(PLAYER, new PlayerCommand.Load(ALBUM, 2, null, false, Origin.ITEM));

        verify(playback).play(2, (Double) null);
        verify(playback, never()).queue();
        verify(playback, never()).reshuffle(false);
    }

    @Test
    void loadOfTheSongThatPlaysAloneContinuesIt() {
        // bug 14760
        playlistOf(1, 0);
        RemoteEntry station = RemoteEntry.of("http://example.com/stream.mp3");
        Song playing = mock(Song.class);
        when(playing.getItem()).thenReturn(station);
        when(playback.playingSong()).thenReturn(playing);
        when(playback.isPaused()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Load(List.of(station), 0, null, false, Origin.ITEM));

        verify(playback).resume(null);
        verify(playback, never()).stopAndClear();
    }

    @Test
    void anAlarmThatLoadsTheStoppedStationAgainFadesIn() {
        // bug 14760 with $fadeIn: the alarm's station is the one song of the queue, stopped by the alarm before —
        // also when SetPower(true, false) already started resuming it (TRACKWAIT/BUFFERING: neither paused nor stopped,
        // Perl: !$client->isPlaying(1))
        playlistOf(1, 0);
        RemoteEntry station = RemoteEntry.of("http://example.com/stream.mp3");
        Song playing = mock(Song.class);
        when(playing.getItem()).thenReturn(station);
        when(playback.playingSong()).thenReturn(playing);
        when(playback.isStopped()).thenReturn(false);
        when(playback.isPlaying()).thenReturn(false);

        control.execute(PLAYER, new PlayerCommand.Load(List.of(station), 0, null, false, Origin.ITEM, 20.0));

        verify(playback).play(0, 20.0);
        verify(playback, never()).stopAndClear();
    }

    @Test
    void addOfTheLibraryKeepsThePlayingSongFirst() {
        playlistOf(3, 0);
        when(playback.isStopped()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Add(ALBUM, Origin.LIBRARY));

        verify(playback).add(ALBUM, false);
        verify(playback).reshuffle(false);
        verify(playback).modified(true);
        verify(playback, never()).loaded(any());
    }

    @Test
    void addOfAnItemKeepsThePlayingSongOnlyWhilePlayingAndForgetsTheSavedPlaylist() {
        playlistOf(3, 0);
        when(playback.isStopped()).thenReturn(true);
        when(playback.modified()).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Add(ALBUM, Origin.ITEM));

        verify(playback).reshuffle(true);
        verify(playback).loaded(null);
        verify(playback).refresh(null);
    }

    @Test
    void insertAddsBehindThePlayingSong() {
        playlistOf(3, 0);

        control.execute(PLAYER, new PlayerCommand.Insert(ALBUM, Origin.LIBRARY));

        verify(playback).add(ALBUM, true);
        verify(playback).modified(true);
        verify(playback, never()).reshuffle(anyBoolean());
    }

    @Test
    void removeTakesOutEveryEntryOfTheItems() {
        playlistOf(3, 0);

        control.execute(PLAYER, new PlayerCommand.Remove(ALBUM.subList(0, 1)));

        verify(playback).removeAll(ALBUM.subList(0, 1));
        verify(playback).modified(true);
    }

    @Test
    void restoringTheQueueSelectsItsPositionWithoutPlaying() {
        // Perl: playlist resume tempplaylist_<mac> noplay:1 at the end of the alarm sound's preview
        Playback.Snapshot snapshot = new Playback.Snapshot(List.of(RemoteEntry.of("http://a/1"),
                RemoteEntry.of("http://a/2")), List.of(0, 1), 1, null, false);
        when(playback.count()).thenReturn(2);
        when(playback.isStopped()).thenReturn(true);

        assertThat(control.execute(PLAYER, new PlayerCommand.RestoreQueue(snapshot))).isTrue();

        InOrder order = inOrder(playback);
        order.verify(playback).stopAndClear();
        order.verify(playback).restore(snapshot);
        order.verify(playback).resetSongqueue(1);
        verify(playback, never()).play(any(), any(Double.class));
    }

    // =================================================================================================================
    // the loaded playlist of playlist save and playlists rename
    // =================================================================================================================

    private static Track savedPlaylist(long id, String title) {
        Track playlist = new Track();
        playlist.setId(id);
        playlist.setTitle(title);
        playlist.setContent_type("ssp");
        return playlist;
    }

    private static Track track(long id) {
        Track track = new Track();
        track.setId(id);
        return track;
    }

    /** Perl: playlistSaveCommand — currentPlaylist, currentPlaylistUpdateTime, currentPlaylistModified(0) */
    @Test
    void aSavedQueueIsTheLoadedPlaylist() {
        Track saved = savedPlaylist(7, "Mix");

        assertThat(control.execute(PLAYER, new PlayerCommand.MarkSaved(saved, false))).isTrue();

        InOrder order = inOrder(playback);
        order.verify(playback).loaded(saved);
        order.verify(playback).touch();
        order.verify(playback).modified(false);
        assertThat(events).contains(new PlayerEvent.PlaylistSaved(PLAYER, 7));
        verify(listener).executed(eq(player), any(PlayerCommand.MarkSaved.class), eq(Optional.empty()));
    }

    /** Perl: playlistSaveCommand — $playlistObj->title ne $client->string('UNTITLED'); the status is pushed anyway */
    @Test
    void anUntitledSavedQueueIsNotTheLoadedPlaylist() {
        Track untitled = savedPlaylist(7, "Untitled");
        when(savedPlaylists.untitled(untitled)).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.MarkSaved(untitled, false));

        verify(playback, never()).loaded(any());
        verify(playback, never()).touch();
        assertThat(events).contains(new PlayerEvent.PlaylistSaved(PLAYER, 7));
    }

    /** Perl: playlistsRenameCommand — "check whether we're saving the current player's track queue as a playlist" */
    @Test
    void aRenamedPlaylistWithTheTracksOfTheQueueBecomesTheLoadedOne() {
        Track renamed = savedPlaylist(7, "New");
        when(savedPlaylists.tracks(renamed)).thenReturn(List.of(track(1), track(2)));
        when(playback.tracks()).thenReturn(List.of(track(1), track(2)));

        control.execute(PLAYER, new PlayerCommand.MarkSaved(renamed, true));

        verify(playback).loaded(renamed);
        verify(playback).modified(false);
        assertThat(events).contains(new PlayerEvent.PlaylistSaved(PLAYER, 7));
    }

    @Test
    void aRenamedPlaylistWithOtherTracksOrAQueueWithAPlaylistChangesNothing() {
        Track renamed = savedPlaylist(7, "New");
        when(savedPlaylists.tracks(renamed)).thenReturn(List.of(track(1), track(2)));
        when(playback.tracks()).thenReturn(List.of(track(2), track(1)));

        control.execute(PLAYER, new PlayerCommand.MarkSaved(renamed, true));

        when(playback.tracks()).thenReturn(List.of(track(1), track(2)));
        when(playback.loaded()).thenReturn(savedPlaylist(3, "Other"));
        control.execute(PLAYER, new PlayerCommand.MarkSaved(renamed, true));

        verify(playback, never()).loaded(any());
        assertThat(events).noneMatch(e -> e instanceof PlayerEvent.PlaylistSaved);
        verify(listener, never()).executed(any(), any(), any());
    }

    /**
     * Perl: playlistZapCommand — the entry leaves the queue by a playlist delete of its own (the listeners hear of both)
     * and is appended to the saved playlist with the playing entry as #CURTRACK
     */
    @Test
    void zapDeletesTheEntryAndAppendsItToTheSavedPlaylist() {
        PlayerCommand zap = new PlayerCommand.Zap(1, "Zapped Songs");
        when(playback.count()).thenReturn(3);
        when(playback.item(1)).thenReturn(new LibraryTrack(5, "file:///music/b.flac"));
        when(playback.playingSongIndex()).thenReturn(0);

        assertThat(control.execute(PLAYER, zap)).isTrue();

        InOrder order = inOrder(listener, playback, savedPlaylists);
        order.verify(listener).starting(player, zap, Optional.empty(), false);
        order.verify(playback).remove(1, 0);
        order.verify(listener).executed(player, new PlayerCommand.Delete(1), Optional.empty());
        order.verify(savedPlaylists).append("Zapped Songs", "file:///music/b.flac", 0);
        order.verify(listener).executed(player, zap, Optional.empty());
    }

    /** Perl: $zapindex = defined $index ? $index : playingSongIndex; an empty queue has nothing to zap */
    @Test
    void zapWithoutIndexTakesThePlayingEntryAndAnEmptyQueueGivesNothing() {
        when(playback.count()).thenReturn(2);
        when(playback.item(1)).thenReturn(RemoteEntry.of("http://radio.example/stream"));
        when(playback.playingSongIndex()).thenReturn(1);

        control.execute(PLAYER, new PlayerCommand.Zap(null, "Zapped Songs"));

        verify(playback).remove(1, 0);
        verify(savedPlaylists).append("Zapped Songs", "http://radio.example/stream", 1);

        when(playback.count()).thenReturn(0);
        control.execute(PLAYER, new PlayerCommand.Zap(0, "Zapped Songs"));

        verify(playback).remove(anyInt(), anyInt());
        verify(savedPlaylists).append(any(), any(), anyInt());
    }

    @Test
    void theLoadedPlaylistIsSetInThePlayersMailbox() {
        List<Boolean> inMailbox = new ArrayList<>();
        doAnswer(call -> inMailbox.add(mailboxes.of(PLAYER).isCurrent())).when(playback).loaded(any());

        control.execute(PLAYER, new PlayerCommand.MarkSaved(savedPlaylist(7, "Mix"), false));

        assertThat(inMailbox).containsExactly(true);
    }

    @Test
    void jumpAndSeekDelegateToAnExternalProtocolHandler() {
        ProtocolHandler handler = mock(ProtocolHandler.class);
        String url = "external://00:04:20:cc:cc:cc";
        Song playing = mock(Song.class);
        when(playing.getHandler()).thenReturn(handler);
        when(playing.getItem()).thenReturn(RemoteEntry.of(url));
        when(playback.playingSong()).thenReturn(playing);
        playlistOf(1, 0);
        when(playback.isStopped()).thenReturn(false);
        when(handler.handleSkip(PLAYER, url, 1)).thenReturn(true);
        when(handler.handleSkip(PLAYER, url, -1)).thenReturn(true);
        when(handler.handleSeek(PLAYER, url, 45.0, false)).thenReturn(true);

        control.execute(PLAYER, new PlayerCommand.Jump(1, true, false));
        control.execute(PLAYER, new PlayerCommand.Jump(-1, true, false));
        control.execute(PLAYER, new PlayerCommand.Seek(45.0, false));

        verify(handler).handleSkip(PLAYER, url, 1);
        verify(handler).handleSkip(PLAYER, url, -1);
        verify(handler).handleSeek(PLAYER, url, 45.0, false);
        verify(playback, never()).skip();
        verify(playback, never()).jumpToTime(anyDouble());
        verify(playback, never()).jumpToTime(anyDouble(), anyBoolean());
        assertThat(statuses()).containsExactly(
                new PlayerEvent.StatusShown(PLAYER, true, PlayerEvent.StatusShown.IconStyle.FWD, true),
                new PlayerEvent.StatusShown(PLAYER, true, PlayerEvent.StatusShown.IconStyle.REW, true));
    }

    @Test
    void notifyStreamTitleRunsInThePlayersMailbox() {
        List<Boolean> inMailbox = new ArrayList<>();
        when(playback.notifyStreamTitle("external://p1", "Track B")).thenAnswer(call -> {
            inMailbox.add(mailboxes.of(PLAYER).isCurrent());
            return true;
        });

        assertThat(control.notifyStreamTitle(PLAYER, "external://p1", "Track B")).isTrue();
        assertThat(inMailbox).containsExactly(true);
    }
}
