package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Playback;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static net.haraldkreuzer.jslimserver.core.playback.PlayingState.*;
import static net.haraldkreuzer.jslimserver.core.playback.StreamingState.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The state machine against the sequences of Perl's Slim::Player::StreamingController: the player events arrive as
 * the STAT codes of a Squeezebox (STMs started, STMl buffer ready, STMd ready to stream, STMu stopped …).
 */
class PlaybackEngineTest {

    /** A song of the fake playlist. */
    static final class TestSong implements PlayableSong {
        int index;
        /** which entry of the playlist it plays, wherever that moves */
        final int entry;
        double duration = 180;
        boolean remote;
        boolean live;
        boolean seekable = true;
        SongStatus status = SongStatus.READY;
        SeekData seekData;
        double startOffset;
        RetryState retry;
        /** resolved for the next start: a remote song's source serves one start */
        boolean resolved;

        TestSong(int index, int entry) {
            this.index = index;
            this.entry = entry;
        }

        @Override public int getIndex() { return index; }
        @Override public SongStatus getStatus() { return status; }
        @Override public void setStatus(SongStatus status) { this.status = status; }
        @Override public double getDuration() { return duration; }
        @Override public boolean canSeek() { return seekable; }
        @Override public boolean isRemote() { return remote; }
        @Override public boolean isLive() { return live; }
        @Override public SeekData getSeekData() { return seekData; }
        @Override public void setSeekData(SeekData seekData) { this.seekData = seekData; }
        @Override public double getStartOffsetSeconds() { return startOffset; }
        @Override public void setStartOffsetSeconds(double seconds) { this.startOffset = seconds; }
        @Override public RetryState getRetry() { return retry; }
        @Override public void setRetry(RetryState retry) { this.retry = retry; }
        @Override public String toString() { return "song" + index; }
    }

    /**
     * The device, the songs and the port in one: records what the engine asks for; the playlist has {@link #count}
     * entries.
     */
    static final class FakeDriver implements PlayerDevice<TestSong>, SongSource<TestSong>, PlaybackDriver {
        int count = 3;
        /** the entries in playing order after a change of the playlist; empty: 0, 1, 2 … */
        List<Integer> order = List.of();
        /** the playlist is in this order when it starts over; null: as it was */
        List<Integer> nextRound;
        int repeat;
        boolean readyToStream = true;
        boolean bufferReady = true;
        boolean failOpen;
        boolean failResolve;
        boolean remoteSongs;
        Double elapsed = 0.0;
        final List<String> calls = new ArrayList<>();
        final List<TestSong> streamed = new ArrayList<>();
        final List<Runnable> timers = new ArrayList<>();
        /** What the volume of the device was asked for: silence, stored, fade &lt;seconds&gt; */
        final List<String> volume = new ArrayList<>();
        double fadeInDuration;
        /** the fades do not end by themselves: their callbacks wait here */
        boolean holdFades;
        final List<Runnable> heldFades = new ArrayList<>();

        @Override public int count() { return count; }
        @Override public DeviceProfile profile() { return DeviceProfile.CLIENT; }
        @Override public int bufferFullness() { return 0; }
        @Override public int outputBufferFullness() { return 0; }
        @Override public int defaultMaxBitrate() { return 0; }
        @Override public int repeat() { return repeat; }

        @Override
        public boolean playlistWrapped() {
            calls.add("wrapped");
            if (nextRound == null) return false;
            changeOrder.accept(nextRound);
            return true;
        }

        /** Set by the test: the playlist gets a new order, the engine's songs their new positions */
        Consumer<List<Integer>> changeOrder;

        int entryAt(int index) {
            return order.isEmpty() ? index : order.get(index);
        }

        @Override
        public boolean isEntry(TestSong song, int index) {
            return index < count && song.entry == entryAt(index);
        }

        @Override
        public TestSong newSong(int index, SeekData seek) {
            if (index >= count) return null;
            TestSong song = new TestSong(index, entryAt(index));
            song.seekData = seek;
            if (remoteSongs) {
                song.remote = true;
                song.live = true;
                song.duration = 0;
            }
            return song;
        }

        @Override
        public void resolve(TestSong song, Runnable onReady, Consumer<String> onError) {
            calls.add("resolve " + song.index);
            if (failResolve) {
                onError.accept("PROBLEM_CONNECTING");
                return;
            }
            song.resolved = true;
            onReady.run();
        }

