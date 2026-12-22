package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.TestDevice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * The server side volume fade (Perl: Player::fade_volume, _fadeVolumeUpdate): start, end, what stops it. The volume
 * by the time is {@link VolumeFadeTest}; here a fade that should end is short and its timer runs after it.
 */
class VolumeFadesTest {

    private static final PlayerId PLAYER = PlayerId.of("00:04:20:cc:cc:01");
    /** A fade the tests let end: shorter than {@link #afterTheFade} waits */
    private static final double SHORT = 0.05;

    private final Players players = new Players();
    /** The player's mailbox runs at once; its timers are kept in {@link #pending} */
    private final PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    private final PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
    private final DeviceVolume device = mock(DeviceVolume.class);
    private final List<Runnable> pending = new ArrayList<>();
    private final VolumeFades fades = new VolumeFades(players, mailboxes, settingsService, device);

    private PlayerSettings settings = PlayerSettings.defaults(DeviceProfile.CLIENT);
    private Player player;
    /** The volume the device got at each send */
    private final List<Double> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(mailboxes.of(PLAYER)).thenReturn(mailbox);
        doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(mailbox).run(any());
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            Runnable task = call.getArgument(0);
            pending.add(task);
            return new Timer(task);
        });
        player = players.connect(PLAYER, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        volume(40, false);
        when(settingsService.get(PlayerSettings.AREA, PLAYER)).thenAnswer(call -> settings);
        doAnswer(call -> sent.add(player.tempVolume().orElse((double) settings.audio().volume())))
                .when(device).sendVolume(any(PlayerId.class));
    }

    private void volume(int volume, boolean muted) {
        settings = settings.withAudio(settings.audio().withVolume(volume))
                .withPlayback(settings.playback().withMuted(muted));
    }

    /** Waits until a short fade is over and runs its timer (none if it was over at its first step already) */
    private void afterTheFade() throws InterruptedException {
        Thread.sleep(100);
        assertThat(pending).hasSizeLessThanOrEqualTo(1);
        if (!pending.isEmpty()) pending.removeFirst().run();
    }

    @Test
    void fadesUpFromSilence() {
        AtomicInteger done = new AtomicInteger();
        fades.fade(player, 20, done::incrementAndGet);

        // the first step at the time it runs: a few ms after the start, 2 per second
        assertThat(sent).singleElement().satisfies(volume -> assertThat(volume).isCloseTo(0.0, within(0.5)));
        assertThat(pending).hasSize(1);
        assertThat(done).hasValue(0);
    }

    @Test
    void aFadeUpEndsAtTheStoredVolume() throws InterruptedException {
        AtomicInteger done = new AtomicInteger();
        fades.fade(player, SHORT, done::incrementAndGet);

        afterTheFade();
        assertThat(player.tempVolume()).isEmpty();
        assertThat(sent.getLast()).isEqualTo(40.0);
        assertThat(pending).isEmpty();
        assertThat(done).hasValue(1);
    }

    @Test
    void fadesDownFromTheStoredVolume() {
        fades.fade(player, -20, null);
        assertThat(sent).singleElement().satisfies(volume -> assertThat(volume).isCloseTo(40.0, within(0.5)));
    }

    @Test
    void aFadeDownEndsInSilenceAndKeepsIt() throws InterruptedException {
        AtomicInteger done = new AtomicInteger();
        fades.fade(player, -SHORT, done::incrementAndGet);

        afterTheFade();
        assertThat(player.tempVolume()).hasValue(0.0);
        assertThat(done).hasValue(1);
    }

    @Test
    void aFadeDownWhileFadingUpStartsWhereTheVolumeIs() {
        fades.fade(player, 4, null);
        player.tempVolume(10.0);   // where the fade up is
        fades.fade(player, -1, null);

        assertThat(sent.getLast()).isCloseTo(10.0, within(0.5));
        assertThat(pending).hasSize(1);   // the timer of the replaced fade is cancelled
    }

    @Test
    void aChangeOfTheStoredVolumeStopsTheFadeAndCallsBack() {
        AtomicInteger done = new AtomicInteger();
        fades.fade(player, 20, done::incrementAndGet);
        PlayerSettings before = settings;
        volume(55, false);

        fades.onSettings(new SettingsChanged.PerPlayer<>(PLAYER, PlayerSettings.AREA, before, settings));

        assertThat(player.tempVolume()).isEmpty();
        assertThat(done).hasValue(1);
        assertThat(pending).isEmpty();
        assertThat(sent).hasSize(1);
    }

    @Test
    void anotherSettingDoesNotStopTheFade() {
        fades.fade(player, 20, null);
        PlayerSettings before = settings;
        settings = settings.withName("Kitchen");

        fades.onSettings(new SettingsChanged.PerPlayer<>(PLAYER, PlayerSettings.AREA, before, settings));

        assertThat(player.tempVolume()).hasValueSatisfying(volume -> assertThat(volume).isCloseTo(0.0, within(0.5)));
        assertThat(pending).hasSize(1);
    }

    @Test
    void aMutedPlayerStaysSilent() {
        volume(-40, true);
        AtomicInteger done = new AtomicInteger();
        fades.fade(player, 20, done::incrementAndGet);

        assertThat(pending).isEmpty();
        assertThat(sent).containsExactly(0.0);   // silent: the gain of the muted volume is 0 as well
        assertThat(done).hasValue(1);
    }

    @Test
    void silenceAndReset() {
        fades.silence(player);
        assertThat(sent).containsExactly(0.0);

        fades.reset(player);
        assertThat(player.tempVolume()).isEmpty();
        assertThat(sent).containsExactly(0.0, 40.0);
    }

    @Test
    void restoringTheStoredVolumeEndsAFadeWithoutCallbackAndAlwaysSends() throws InterruptedException {
        // Perl: Boom::setLineIn — the stored volume, also when nothing temporary is left to reset
        fades.restoreStoredVolume(player);
        assertThat(sent).containsExactly(40.0);

        // after a pause: the fade down kept the silence (tempVolume 0)
        fades.fade(player, -SHORT, null);
        afterTheFade();
        assertThat(player.tempVolume()).hasValue(0.0);
        fades.restoreStoredVolume(player);
        assertThat(player.tempVolume()).isEmpty();
        assertThat(sent.getLast()).isEqualTo(40.0);

        // during a fade: it ends, its callback is not called
        AtomicInteger done = new AtomicInteger();
        fades.fade(player, -2, done::incrementAndGet);
        fades.restoreStoredVolume(player);
        assertThat(pending).isEmpty();
        assertThat(done).hasValue(0);
        assertThat(player.tempVolume()).isEmpty();
        assertThat(sent.getLast()).isEqualTo(40.0);
    }

    @Test
    void aNewConnectionForgetsTheFade() {
        fades.fade(player, 20, null);
        players.connect(PLAYER, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        assertThat(player.tempVolume()).isEmpty();
        assertThat(pending).isEmpty();
        assertThat(sent).hasSize(1);
    }

    @Test
    void unmutingFadesUpToTheAbsoluteVolumeWhileItIsStillNegative() throws InterruptedException {
        // Perl: mixerCommand muting 0 — mute pref 0 at once, the volume negative until the fade's callback
        volume(-40, false);
        fades.fade(player, SHORT, null);
        afterTheFade();
        assertThat(player.tempVolume()).hasValue(40.0);   // not the stored -40: no gain 0 before the callback
    }

    @Test
    void aMutedPlayerDoesNotFadeDownAudibly() {
        volume(-40, true);
        fades.fade(player, -60, null);
        assertThat(sent).containsExactly(0.0);
        assertThat(pending).isEmpty();
    }

    @Test
    void aRadioDoesShortFadesItself() {
        // Perl: SqueezePlay::fade_volume — "SP does local audio control for mute/pause/unpause"
        DeviceProfile baby = new DeviceProfile("baby", "baby", "Squeezebox Radio",
                DeviceProfile.CLIENT.formats(), DeviceProfile.CLIENT.maxSampleRate(),
                DeviceProfile.CLIENT.maxSampleSize(),
                Set.of(DeviceProfile.Feature.LOCAL_AUDIO_CONTROL), DeviceProfile.CLIENT.mixer(),
                DeviceProfile.CLIENT.volumeCurve(),
                DeviceProfile.Display.NONE, DeviceProfile.CLIENT.home());
        players.connect(PLAYER, TestDevice.silent(), baby, "0");
        AtomicInteger done = new AtomicInteger();

        fades.fade(player, -0.3125, done::incrementAndGet);
        assertThat(sent).containsExactly(0.0);
        assertThat(done).hasValue(1);

        fades.fade(player, 20, null);   // a long fade (alarm, sleep) is done by the server
        assertThat(pending).hasSize(1);
    }

    /** A timer of the mailbox: cancelled, its task is no longer pending */
    private final class Timer extends CompletableFuture<Void> implements ScheduledFuture<Void> {

        private final Runnable task;

        Timer(Runnable task) {
            this.task = task;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            pending.remove(task);
            return super.cancel(mayInterruptIfRunning);
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return 0;
        }

        @Override
        public int compareTo(Delayed other) {
            return 0;
        }
    }
}
