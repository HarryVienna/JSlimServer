package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Buffering.Stage;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The feedback while a stream buffers or rebuffers (Perl: Player::buffering, rebuffer, _buffering): the percent of the
 * decode and the output buffer, the resume of a rebuffering, the restart after 30 s.
 */
class BufferingTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");
    private static final DeviceProfile SB3 = DeviceProfiles.of(4, 137, ID, "");
    private static final int THRESHOLD = 100_000;
    private static final int OUTPUT = 5 * 44_100 * 2 * 4;

    @SuppressWarnings("unchecked")
    private final PlaybackEngine<Song> engine = mock(PlaybackEngine.class);
    /** catches the timers of the buffering */
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    /** runs the steps of the player as they run when it plays: in its mailbox */
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final List<Runnable> timers = new ArrayList<>();
    private final List<PlayerEvent> events = new ArrayList<>();
    private final double[] now = {1000};
    private StreamDevice device;
    private Buffering buffering;

    @BeforeEach
    void setUp() {
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        Player player = new Players().connect(ID, TestDevice.silent(), SB3, "137");
        device = new StreamDevice(player, () -> PlayerSettings.defaults(SB3), () -> 3, mock(DeviceSettings.class),
                mock(VolumeFades.class), 9000, mailbox,
                events::add, () -> now[0]);
        Playback playback = mock(Playback.class);
        when(playback.engine()).thenReturn(engine);
        inMailbox(() -> player.playback(playback));
        buffering = new Buffering(ID,device, () -> engine, () -> true, mailbox, events::add, () -> now[0]);
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    private void inMailbox(Runnable step) {
        mailboxes.of(ID).run(step);
    }

    /** A STAT with the decode buffer and the output buffer */
    private void stat(int fullness, int outputFullness) {
        inMailbox(() -> device.stat(new ClientFrame.Stat("STMt", 0, 0, 0, 1_000_000, fullness, 0, 0, 0, 0,
                outputFullness, 0, 0, 0, 0, 0, ClientFrame.Stat.WITH_ELAPSED_MILLISECONDS)));
    }

    /** the next timer of the buffering */
    private void tick() {
        inMailbox(timers.removeFirst());
    }

    private List<Stage> stages() {
        return events.stream().map(e -> ((PlayerEvent.Buffering) e).stage()).toList();
    }

    private PlayerEvent.Buffering last() {
        return (PlayerEvent.Buffering) events.getLast();
    }

    /** Perl: the rebuffering resumes the playback when the buffer is full (bufferReady, playerBufferReady) */
    @Test
    void aRebufferingResumesWhenTheBufferIsFull() {
        when(engine.buffering()).thenReturn(2);
        inMailbox(() -> buffering.start(THRESHOLD, OUTPUT, "Song"));
        stat(50_000, 0);
        tick();
        assertThat(last().stage()).isEqualTo(Stage.REBUFFERING);
        assertThat(last().percent()).isEqualTo(50);
        assertThat(last().title()).isEqualTo("Song");
        verify(engine, never()).playerBufferReady();
        assertThat(timers).hasSize(1);                                  // again in 0.3 s

        stat(THRESHOLD, 0);
        tick();
        verify(engine).playerBufferReady();
        assertThat(device.isBufferReady()).isTrue();
        assertThat(stages()).containsExactly(Stage.REBUFFERING, Stage.REBUFFERING, Stage.DONE);
        assertThat(events.get(1)).extracting("percent").isEqualTo(99);
        assertThat(timers).isEmpty();
    }

    /** Perl: Bug 6712, give up after 30s — restart at the place */
    @Test
    void aRebufferingGivesUpAfter30sAndRestarts() {
        when(engine.buffering()).thenReturn(2);
        when(engine.playingSongElapsed()).thenReturn(23.9);
        inMailbox(() -> buffering.start(THRESHOLD, OUTPUT, "Song"));
        now[0] += 31;
        tick();
        assertThat(stages()).containsExactly(Stage.FAILED);
        verify(engine).jumpToTime(23.9, false, true);
    }

    /** Perl: 0 % of a first buffering is "Connecting for" */
    @Test
    void aFirstBufferingAtZeroIsConnecting() {
        when(engine.buffering()).thenReturn(1);
        inMailbox(() -> buffering.start(THRESHOLD, OUTPUT, "Radio"));
        stat(0, 0);
        tick();
        assertThat(last().stage()).isEqualTo(Stage.CONNECTING);
    }

    /** Perl: the output buffer counts too; a full first buffering does not resume (the player starts itself) */
    @Test
    void theOutputBufferCounts() {
        when(engine.buffering()).thenReturn(1);
        inMailbox(() -> buffering.start(THRESHOLD, OUTPUT, "Radio"));
        stat(THRESHOLD / 2, OUTPUT * 6 / 10);
        tick();
        assertThat(stages()).containsExactly(Stage.BUFFERING, Stage.DONE);
        verify(engine, never()).playerBufferReady();
    }

    /** Perl: if the track has started, stop displaying buffering status */
    @Test
    void itEndsWhenTheTrackHasStarted() {
        when(engine.buffering()).thenReturn(0);
        inMailbox(() -> buffering.start(THRESHOLD, OUTPUT, "Radio"));
        tick();
        assertThat(stages()).containsExactly(Stage.DONE);
    }

    /** Perl: STAT fullness is the decode buffer, output_buffer_fullness the output buffer */
    @Test
    void theStatGivesBothBuffers() {
        stat(1234, 5678);
        assertThat(device.bufferFullness()).isEqualTo(1234);
        assertThat(device.outputBufferFullness()).isEqualTo(5678);
    }
}