        @Override
        public boolean needsResolving(TestSong song) {
            return song.remote && !song.resolved;
        }

        @Override
        public OpenResult open(TestSong song, SeekData seek) {
            song.resolved = false;
            return failOpen ? OpenResult.failed("PROBLEM_OPENING") : OpenResult.opened("http://server/stream.mp3");
        }

        @Override public void close() { }

        @Override
        public boolean stream(StreamRequest<TestSong> request) {
            calls.add("stream " + request.song().index + (request.seek() != null ? " at " + request.seek().timeOffset() : ""));
            streamed.add(request.song());
            readyToStream = false;   // STMc: the player is busy with the new stream
            bufferReady = false;
            return true;
        }

        @Override public void stop() { calls.add("stop"); }
        @Override public void flush() { calls.add("flush"); readyToStream = true; }
        @Override public void pause() { calls.add("pause"); }
        @Override public void resume() { calls.add("resume"); }
        @Override public void rebuffer() { calls.add("rebuffer"); }
        @Override public boolean isReadyToStream(TestSong song, TestSong playingSong) { return readyToStream; }
        @Override public boolean isBufferReady() { return bufferReady; }
        @Override public boolean reportsTrackStart() { return true; }
        @Override public Double songElapsedSeconds() { return elapsed; }
        @Override public double bufferUsage() { return 0.5; }
        @Override public void schedule(Runnable task, Duration delay) { timers.add(task); }
        @Override public double fadeInDuration() { return fadeInDuration; }
        @Override public void silence() { volume.add("silence"); }
        @Override public void resetVolume() { volume.add("stored"); }
        @Override
        public void fadeVolume(double seconds, Runnable done) {
            volume.add("fade " + seconds);
            if (done != null) {
                if (holdFades) heldFades.add(done);
                else done.run();
            }
        }
    }

    private static final PlayerId PLAYER = PlayerId.of("00:04:20:00:00:01");

    private FakeDriver driver;
    private final List<PlayerEvent> events = new ArrayList<>();
    private PlaybackEngine<TestSong> engine;

    @BeforeEach
    void setUp() {
        driver = new FakeDriver();
        engine = new PlaybackEngine<>(PLAYER, driver, driver, driver, this::published);
        driver.changeOrder = this::renumber;
    }

    /** The events, and in the driver's calls in order with what the device was asked */
    private void published(PlayerEvent event) {
        switch (event) {
            case PlayerEvent.NewSong n -> driver.calls.add("newsong " + n.index());
            case PlayerEvent.PlaybackStateChanged c when c.state() == Playback.STOPPED -> driver.calls.add("stopped");
            case PlayerEvent.PlaybackStateChanged c -> driver.calls.add("paused " + (c.state() == Playback.PAUSED));
            case PlayerEvent.Message m -> driver.calls.add("message " + m.message() + (m.error() != null ? " " + m.error() : ""));
            default -> { }
        }
        if (!(event instanceof PlayerEvent.Message)) events.add(event);
    }

    private void assertState(PlayingState playing, StreamingState streaming) {
        assertThat(engine.playingState()).isEqualTo(playing);
        assertThat(engine.streamingState()).isEqualTo(streaming);
    }

    /** play index → STMl (buffer ready) → playing */
    private void playUntilPlaying(int index) {
        engine.play(index, null);
        driver.bufferReady = true;
        engine.playerBufferReady();
        driver.readyToStream = false;
    }

    /** The playlist has these entries now; the songs of the engine get their new positions, a removed one keeps its */
    private void renumber(List<Integer> entries) {
        driver.order = entries;
        driver.count = entries.size();
        for (TestSong song : engine.songqueue()) {
            if (entries.contains(song.entry)) song.index = entries.indexOf(song.entry);
        }
    }

    private void change(Integer... entries) {
        renumber(List.of(entries));
        driver.calls.clear();
        engine.playQueueChanged();
    }

    /** Song index plays, the one after it is streamed already (gapless) */
    private void playWithNextStreaming(int index) {
        playUntilPlaying(index);
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();
        assertThat(engine.songqueue()).hasSize(2);
    }

    /** The player plays the next song and it is this entry */
    private void assertPlaysNext(int entry) {
        engine.playerTrackStarted();
        assertThat(engine.songqueue()).extracting(s -> s.entry).containsExactly(entry);
        assertThat(engine.playingSong().index).isEqualTo(driver.order.indexOf(entry));
        assertThat(engine.playingSong().status).isEqualTo(SongStatus.PLAYING);
    }

    @Test
    void theStreamedNextSongIsRemoved_theOneAfterItPlays() {
        driver.count = 4;
        playWithNextStreaming(0);

        change(0, 2, 3);

        assertThat(driver.calls).containsExactly("flush", "resolve 1", "stream 1");
        assertState(PLAYING, STREAMING);
        assertPlaysNext(2);
    }

    @Test
    void anotherEntryIsMovedBehindThePlayingOne_itPlaysNext() {
        driver.count = 4;
        playWithNextStreaming(0);

        change(0, 3, 1, 2);

        assertThat(driver.calls).contains("flush");
        assertPlaysNext(3);
    }

    @Test
    void theStreamedNextSongIsMovedAway_itsFollowerPlaysNext() {
        playWithNextStreaming(0);
        change(0, 2, 1);
        assertPlaysNext(2);
    }

    @Test
    void theStreamedNextSongStaysWhenItStillFollows() {
        driver.count = 5;
        playWithNextStreaming(2);

        change(2, 3, 0, 4);   // played ones removed, the order after the next one changed

        assertThat(driver.calls).isEmpty();
        assertPlaysNext(3);
    }

    @Test
    void thePausedPlayerGetsTheNewNextSongToo() {
        playWithNextStreaming(0);
        engine.pause();

        change(0, 2);

        assertThat(driver.calls).containsExactly("flush", "resolve 1", "stream 1");
        assertState(PAUSED, STREAMING);
    }

    @Test
    void theLastEntryIsRemovedWhileItIsStreamed_thePlaybackEndsWithThePlayingSong() {
        driver.count = 2;
        playWithNextStreaming(0);

        change(0);
        assertThat(driver.calls).containsExactly("flush");
        assertState(PLAYING, IDLE);

        engine.playerStopped();
        assertState(STOPPED, IDLE);
    }

    @Test
    void anEntryAddedWhileTheLastOneRunsOutPlaysNext() {
        driver.count = 1;
        playUntilPlaying(0);
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();
        assertState(PLAYING, IDLE);

        change(0, 1);

        assertThat(driver.calls).containsExactly("resolve 1", "stream 1");
        assertPlaysNext(1);
    }

    @Test
    void aNextSongThatOnlyWaitsIsReplacedWithoutAFlush() {
        // the player still decodes the playing song: a flush would hit that one
        playUntilPlaying(0);
        engine.playerReadyToStream();
        assertState(PLAYING, TRACKWAIT);

        change(0, 2);

        assertThat(driver.calls).containsExactly("resolve 1");
        assertState(PLAYING, TRACKWAIT);
        assertThat(engine.streamingSong().entry).isEqualTo(2);
    }

    @Test
    void aChangeWhileTheSongBuffersOrNothingPlaysDoesNothing() {
        change(1, 0, 2);
        engine.play(0, null);
        change(0, 1, 2);

        assertThat(driver.calls).isEmpty();
        assertState(BUFFERING, STREAMING);
    }

    @Test
    void thePlaylistStartsOver_anEntryAddedBehindTheLastPlaysFirst() {
        driver.repeat = 2;
        playWithNextStreaming(2);
        assertThat(engine.streamingSong().entry).isZero();

        change(0, 1, 2, 3);

        assertThat(driver.calls).contains("flush");
        assertPlaysNext(3);
    }

    @Test
    void thePlaylistStartsOverInANewOrder_theFirstEntryStaysNext() {
        driver.repeat = 2;
        driver.nextRound = List.of(1, 2, 0);
        playWithNextStreaming(2);
        assertThat(engine.streamingSong().entry).isEqualTo(1);

        change(1, 2, 0, 3);   // an entry more: the first one is still next, though the playing one is at 1
        assertThat(driver.calls).isEmpty();

        change(0, 2, 3);      // the first one removed: the new first one
        assertThat(driver.calls).containsExactly("flush", "resolve 0", "stream 0");
        assertPlaysNext(0);
    }

    @Test
    void startsStoppedAndIdle() {
        assertState(STOPPED, IDLE);
        assertThat(engine.isStopped()).isTrue();
        assertThat(engine.playingSong()).isNull();
    }

    @Test
    void playStopsThenStreamsTheSongAndBuffers() {
        engine.play(1, null);

        assertState(BUFFERING, STREAMING);
        assertThat(driver.calls).containsSubsequence("stop", "message NOW_PLAYING", "stream 1");
        assertThat(engine.playingSong().index).isEqualTo(1);
        assertThat(engine.playingSong().status).isEqualTo(SongStatus.STREAMING);
        assertThat(engine.isPlaying(false)).isTrue();    // Perl: buffering counts as playing
        assertThat(engine.isPlaying(true)).isFalse();
    }

    @Test
    void bufferReadyStartsThePlayer() {
        engine.play(0, null);
        driver.bufferReady = true;
        engine.playerBufferReady();

        assertState(PLAYING, STREAMING);
        assertThat(driver.calls).containsSubsequence("stream 0", "resume", "newsong 0");
        assertThat(engine.playingSong().status).isEqualTo(SongStatus.PLAYING);
    }

    @Test
    void trackStartedWhileBufferingPlays() {
        engine.play(0, null);
        engine.playerTrackStarted();   // STMs: the player started by itself (autostart)

        assertState(PLAYING, STREAMING);
        assertThat(driver.calls).contains("newsong 0").doesNotContain("resume");
    }

    @Test
    void endOfStreamWhileBufferingStartsThePlayer() {
        // bug 9125: a short track never reaches the buffer threshold — the end of its stream starts it
        engine.play(0, null);
        engine.localEndOfStream();
        assertState(BUFFERING, STREAMOUT);

        engine.playerEndOfStream();

        assertState(PLAYING, STREAMOUT);
        assertThat(driver.calls).containsSubsequence("stream 0", "resume", "newsong 0");
    }

    @Test
    void gaplessNextSongStreamsWhenThePlayerIsReadyAndPlaysOnTrackStart() {
        playUntilPlaying(0);
        engine.localEndOfStream();                 // server sent the whole file
        engine.playerEndOfStream();                // data connection closed
        assertState(PLAYING, STREAMOUT);

        driver.readyToStream = true;
        engine.playerReadyToStream();              // STMd: decoder done, ready for the next stream
        assertState(PLAYING, STREAMING);
        assertThat(driver.streamed).extracting(s -> s.index).containsExactly(0, 1);
        assertThat(engine.streamingSong().index).isEqualTo(1);
        assertThat(engine.playingSong().index).isEqualTo(0);   // still playing the old one

        engine.playerTrackStarted();               // STMs: the new song is audible
        assertState(PLAYING, STREAMING);
        assertThat(engine.songqueue()).extracting(s -> s.index).containsExactly(1);
        assertThat(driver.calls).containsSubsequence("newsong 0", "newsong 1");
    }

    @Test
    void endOfPlaylistStops() {
        driver.count = 1;
        playUntilPlaying(0);
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();              // no next song
        assertState(PLAYING, IDLE);

        engine.playerStopped();                    // STMu: the buffer has run out

        assertState(STOPPED, IDLE);
        assertThat(engine.isStopped()).isTrue();
        assertThat(driver.calls).endsWith("stopped");
        assertThat(events).endsWith(new PlayerEvent.QueueFinished(PLAYER));
    }

    @Test
    void aStopInTheLastSongDoesNotFinishTheQueue() {
        driver.count = 1;
        playUntilPlaying(0);

        engine.stop();

        assertState(STOPPED, IDLE);
        assertThat(events).doesNotContain(new PlayerEvent.QueueFinished(PLAYER));
    }

    @Test
    void repeatPlaylistWrapsToTheFirstSong() {
        driver.count = 2;
        driver.repeat = 2;
        playUntilPlaying(1);
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();

        assertThat(driver.calls).contains("wrapped");
        assertThat(engine.streamingSong().index).isEqualTo(0);
    }

    @Test
    void repeatSongStreamsTheSameEntryAgain() {
        driver.repeat = 1;
        playUntilPlaying(1);
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();

        assertThat(driver.streamed).extracting(s -> s.index).containsExactly(1, 1);
    }

    @Test
    void nextSongWaitsInTrackwaitUntilThePlayerIsReady() {
        playUntilPlaying(0);
        engine.playerReadyToStream();              // STMd while streaming, the player is not ready yet
        assertState(PLAYING, TRACKWAIT);
        assertThat(driver.streamed).hasSize(1);

        engine.playerStopped();                    // STMu: song 0 ran out, song 1 was waiting

        assertState(BUFFERING, STREAMING);
        assertThat(driver.streamed).extracting(s -> s.index).containsExactly(0, 1);
    }

    @Test
    void skipPlaysTheNextSong() {
        playUntilPlaying(0);
        engine.skip();

        assertState(BUFFERING, STREAMING);
        assertThat(engine.playingSong().index).isEqualTo(1);
        assertThat(driver.calls).containsSubsequence("stream 0", "stop", "stream 1");
    }

    @Test
    void stopStopsThePlayerAndNotifies() {
        playUntilPlaying(0);
        engine.stop();

        assertState(STOPPED, IDLE);
        assertThat(driver.calls).endsWith("stop", "stopped");
        assertThat(engine.songqueue()).hasSize(1);
        assertThat(engine.playingSong().status).isEqualTo(SongStatus.FINISHED);
    }

    @Test
    void stopWhenStoppedDoesNothing() {
        engine.stop();
        assertThat(driver.calls).isEmpty();
        assertThat(events).isEmpty();
    }

    @Test
    void publishesStreamOpenedAndNewSong() {
        playUntilPlaying(1);

        assertThat(events).containsExactly(
                new PlayerEvent.StreamOpened(PLAYER, "http://server/stream.mp3"),
                new PlayerEvent.NewSong(PLAYER, 1));
    }

    @Test
    void publishesPauseResumeAndStop() {
        playUntilPlaying(0);
        events.clear();

        engine.pause();
        engine.pause();
        engine.stop();

        assertThat(events).containsExactly(
                new PlayerEvent.PlaybackStateChanged(PLAYER, Playback.PAUSED),
                new PlayerEvent.PlaybackStateChanged(PLAYER, Playback.PLAYING),
                new PlayerEvent.PlaybackStateChanged(PLAYER, Playback.STOPPED));
    }

    @Test
    void pauseAndResume() {
        playUntilPlaying(0);
        driver.elapsed = 42.0;

        engine.pause();
        assertState(PAUSED, STREAMING);
        assertThat(engine.playingSongElapsed()).isEqualTo(42.0);
        assertThat(driver.calls).endsWith("pause", "paused true");

        engine.pause();    // in PAUSED the table resumes
        assertState(PLAYING, STREAMING);
        assertThat(driver.calls).endsWith("resume", "paused false");
    }

    @Test
    void pauseWhileBufferingIsIgnoredLikePerl() {
        engine.play(0, null);
        engine.pause();

        assertState(BUFFERING, STREAMING);
        assertThat(driver.calls).doesNotContain("pause");
    }

    @Test
    void resumeAfterStreamingStoppedJumpsBackToThePausedPosition() {
        playUntilPlaying(0);
        driver.elapsed = 30.0;
        engine.pause();
        events.clear();
        engine.jumpToTime(60, false, false);       // while paused: remember, stop streaming (_JumpPaused)
        assertState(PAUSED, IDLE);
        // no stream starts, so the new position is told by its own event (the status push)
        assertThat(events).containsExactly(new PlayerEvent.SeekedWhilePaused(PLAYER, 60.0));

        engine.resume();

        assertState(BUFFERING, STREAMING);
        assertThat(driver.calls).contains("stream 0 at 60.0");
        assertThat(engine.playingSong().startOffset).isEqualTo(60.0);
    }

    @Test
    void jumpToTimeStreamsFromThePosition() {
        playUntilPlaying(0);
        engine.jumpToTime(90, false, false);

        assertState(BUFFERING, STREAMING);
        assertThat(driver.calls).contains("stream 0 at 90.0");
        assertThat(driver.calls).doesNotContain("stopped");   // stopped notification suppressed
    }

    @Test
    void relativeJumpAddsTheElapsedTime() {
        playUntilPlaying(0);
        driver.elapsed = 20.0;
        engine.jumpToTime(10, true, false);

        assertThat(driver.calls).contains("stream 0 at 30.0");
    }

    @Test
    void jumpToZeroRestartsTheSong() {
        playUntilPlaying(0);
        engine.jumpToTime(0, false, false);

        assertThat(driver.calls).endsWith("stop", "stream 0");
    }

    @Test
    void jumpBeyondTheEndSkips() {
        playUntilPlaying(0);
        engine.jumpToTime(500, false, false);

        assertThat(engine.playingSong().index).isEqualTo(1);
    }

    @Test
    void jumpInASongThatCannotSeekIsIgnored() {
        playUntilPlaying(0);
        engine.playingSong().seekable = false;
        driver.calls.clear();

        engine.jumpToTime(90, false, false);

        assertThat(driver.calls).isEmpty();
        assertState(PLAYING, STREAMING);
    }

    @Test
    void streamingFailedWhileBufferingPlaysTheNextSong() {
        engine.play(0, null);
        engine.playerStreamingFailed("DECODE_ERROR", false);   // STMn

        assertState(BUFFERING, STREAMING);
        assertThat(engine.playingSong().index).isEqualTo(1);
        assertThat(driver.calls).contains("message ERROR DECODE_ERROR");
    }

    @Test
    void streamingFailedOnTheLastSongStops() {
        driver.count = 1;
        engine.play(0, null);
        engine.playerStreamingFailed("DECODE_ERROR", false);

        assertState(STOPPED, IDLE);
    }

    @Test
    void songsThatCannotBeOpenedAreSkippedUntilTheEnd() {
        driver.failOpen = true;
        engine.play(0, null);

        // every song fails once, then nextsong gives up (end of playlist without repeat)
        assertState(STOPPED, IDLE);
        assertThat(driver.calls.stream().filter(c -> c.startsWith("message ERROR"))).hasSize(3);
    }

    @Test
    void outputUnderrunRebuffersAndBufferReadyResumes() {
        playUntilPlaying(0);
        driver.elapsed = 50.0;

        engine.playerOutputUnderrun();     // STMo
        assertState(BUFFERING, STREAMING);
        assertThat(engine.buffering()).isEqualTo(2);
        assertThat(driver.calls).endsWith("pause", "rebuffer");

        driver.bufferReady = true;
        engine.playerBufferReady();
        assertState(PLAYING, STREAMING);
        assertThat(driver.calls).endsWith("resume", "paused false");
    }

    @Test
    void radioStreamThatEndsIsStreamedAgain() {
        driver.remoteSongs = true;
        playUntilPlaying(0);
        driver.elapsed = 600.0;
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;

        engine.playerReadyToStream();      // the station closed the connection after 10 minutes

        assertThat(driver.streamed).extracting(s -> s.index).containsExactly(0, 0);
        assertThat(engine.playingSong().retry).isNotNull();
    }

    /**
     * A remote song is resolved again before it starts again (here a jump to its start): its source serves one start,
     * and resolving goes over the network, off the player's mailbox
     */
    @Test
    void aRemoteSongIsResolvedAgainBeforeItStartsAgain() {
        driver.remoteSongs = true;
        playUntilPlaying(0);
        driver.readyToStream = true;

        engine.jumpToTime(0, false, false);

        assertThat(driver.calls).filteredOn(call -> call.startsWith("resolve") || call.startsWith("stream"))
                .containsExactly("resolve 0", "stream 0", "resolve 0", "stream 0");
        assertState(BUFFERING, STREAMING);
    }

    /** A radio stream that ended cannot be resolved again: tried again later (bug 3161), as when it cannot be opened */
    @Test
    void aRadioStreamThatCannotBeResolvedAgainIsRetried() {
        driver.remoteSongs = true;
        playUntilPlaying(0);
        driver.elapsed = 600.0;
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        driver.failResolve = true;

        engine.playerReadyToStream();

        assertThat(driver.calls).contains("message RETRYING");
        assertThat(driver.timers).hasSize(1);
        assertThat(driver.streamed).hasSize(1);
    }

    @Test
    void failedRetryIsScheduledAndStreamsAgain() {
        driver.remoteSongs = true;
        driver.count = 1;
        playUntilPlaying(0);
        engine.playingSong().retry = new RetryState(0, System.currentTimeMillis());

        engine.playerStreamingFailed("PROBLEM_CONNECTING", true);   // connection lost while playing
        assertState(PLAYING, TRACKWAIT);
        assertThat(driver.calls).contains("message RETRYING");
        assertThat(driver.timers).hasSize(1);

        driver.readyToStream = true;
        driver.timers.getFirst().run();

        assertThat(driver.streamed).hasSize(2);
        assertState(PLAYING, STREAMING);
    }

    @Test
    void lateCallbackOfAnAbandonedRetryIsDiscarded() {
        driver.remoteSongs = true;
        driver.count = 1;
        playUntilPlaying(0);
        engine.playingSong().retry = new RetryState(0, System.currentTimeMillis());
        engine.playerStreamingFailed("PROBLEM_CONNECTING", true);

        engine.stop();
        driver.timers.getFirst().run();

        assertState(STOPPED, IDLE);
        assertThat(driver.streamed).hasSize(1);
    }

    @Test
    void resetSongqueueHoldsTheEntry() {
        engine.resetSongqueue(2);
        assertThat(engine.playingSong().index).isEqualTo(2);

        engine.resetSongqueue(null);
        assertThat(engine.playingSong()).isNull();
    }

    @Test
    void nextsongFollowsRepeatAndEnd() {
        assertThat(engine.nextsong(0)).isEqualTo(1);
        assertThat(engine.nextsong(2)).isNull();
        driver.repeat = 2;
        assertThat(engine.nextsong(2)).isEqualTo(0);
        driver.repeat = 1;
        assertThat(engine.nextsong(2)).isEqualTo(2);
    }

    @Test
    void elapsedIncludesTheSeekOffsetAndIsLimitedToTheDuration() {
        playUntilPlaying(0);
        engine.jumpToTime(100, false, false);
        driver.elapsed = 30.0;
        assertThat(engine.playingSongElapsed()).isEqualTo(130.0);
        driver.elapsed = 300.0;
        assertThat(engine.playingSongElapsed()).isEqualTo(180.0);
    }

    // =================================================================================================================
    // the fade in (Perl: fadeIn, fadeActive, FADEVOLUME)
    // =================================================================================================================

    @Test
    void playFromStoppedHasTheStoredVolume() {
        playUntilPlaying(0);
        assertThat(driver.volume).containsExactly("stored");
    }

    @Test
    void playWithFadeInIsSilentUntilTheSongStartsThenFades() {
        engine.play(0, null, 20.0);
        assertThat(driver.volume).containsExactly("silence");

        engine.playerTrackStarted();
        assertThat(driver.volume).containsExactly("silence", "fade 20.0");

        // the next song of the playlist plays without a fade
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();
        engine.playerTrackStarted();
        assertThat(driver.volume).containsExactly("silence", "fade 20.0");
    }

    @Test
    void fadeInDurationFadesInAPlayFromStoppedOnly() {
        driver.fadeInDuration = 3;
        playUntilPlaying(0);
        assertThat(driver.volume).containsExactly("silence", "fade 3.0");

        // the gapless next song streams while playing: no fade (Perl: fadeActive only from STOPPED)
        driver.volume.clear();
        engine.localEndOfStream();
        engine.playerEndOfStream();
        driver.readyToStream = true;
        engine.playerReadyToStream();
        engine.playerTrackStarted();
        assertThat(driver.volume).isEmpty();

        // a skip stops first (Perl: _StopGetNext), so it fades in like a play
        engine.skip();
        engine.playerTrackStarted();
        assertThat(driver.volume).containsExactly("silence", "fade 3.0");
    }

    @Test
    void resumeFadesInShortlyOrOverTheGivenTime() {
        playUntilPlaying(0);
        driver.volume.clear();

        engine.pause();
        driver.volume.clear();
        engine.resume();
        assertThat(driver.volume).containsExactly("silence", "fade " + PlaybackEngine.SHORT_FADE);
        assertThat(driver.calls).containsSubsequence("pause", "resume");

        engine.pause();
        driver.volume.clear();
        engine.resume(20.0);
        assertThat(driver.volume).containsExactly("silence", "fade 20.0");

        driver.fadeInDuration = 4;
        engine.pause();
        driver.volume.clear();
        engine.resume();
        assertThat(driver.volume).containsExactly("silence", "fade 4.0");
    }

    @Test
    void pauseFadesOutThenPauses_unlessItResumedMeanwhile() {
        // Perl: _Pause — fade_volume(-FADEVOLUME, sub { return if !isPaused; pause })
        playUntilPlaying(0);
        driver.holdFades = true;
        driver.volume.clear();
        driver.calls.clear();

        engine.pause();
        assertThat(driver.volume).containsExactly("fade -" + PlaybackEngine.SHORT_FADE);
        assertThat(driver.calls).containsExactly("paused true");
        driver.heldFades.removeFirst().run();
        assertThat(driver.calls).containsExactly("paused true", "pause");

        driver.calls.clear();
        engine.resume();
        engine.pause();
        engine.resume();
        driver.heldFades.forEach(Runnable::run);   // the fade out of the second pause ends while it plays
        assertThat(driver.calls).doesNotContain("pause");
    }
}
