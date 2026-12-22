package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.event.PlaybackMessage;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Playback;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;

import static net.haraldkreuzer.jslimserver.core.playback.PlayingState.*;
import static net.haraldkreuzer.jslimserver.core.playback.StreamingState.*;

/**
 * The playback state machine of one player. Perl: Slim::Player::StreamingController
 * — the event table and its actions, without sync (one player per controller, no WAITING_TO_SYNC, no resync).
 * <p>
 * Two states: {@link PlayingState} (what the player plays) and {@link StreamingState} (the data stream to it). Inputs
 * are the public methods — commands ({@link #play}, {@link #pause} …) and player events ({@link #playerStopped} …);
 * outputs go to the {@link PlayerDevice}, the {@link SongSource} (the entries of the play queue and their sources),
 * the {@link PlaybackDriver} and, as {@link PlayerEvent}s, to the events consumer. The song queue holds at most two
 * songs: the first is being streamed, the last is playing (Perl: songqueue->[0] and ->[-1]); they differ during
 * gapless streaming.
 * <p>
 * Not thread-safe: an engine belongs to a player and runs in its mailbox.
 * <p>
 * Not ported (protocol handler hooks): updateOnStream, canDoAction, onStop, onPlayout, clonePlaylistSong.
 */
public final class PlaybackEngine<S extends PlayableSong> {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaybackEngine.class);

    /** Perl: @retryIntervals, RETRY_LIMIT, RETRY_LIMIT_PLAYLIST (seconds) */
    private static final int[] RETRY_INTERVALS = {5, 10, 15, 30};
    private static final long RETRY_LIMIT = 5 * 60;
    private static final long RETRY_LIMIT_PLAYLIST = 30;
    /** Perl: FADEVOLUME — seconds of the short fade of pause and resume */
    public static final double SHORT_FADE = 0.3125;

    /** The keys of the event table (Perl: %stateTable). */
    enum Event {
        Stop, Play, Pause, Resume, Skip, JumpToTime, NextTrackReady, NextTrackError, LocalEndOfStream, BufferReady,
        Started, StreamingFailed, EndOfStream, ReadyToStream, Stopped, OutputUnderrun, StatusHeartbeat, ContinuePlay
    }

    /** Perl: @ValidStates — [playingState][streamingState] */
    private static final boolean[][] VALID_STATES = {
        //  IDLE   STREAMING STREAMOUT TRACKWAIT
        {true,  false, false, true},   // STOPPED
        {false, true,  true,  false},  // BUFFERING
        {true,  true,  true,  true},   // PLAYING
        {true,  true,  true,  true},   // PAUSED
    };

    /** The parameters of an event (Perl: $params). */
    private final class Args {
        Integer index;
        SeekData seek;
        S song;
        S errorSong;
        Integer errorIndex;
        boolean errorDisconnect;
        double newtime;
        boolean relative;
        boolean restartIfNoSeek;
        long bytesReceived;
        boolean reconnect;
    }

    @FunctionalInterface
    private interface Action<A> {
        void run(A args);
    }

    private final PlayerId playerId;
    private final PlayerDevice<S> device;
    private final SongSource<S> songs;
    private final PlaybackDriver driver;
    private final Consumer<PlayerEvent> events;
    private final Map<Event, Action<Args>[][]> stateTable = new EnumMap<>(Event.class);

    private PlayingState playingState = STOPPED;
    private StreamingState streamingState = IDLE;

    /** Perl: songqueue — first = streaming song ([0]), last = playing song ([-1]) */
    private final LinkedList<S> songqueue = new LinkedList<>();

    /** Perl: nextTrack — the song resolved by getNextTrack, waiting to be streamed */
    private S nextTrack;
    /** Perl: nextTrackCallbackId — late callbacks of an abandoned getNextTrack are discarded */
    private int nextTrackCallbackId;
    /**
     * The song the playlist started over after in a new random order, else null: its position in the new order says
     * nothing, the first entry comes next
     */
    private S lastOfRound;
    private int consecutiveErrors;
    private boolean rebuffering;
    /** Perl: resumeTime — the elapsed time when paused */
    private Double resumeTime;
    /** Perl: fadeIn — seconds of the fade-in the next start or resume asked for (play, resume with _fadein) */
    private Double fadeIn;
    /** Perl: fadeIn and fadeActive at _Stream — the fade the song that is streaming starts with, in seconds */
    private Double startFade;

    public PlaybackEngine(PlayerId playerId, PlayerDevice<S> device, SongSource<S> songs, PlaybackDriver driver,
                          Consumer<PlayerEvent> events) {
        this.playerId = playerId;
        this.device = device;
        this.songs = songs;
        this.driver = driver;
        this.events = events;
        initTable();
    }

    // =================================================================================================================
    // The event table — Perl: %stateTable, rows STOPPED, BUFFERING, PLAYING, PAUSED (WAITING_TO_SYNC left out),
    // columns IDLE, STREAMING, STREAMOUT, TRACKWAIT
    // =================================================================================================================

    // the arrays only go into the table, typed as they are (like Arrays.asList)
    @SafeVarargs
    @SuppressWarnings("varargs")
    private Action<Args>[][] row(Action<Args>[]... rows) {
        return rows;
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    private Action<Args>[] cols(Action<Args>... cols) {
        return cols;
    }

    private void initTable() {
        Action<Args> noOp = a -> { };
        Action<Args> bad = a -> badState();
        Action<Args> inv = a -> invalid();
        Action<Args> stop = a -> stop(false);
        Action<Args> stopGetNext = this::stopGetNext;
        Action<Args> pause = a -> pauseAction();
        Action<Args> jumpOrResume = this::jumpOrResume;
        Action<Args> resume = a -> resumeAction();
        Action<Args> skip = this::skipAction;
        Action<Args> jumpToTime = this::jumpToTimeAction;
        Action<Args> jumpPaused = this::jumpPaused;
        Action<Args> stream = this::stream;
        Action<Args> streamIfReady = this::streamIfReady;
        Action<Args> nextIfMore = this::nextIfMore;
        Action<Args> streamout = a -> setStreamingState(STREAMOUT);
        Action<Args> startIfReady = this::startIfReady;
        Action<Args> playing = a -> playing();
        Action<Args> playAndStream = this::playAndStream;
        Action<Args> stopNextIfMore = this::stopNextIfMore;
        Action<Args> playingStreamFailed = this::playingStreamFailed;
        Action<Args> startStreamout = this::startStreamout;
        Action<Args> start = this::start;
        Action<Args> autoStart = a -> autoStart();
        Action<Args> retryOrNext = this::retryOrNext;
        Action<Args> stopped = a -> stopped();
        Action<Args> buffering = a -> setPlayingState(BUFFERING);
        Action<Args> rebuffer = a -> rebuffer();
        Action<Args> checkPaused = a -> checkPaused();
        Action<Args> playIfReady = this::playIfReady;
        Action<Args> continuePlay = this::continueAction;

        //                                   IDLE          STREAMING       STREAMOUT       TRACKWAIT
        stateTable.put(Event.ContinuePlay, row(
                cols(stop,         bad,            bad,            stopGetNext),
                cols(bad,          stopGetNext,    stopGetNext,    bad),
                cols(continuePlay, continuePlay,   continuePlay,   playIfReady),
                cols(stop,         stop,           stop,           stop)));
        stateTable.put(Event.Stop, row(
                cols(noOp,         bad,            bad,            stop),             // STOPPED
                cols(bad,          stop,           stop,           bad),              // BUFFERING
                cols(stop,         stop,           stop,           stop),             // PLAYING
                cols(stop,         stop,           stop,           stop)));           // PAUSED
        stateTable.put(Event.Play, row(
                cols(stopGetNext,  bad,            bad,            stopGetNext),
                cols(bad,          stopGetNext,    stopGetNext,    bad),
                cols(stopGetNext,  stopGetNext,    stopGetNext,    stopGetNext),
                cols(stopGetNext,  stopGetNext,    stopGetNext,    stopGetNext)));
        stateTable.put(Event.Pause, row(
                cols(inv,          bad,            bad,            noOp),
                cols(bad,          noOp,           noOp,           bad),
                cols(pause,        pause,          pause,          pause),
                cols(jumpOrResume, resume,         resume,         resume)));
        stateTable.put(Event.Resume, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          inv,            inv,            bad),
                cols(inv,          inv,            inv,            inv),
                cols(jumpOrResume, resume,         resume,         resume)));
        stateTable.put(Event.Skip, row(
                cols(stopGetNext,  bad,            bad,            noOp),
                cols(bad,          skip,           skip,           bad),
                cols(stopGetNext,  skip,           skip,           skip),
                cols(stopGetNext,  skip,           skip,           skip)));
        stateTable.put(Event.JumpToTime, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          jumpToTime,     jumpToTime,     bad),
                cols(jumpToTime,   jumpToTime,     jumpToTime,     jumpToTime),
                cols(jumpPaused,   jumpPaused,     jumpPaused,     jumpPaused)));
        stateTable.put(Event.NextTrackReady, row(
                cols(noOp,         bad,            bad,            stream),
                cols(bad,          inv,            inv,            bad),
                cols(inv,          inv,            inv,            streamIfReady),
                cols(inv,          inv,            inv,            streamIfReady)));
        stateTable.put(Event.NextTrackError, row(
                cols(inv,          bad,            bad,            nextIfMore),
                cols(bad,          inv,            inv,            bad),
                cols(inv,          inv,            inv,            nextIfMore),
                cols(inv,          inv,            inv,            nextIfMore)));
        stateTable.put(Event.LocalEndOfStream, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          streamout,      inv,            bad),
                cols(inv,          streamout,      inv,            inv),
                cols(inv,          streamout,      inv,            inv)));
        // Perl: BUFFERING → _WaitToSync, which without a sync group starts at once (_StartIfReady)
        stateTable.put(Event.BufferReady, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          startIfReady,   startIfReady,   bad),
                cols(inv,          inv,            inv,            inv),
                cols(inv,          inv,            inv,            inv)));
        stateTable.put(Event.Started, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          playing,        playing,        bad),
                cols(playing,      playing,        playing,        playAndStream),
                cols(inv,          playing,        playing,        playAndStream)));
        // Perl: PLAYING → _SyncStopNext (without a sync group: the branches for one player)
        stateTable.put(Event.StreamingFailed, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          stopNextIfMore, stopNextIfMore, bad),
                cols(inv,          playingStreamFailed, playingStreamFailed, inv),
                cols(inv,          stop,           stop,           inv)));
        // Perl: BUFFERING-STREAMOUT → _Start to counter bug 9125
        stateTable.put(Event.EndOfStream, row(
                cols(noOp,         bad,            bad,            noOp),
                cols(bad,          startStreamout, start,          bad),
                cols(inv,          autoStart,      autoStart,      inv),
                cols(inv,          streamout,      noOp,           inv)));
        stateTable.put(Event.ReadyToStream, row(
                cols(inv,          bad,            bad,            inv),
                cols(bad,          noOp,           inv,            bad),
                cols(noOp,         nextIfMore,     retryOrNext,    streamIfReady),
                cols(noOp,         nextIfMore,     nextIfMore,     streamIfReady)));
        stateTable.put(Event.Stopped, row(
                cols(inv,          bad,            bad,            noOp),
                cols(bad,          noOp,           noOp,           bad),
                cols(stopped,      buffering,      buffering,      playIfReady),
                cols(stopped,      buffering,      buffering,      stopped)));
        stateTable.put(Event.OutputUnderrun, row(
                cols(noOp,         bad,            bad,            noOp),
                cols(bad,          noOp,           noOp,           bad),
                cols(inv,          rebuffer,       rebuffer,       inv),
                cols(noOp,         noOp,           noOp,           noOp)));
        // Perl: PLAYING → _CheckSync, nothing to do without a sync group
        stateTable.put(Event.StatusHeartbeat, row(
                cols(noOp,         bad,            bad,            noOp),
                cols(bad,          noOp,           noOp,           bad),
                cols(noOp,         noOp,           noOp,           noOp),
                cols(noOp,         checkPaused,    checkPaused,    noOp)));
    }

    /** Perl: _eventAction */
    private void eventAction(Event event, Args args) {
        Action<Args> action = stateTable.get(event)[playingState.ordinal()][streamingState.ordinal()];
        PlayingState fromPlaying = playingState;
        StreamingState fromStreaming = streamingState;
        LOGGER.debug("{}: {} in {}-{}", playerId, event, fromPlaying, fromStreaming);

        currentEvent = event;
        action.run(args != null ? args : new Args());

        if (!VALID_STATES[playingState.ordinal()][streamingState.ordinal()]) {
            LOGGER.error("{}: {} resulted in invalid state {}-{}", playerId, event, playingState, streamingState);
        } else if (fromPlaying != playingState || fromStreaming != streamingState) {
            LOGGER.debug("{}: {} - new state {}-{}", playerId, event, playingState, streamingState);
        }
    }

    /** For the log of _BadState/_Invalid */
    private Event currentEvent;

    // =================================================================================================================
    // Inputs: commands — Perl: <<interface>> PlayControl
    // =================================================================================================================

    /** Perl: play($index, $seekdata) — index null: the next song after the streaming one (Perl: nextsong). */
    public void play(Integer index, SeekData seek) {
        play(index, seek, null);
    }

    /** Perl: play($index, $seekdata, undef, $fadeIn) — the volume fades in over the seconds when it starts */
    public void play(Integer index, SeekData seek, Double fadeIn) {
        if (fadeIn != null && fadeIn > 0) this.fadeIn = fadeIn;
        consecutiveErrors = 0;
        Args args = new Args();
        args.index = index;
        args.seek = seek;
        eventAction(Event.Play, args);
    }

    /** Perl: stop */
    public void stop() {
        eventAction(Event.Stop, null);
    }

    /** Perl: skip */
    public void skip() {
        consecutiveErrors = 0;
        eventAction(Event.Skip, null);
    }

    /** Perl: pause — in PAUSED it resumes (the table). */
    public void pause() {
        eventAction(Event.Pause, null);
    }

    /** Perl: resume */
    public void resume() {
        resume(null);
    }

    /** Perl: resume($fadeIn) — the volume fades in over the seconds */
    public void resume(Double fadeIn) {
        if (fadeIn != null && fadeIn > 0) this.fadeIn = fadeIn;
        eventAction(Event.Resume, null);
    }

    /**
     * Perl: jumpToTime($newtime, $restartIfNoSeek)
     *
     * @param newtime  seconds; with relative an offset from the current position (Perl: "+10" / "-10")
     */
    public void jumpToTime(double newtime, boolean relative, boolean restartIfNoSeek) {
        Args args = new Args();
        args.newtime = newtime;
        args.relative = relative;
        args.restartIfNoSeek = restartIfNoSeek;
        eventAction(Event.JumpToTime, args);
    }

    /** Perl: resetSongqueue($index) — the queue holds only the song at index (none for null). */
    public void resetSongqueue(Integer index) {
        songqueue.clear();
        if (index != null) {
            S song = songs.newSong(index, null);
            if (song != null) songqueue.add(song);
        }
        logQueue();
    }

    /**
     * The play queue changed: next plays the entry that now follows the playing one. A song already streamed or
     * chosen that does not follow any more is dropped and replaced; one that still follows stays, without a gap.
     * Differs from Perl (Source::flushStreamingSong, _FlushGetNext), which takes the entry after the dropped song and so
     * skips one or streams the dropped song again.
     */
    public void playQueueChanged() {
        if (playingState != PLAYING && playingState != PAUSED) return;

        for (int i = songqueue.size() - 2; i >= 0; i--) {
            if (!isNext(songqueue.get(i), songqueue.get(i + 1))) {
                replaceNext(i);
                return;
            }
        }

        // there was nothing more to play, now there may be
        if (playingState == PLAYING && streamingState == IDLE) nextIfMore(new Args());
    }

    /** The song plays the entry that follows the one of the song before it */
    private boolean isNext(S song, S before) {
        if (song == lastOfRound) return true;   // both are of the old order
        Integer index = startsNewRound(before) ? Integer.valueOf(0) : entryAfter(before.getIndex());
        return index != null && index == song.getIndex() && songs.isEntry(song, index);
    }

    /** The first entry of the new order comes after the song, unless it is that entry itself */
    private boolean startsNewRound(S before) {
        return before == lastOfRound && before.getIndex() != 0;
    }

    /** Drops the song at the position of the song queue and those after it, and gets the one that comes next */
    private void replaceNext(int position) {
        S dropped = songqueue.get(position);
        S before = songqueue.get(position + 1);
        LOGGER.info("{}: song {} is no longer next", playerId, dropped.getIndex());
        songqueue.subList(0, position + 1).clear();

        // a song that only waits for its stream is not in the player yet: a flush would hit the playing one
        if (dropped.getStatus() == SongStatus.STREAMING) {
            device.flush();
            songs.close();
        }

        Args args = new Args();
        if (startsNewRound(before)) args.index = 0;
        nextIfMore(args);
    }

    // =================================================================================================================
    // Inputs: player events — Perl: <<interface>> PlayerNotificationHandler
    // =================================================================================================================

    /** STMu — Perl: playerStopped */
    public void playerStopped() {
        if (songqueue.size() > 1) {
            songqueue.removeLast();
        } else {
            S song = playingSong();
            if (song != null && song.getStatus() == SongStatus.PLAYING) {
                song.setStatus(SongStatus.FINISHED);
            }
        }
        eventAction(Event.Stopped, null);
    }

    /** STMs — Perl: playerTrackStarted */
    public void playerTrackStarted() {
        eventAction(Event.Started, null);
    }

    /** STMd — Perl: playerReadyToStream */
    public void playerReadyToStream() {
        eventAction(Event.ReadyToStream, null);
    }

    /** STMo — Perl: playerOutputUnderrun */
    public void playerOutputUnderrun() {
        eventAction(Event.OutputUnderrun, null);
    }

    /**
     * STMn, failed connection — Perl: playerStreamingFailed
     *
     * @param errorDisconnect the stream broke off while playing (Perl: 'errorDisconnect'), treated like its end
     */
    public void playerStreamingFailed(String error, boolean errorDisconnect) {
        S song = streamingSong();
        if (song != null) song.setStatus(SongStatus.FAILED);

        // bug 10407: remove failed Song from song-queue unless only Song in queue.
        if (songqueue.size() > 1) songqueue.removeFirst();

        if (song != null) errorOpening(song, error);

        Args args = new Args();
        args.errorDisconnect = errorDisconnect;
        eventAction(Event.StreamingFailed, args);
    }

    /** STMl — Perl: playerBufferReady */
    public void playerBufferReady() {
        eventAction(Event.BufferReady, null);
    }

    /** The player's data connection ended (DSCO) — Perl: playerEndOfStream */
    public void playerEndOfStream() {
        eventAction(Event.EndOfStream, null);
    }

    /** Any other STAT — Perl: playerStatusHeartbeat */
    public void playerStatusHeartbeat() {
        eventAction(Event.StatusHeartbeat, null);
    }

    /** The server has sent the whole source — Perl: localEndOfStream */
    public void localEndOfStream() {
        songs.close();
        eventAction(Event.LocalEndOfStream, null);
    }

    // =================================================================================================================
    // Queries — Perl: <<interface>> PlayStatus
    // =================================================================================================================

    public PlayingState playingState() {
        return playingState;
    }

    public StreamingState streamingState() {
        return streamingState;
    }

    /** Perl: isPlaying($really) — really: PLAYING; else: neither stopped nor paused (also buffering). */
    public boolean isPlaying(boolean really) {
        return really ? playingState == PLAYING : !isStopped() && !isPaused();
    }

    /** Perl: isStopped — also no stream (STOPPED-TRACKWAIT is starting, not stopped) */
    public boolean isStopped() {
        return playingState == STOPPED && streamingState == IDLE;
    }

    public boolean isPaused() {
        return playingState == PAUSED;
    }

    public boolean isStreaming() {
        return streamingState == STREAMING;
    }

    public boolean isStreamout() {
        return streamingState == STREAMOUT;
    }

    /** Perl: buffering — 1 normal, 2 rebuffering, 0 not buffering */
    public int buffering() {
        return playingState == BUFFERING ? (rebuffering ? 2 : 1) : 0;
    }

    /** Perl: isRetrying */
    public boolean isRetrying() {
        S song = streamingSong();
        return song != null && song.getRetry() != null;
    }

    /** Perl: playingSong — songqueue->[-1] */
    public S playingSong() {
        return songqueue.isEmpty() ? null : songqueue.getLast();
    }

    /** Perl: streamingSong — songqueue->[0] */
    public S streamingSong() {
        return songqueue.isEmpty() ? null : songqueue.getFirst();
    }

    /** Perl: songqueue — streaming song first; the playlist renumbers the songs when it changes */
    public List<S> songqueue() {
        return Collections.unmodifiableList(songqueue);
    }

    /** Perl: playingSongDuration — 0 if unknown */
    public double playingSongDuration() {
        S song = playingSong();
        return song != null ? song.getDuration() : 0;
    }

    /**
     * Perl: playingSongElapsed — seconds into the playing song. The estimate from bytes for players that do not report
     * the elapsed time (SB1, SLIMP3) is not ported.
     */
    public double playingSongElapsed() {
        if (isPaused()) return resumeTime != null ? resumeTime : 0;

        S song = playingSong();
        if (song == null) return 0;
        Double songtime = device.songElapsedSeconds();
        if (songtime == null) return 0;

        double elapsed = song.getStartOffsetSeconds() + songtime;
        double duration = song.getDuration();
        if (elapsed < 0) return 0;
        if (duration > 0 && elapsed > duration) return duration;
        return elapsed;
    }

    // =================================================================================================================
    // Actions — Perl: the subs of the event table
    // =================================================================================================================

    /** Perl: _BadState */
    private void badState() {
        LOGGER.error("{}: event {} received while in invalid state {}-{}", playerId, currentEvent, playingState, streamingState);
    }

    /** Perl: _Invalid */
    private void invalid() {
        LOGGER.warn("{}: event {} received while in invalid state {}-{}", playerId, currentEvent, playingState, streamingState);
    }

    /** Perl: _Playing */
    private void playing() {
        // Perl: _Start (fadeIn) and _Playing (fadeActive) — "need to fade-in here and not in _Stream due to potential
        // buffering delay"
        if (startFade != null) {
            device.fadeVolume(startFade, null);
            startFade = null;
        }

        // bug 10681 - don't actually change the state if we are rebuffering
        // as there can be a race condition between output buffer underrun and track-start events.
        // We still advance the track information.
        if (!rebuffering) setPlayingState(PLAYING);

        consecutiveErrors = 0;

        S lastSong = playingSong();
        while (lastSong != null && songqueue.size() > 1
                && (lastSong.getStatus() == SongStatus.PLAYING
                    || lastSong.getStatus() == SongStatus.FAILED
                    || lastSong.getStatus() == SongStatus.FINISHED)) {
            LOGGER.info("Song {} is no longer in the queue", lastSong.getIndex());
            songqueue.removeLast();
            lastSong = songqueue.getLast();
        }

        if (lastSong != null) {
            LOGGER.info("Song {} has now started playing", lastSong.getIndex());
            lastSong.setStatus(SongStatus.PLAYING);
            lastSong.setRetry(null);    // we are playing so we must be done retrying
        }

        if (lastSong != null) events.accept(new PlayerEvent.NewSong(playerId, lastSong.getIndex()));
        logQueue();
    }

    /** Perl: _Stopped */
    private void stopped() {
        setPlayingState(STOPPED);
        notifyStopped(false);

        S last = playingSong();
        if (last != null && driver.repeat() == 0 && last.getIndex() + 1 >= songs.count()) {
            events.accept(new PlayerEvent.QueueFinished(playerId));
        }
    }

    /** Perl: _notifyStopped (the players' onStop is not ported) */
    private void notifyStopped(boolean suppressNotifications) {
        if (suppressNotifications) return;
        events.accept(new PlayerEvent.PlaybackStateChanged(playerId, Playback.STOPPED));
    }

    /** Perl: _CheckPaused — only called when PAUSED */
    private void checkPaused() {
        if (!isPaused()) return;

        S song = playingSong();
        if (song != null && song.isRemote() && device.bufferUsage() > 0.98) {
            if (song.canSeek() && resumeTime != null) {
                // Bug 10645: stop only the streaming if there is a chance to restart
                LOGGER.info("Stopping remote stream upon full buffer when paused (resume time: {})", resumeTime);
                pauseStreaming(song);
            } else if (song.getDuration() == 0) {
                // Bug 7620: stop remote radio streams if they have been paused long enough for the buffer to fill.
                LOGGER.info("Stopping remote stream upon full buffer when paused (no resume)");
                stop(false);
            }
            // else - (bug 14230) just leave it paused and if the remote source disconnects then pick up the pieces later
        }
    }

    /** Perl: _pauseStreaming */
    private void pauseStreaming(S playingSong) {
        if (streamingState == IDLE) return;

        device.stop();
        songs.close();
        setStreamingState(IDLE);
        playingSong.setStatus(SongStatus.READY);

        // clear streamingSong if not same as playingSong
        if (playingSong != songqueue.getFirst()) songqueue.removeFirst();
    }

    /** Perl: _Stop — stop → Stopped, Idle */
    private void stop(boolean suppressNotifications) {
        // bug 10458 - try to avoid unnecessary notifications
        if (!isPlaying(false) && !isPaused()) suppressNotifications = true;

        device.stop();

        while (songqueue.size() > 1) songs.discard(songqueue.removeFirst());
        if (!songqueue.isEmpty()) {
            S current = songqueue.getFirst();
            current.setStatus(SongStatus.FINISHED);
            songs.discard(current);
        }
        logQueue();

        songs.close();

        setPlayingState(STOPPED);
        setStreamingState(IDLE);
        notifyStopped(suppressNotifications);
    }

    /** Perl: _getNextTrack — getNextTrack → TrackWait */
    private void getNextTrack(Args args, boolean ifMoreTracks) {
        if (consecutiveErrors > songs.count()) {
            LOGGER.warn("Giving up because of too many consecutive errors: {}", consecutiveErrors);
            return;
        }

        Integer index = args.index;
        S song = args.song;

        int id = ++nextTrackCallbackId;
        clearNextTrack();

        // TODO Perl: the next entry of a remote playlist song (clonePlaylistSong)

        if (song == null) {
            // Otherwise, we use the repeat mode to decide which playlist entry to ask for.
            if (index == null) {
                Integer oldIndex = args.errorSong != null ? Integer.valueOf(args.errorSong.getIndex()) : args.errorIndex;
                index = nextsong(oldIndex);
            }

            if (index == null) {
                if (ifMoreTracks) return;   // got to end of playlist & no repeat & no force play
                index = 0;
            }

            song = songs.newSong(index, args.seek);

            if (song == null) {
                setStreamingState(TRACKWAIT);
                nextTrackError(id, null, index, null);
                return;
            }
        }

        setStreamingState(TRACKWAIT);

        // Bug 10841: Put the song on the queue now even if it might get removed again later
        // so that player displays can be correct while scanning a remote track
        if (songqueue.isEmpty() || songqueue.getFirst() != song) songqueue.addFirst(song);
        while (!songqueue.isEmpty()
                && (songqueue.getLast().getStatus() == SongStatus.FAILED
                    || songqueue.getLast().getStatus() == SongStatus.FINISHED)) {
            songqueue.removeLast();
        }

        showTrackwaitStatus(song);

        S resolving = song;
        songs.resolve(resolving,
                () -> nextTrackReady(id, resolving, null),
                error -> nextTrackError(id, resolving, null, error));
    }

    /** Perl: _showTrackwaitStatus — show getting-track-info message if still in TRACKWAIT & STOPPED */
    private void showTrackwaitStatus(S song) {
        if (playingState == STOPPED && streamingState == TRACKWAIT) {
            // TODO Perl: GETTING_TRACK_DETAILS for a remote playlist song (isPlaylist)
            PlaybackMessage message = song.isRemote() ? PlaybackMessage.GETTING_STREAM_INFO : PlaybackMessage.NOW_PLAYING;
            message(message, song, null, Duration.ofSeconds(30));
        }
    }

    /** Perl: _nextTrackReady */
    private void nextTrackReady(int id, S song, Args args) {
        if (nextTrackCallbackId != id) {
            LOGGER.info("{}: discarding unexpected nextTrackCallbackId {}, expected {}", playerId, id, nextTrackCallbackId);
            song.setStatus(SongStatus.FINISHED);
            songs.discard(song);
            return;
        }

        if (nextTrack != null && nextTrack != song) songs.discard(nextTrack);
        nextTrack = song;
        LOGGER.info("{}: nextTrack will be index {}", playerId, song.getIndex());

        eventAction(Event.NextTrackReady, args);
    }

    /** Perl: _nextTrackError — songOrIndex: the song, or without a song the index that had none */
    private void nextTrackError(int id, S song, Integer index, String error) {
        if (nextTrackCallbackId != id) return;

        if (song != null) song.setStatus(SongStatus.FAILED);

        errorOpening(song, error);

        Args args = new Args();
        args.errorSong = song;
        args.errorIndex = index;
        eventAction(Event.NextTrackError, args);
    }

    /**
     * Perl: _playersMessage — error is the token for {@link PlaybackMessage#ERROR}, else null; the display shows it
     * (core.screen PlaybackMessages) for the duration
     */
    private void message(PlaybackMessage message, S song, String error, Duration duration) {
        if (message == PlaybackMessage.ERROR || message == PlaybackMessage.RETRYING) {
            LOGGER.warn("{}: {} {} ({})", playerId, message, error != null ? error : "", song);
        } else {
            LOGGER.debug("{}: {} ({})", playerId, message, song);
        }
        events.accept(new PlayerEvent.Message(playerId, message, error, song.getIndex(), duration));
    }

    /** Perl: _errorOpening */
    private void errorOpening(S song, String error) {
        consecutiveErrors++;
        message(PlaybackMessage.ERROR, song, error != null ? error : "PROBLEM_OPENING", Duration.ofSeconds(5));
    }

    /** Perl: nextsong — which playlist entry comes after currsong (null: the end). */
    Integer nextsong(Integer currsong) {
        if (currsong == null) {
            S streaming = streamingSong();
            currsong = streaming != null ? streaming.getIndex() : 0;
        }

        Integer nextsong = entryAfter(currsong);
        LOGGER.info("The next song is number {}, was {}", nextsong, currsong);

        boolean startsOver = nextsong != null && repeat() == 2 && currsong + 1 >= songs.count();
        lastOfRound = startsOver && driver.playlistWrapped() ? streamingSong() : null;

        return nextsong;
    }

    /** The entry after a position by the repeat mode, null at the end or after too many errors */
    private Integer entryAfter(int index) {
        int playlistCount = songs.count();
        if (playlistCount == 0) return null;

        // Allow one full cycle of the playlist + 1 track
        if (consecutiveErrors >= 2 && playlistCount == 1 || repeat() != 1 && consecutiveErrors > playlistCount) {
            LOGGER.warn("Giving up because of too many consecutive errors: {}", consecutiveErrors);
            return null;
        }

        if (repeat() == 1) return index;
        if (index + 1 < playlistCount) return index + 1;
        return repeat() == 2 ? 0 : null;
    }

    /** The repeat mode; a song that failed twice is skipped also when it repeats */
    private int repeat() {
        return driver.repeat() == 1 && consecutiveErrors >= 2 ? 2 : driver.repeat();
    }

    /**
     * Perl: _RetryOrNext — Idle; if a remote live stream ended after at least 10 s, stream it again, else the next
     * track.
     */
    private void retryOrNext(Args args) {
        setStreamingState(IDLE);

        S song = streamingSong();
        double elapsed = playingSongElapsed();

        if (song != null && song == playingSong() && song.isRemote() && elapsed > 10
                && song.getDuration() == 0 && song.isLive()) {   // unknown duration => assume radio
            LOGGER.info("Attempting to re-stream song {} after time {}", song.getIndex(), elapsed);
            song.setRetry(new RetryState(0, System.currentTimeMillis()));
            Args streamArgs = new Args();
            streamArgs.song = song;
            stream(streamArgs);
            return;
        }

        getNextTrack(args, true);
    }

    /** Perl: _StopGetNext — stop, getNextTrack → Stopped, TrackWait */
    private void stopGetNext(Args args) {
        stop(false);
        getNextTrack(args, false);
    }

    /** Perl: _Skip (canDoAction of the protocol handler not ported) */
    private void skipAction(Args args) {
        stopGetNext(args);
    }

    /** Perl: _NextIfMore — Idle; if more tracks: getNextTrack → TrackWait */
    private void nextIfMore(Args args) {
        setStreamingState(IDLE);
        getNextTrack(args, true);
    }

    /** Perl: _StopNextIfMore — only for StreamingFailed while buffering */
    private void stopNextIfMore(Args args) {
        // bug 10165: need to force stop in case the failure did not stop the player
        stop(false);

        if (willRetry(null)) return;

        getNextTrack(args, true);
    }

    /** Perl: _SyncStopNext — StreamingFailed while PLAYING, the branches for a single player */
    private void playingStreamFailed(Args args) {
        if (args.errorDisconnect) {
            // we are already playing, treat like EoS & give retry a chance
            setStreamingState(STREAMOUT);
            S song = streamingSong();
            if (song != null && song.getRetry() == null) return;
        } else {
            setStreamingState(IDLE);
        }

        if (willRetry(null)) return;

        getNextTrack(args, true);
    }

    /** Perl: _JumpPaused — remember the new position, stop streaming; resume jumps there */
    private void jumpPaused(Args args) {
        S song = playingSong();
        if (song == null) return;

        // shortcut simple cases
        if (!song.canSeek()) {
            if (args.restartIfNoSeek) stop(false);
            return;
        }

        double newtime = args.newtime;
        if (args.relative) {
            double oldtime = resumeTime != null ? resumeTime : 0;
            LOGGER.info("Relative jump {} from current time {}", newtime, oldtime);
            newtime = Math.max(0, newtime + oldtime);
        }

        resumeTime = newtime;
        pauseStreaming(song);
        events.accept(new PlayerEvent.SeekedWhilePaused(playerId, newtime));
    }

    /**
     * Perl: playerReconnect — the player connected again without its stream (it lost the connection or restarted):
     * the streaming song goes on
     */
    public void playerReconnect(long bytesReceived) {
        S song = streamingSong();
        if (song == null) return;
        Args args = new Args();
        args.bytesReceived = bytesReceived;
        args.song = song;
        eventAction(Event.ContinuePlay, args);
    }

    /**
     * Perl: _Continue — the stream goes on at the bytes the player has (Song::getSeekDataByPosition), or it was
     * complete, or the song starts again at the time played (also after a reboot)
     */
    private void continueAction(Args args) {
        S song = args.song;
        Optional<ResumePoint> point = args.bytesReceived > 0
                ? songs.resumePoint(song, args.bytesReceived) : Optional.empty();
        if (point.orElse(null) instanceof ResumePoint.Complete) {
            LOGGER.info("{}: stream already complete at offset {}", playerId, args.bytesReceived);
            setStreamingState(STREAMOUT);
        } else if (point.orElse(null) instanceof ResumePoint.At at) {
            LOGGER.info("{}: restarting stream at offset {}", playerId, args.bytesReceived);
            Args streamArgs = new Args();
            streamArgs.song = song;
            streamArgs.seek = at.seek();
            streamArgs.reconnect = true;
            stream(streamArgs);
            if (song == playingSong()) song.setStatus(SongStatus.PLAYING);
        } else {
            LOGGER.info("{}: restarting playback at time offset: {}", playerId, playingSongElapsed());
            Args jump = new Args();
            jump.newtime = playingSongElapsed();
            jump.restartIfNoSeek = true;
            jumpToTimeAction(jump);
        }
    }

    /** Perl: _JumpToTime — if the song can seek: stop, stream from there → Buffering, Streaming */
    private void jumpToTimeAction(Args args) {
        S song = playingSong();
        if (song == null) return;

        double newtime = args.newtime;

        if ((!args.relative && newtime == 0) || song.getDuration() == 0) {
            // User is trying to restart the current track
            stop(true);
            song.setSeekData(null);
            Args streamArgs = new Args();
            streamArgs.song = song;
            stream(streamArgs);
            return;
        }

        if (args.relative) {
            double oldtime = playingSongElapsed();
            LOGGER.info("Relative jump {} from current time {}", newtime, oldtime);
            newtime = Math.max(0, newtime + oldtime);
        }

        if (newtime > song.getDuration()) {
            skipAction(new Args());
            return;
        }

        // Perl: $song->getSeekData($newtime) — undef if the song cannot seek
        SeekData seek = song.canSeek() ? new SeekData(newtime) : null;

        if (seek == null && !args.restartIfNoSeek) return;

        stop(true);

        Args streamArgs = new Args();
        streamArgs.song = song;
        streamArgs.seek = seek;
        stream(streamArgs);
    }

    /** Perl: _Stream — play → Buffering, Streaming */
    private void stream(Args args) {
        S song = args.song != null ? args.song : nextTrack;

        if (song == null) {
            LOGGER.error("No song to stream: try next");
            nextIfMore(new Args());
            return;
        }

        if (songs.needsResolving(song)) {
            resolveThenStream(song, args);
            return;
        }

        // TODO Perl: updateOnStream of the protocol handler (urls with stale params)

        // bug 10510 - remove old songs from head of queue before adding new one
        while (!songqueue.isEmpty() && isDone(songqueue.getLast())) songqueue.removeLast();

        // bug 12653: also remove inappropriate songs from tail of queue
        while (!songqueue.isEmpty() && isDone(songqueue.getFirst())) songqueue.removeFirst();

        if (songqueue.isEmpty() || songqueue.getFirst() != song) songqueue.addFirst(song);

        // Bug 5103, the firmware can handle only 2 tracks at a time: one playing and one streaming
        if (songqueue.size() > 2) {
            LOGGER.info("aborting streaming because songqueue too long: {}", songqueue.size());
            while (songqueue.size() > 2) songqueue.removeFirst();
            return;
        }

        logQueue();
        LOGGER.info("{}: preparing to stream song index {}", playerId, song.getIndex());

        // Allow protocol handler to override playback and do something else (Perl: overridePlayback); a fade asked
        // for goes to the handler (Random Mix as an alarm sound)
        if (song.overridePlayback(playerId, fadeIn)) {
            LOGGER.debug("{}: protocol handler for song index {} overriding playback", playerId, song.getIndex());
            fadeIn = null;
            return;
        }

        // close any existing source stream if necessary
        songs.close();

        SeekData seek = args.seek != null ? args.seek : song.getSeekData();
        OpenResult opened = songs.open(song, seek);

        if (!opened.isOpen()) {
            cannotOpen(song, opened.error());
            return;
        }

        // Perl: Song::open — the song streams from its seek position
        song.setStatus(SongStatus.STREAMING);
        song.setStartOffsetSeconds(seek != null ? seek.timeOffset() : 0);

        events.accept(new PlayerEvent.StreamOpened(playerId, opened.streamUrl()));

        // Perl: the stream starts paused with fadeIn; from stopped "Bug 10310: Make sure volume is synced" (the stored
        // volume), then 0 if fadeActive (fadeInDuration) — the fade starts with the song (playing). Unlike Perl: no
        // paused start and no fade of the firmware (fadeIn up to maxTransitionDuration); the server always fades.
        double requested = fadeIn != null ? fadeIn : 0;
        fadeIn = null;
        boolean fadeActive = requested < 1 && playingState == STOPPED && driver.fadeInDuration() > 0;
        startFade = requested > 0 ? Double.valueOf(requested)
                : fadeActive ? Double.valueOf(driver.fadeInDuration()) : null;
        if (startFade != null) device.silence();
        else if (playingState == STOPPED) device.resetVolume();

        boolean started = device.stream(new StreamRequest<>(song, opened.streamUrl(), seek, playingState == STOPPED,
                args.reconnect));

        if (!started) {
            LOGGER.warn("{}: the player did not start streaming", playerId);
            stop(false);    // what else can we do?
            consecutiveErrors++;
            nextIfMore(new Args());
            return;
        }

        logQueue();

        nextTrack = null;
        if (playingState == STOPPED) setPlayingState(BUFFERING);
        setStreamingState(STREAMING);

        if (!device.reportsTrackStart()) playing();
    }

    /**
     * A song that starts again (a jump, a radio stream that ended, a retry) is resolved first, off the mailbox, like a
     * next song (TRACKWAIT, NextTrackReady): the stream follows as for the next song, a stop or another song meanwhile
     * drops it. Perl opens it again at once; here what was resolved serves one start.
     */
    private void resolveThenStream(S song, Args args) {
        int id = ++nextTrackCallbackId;
        clearNextTrack();
        setStreamingState(TRACKWAIT);
        songs.resolve(song, () -> nextTrackReady(id, song, args), error -> {
            if (nextTrackCallbackId == id) cannotOpen(song, error);
        });
    }

    /** Perl: _Stream when $song->open fails — the error, then a retry later (bug 3161) or the next song */
    private void cannotOpen(S song, String error) {
        errorOpening(song, error);

        // Bug 3161: more-agressive retries
        if (willRetry(song)) return;

        Args next = new Args();
        next.errorSong = song;
        nextIfMore(next);
    }

    private static boolean isDone(PlayableSong song) {
        SongStatus status = song.getStatus();
        return status == SongStatus.FAILED || status == SongStatus.FINISHED || status == SongStatus.READY;
    }

    /** Perl: _PlayIfReady — Stopped; if the next track is ready: play → Buffering, Streaming */
    private void playIfReady(Args args) {
        setPlayingState(STOPPED);

        if (nextTrack != null) {
            stream(args);
        } else {
            notifyStopped(false);
        }
    }

    /** Perl: _PlayAndStream — Playing; if ready to stream: play → Streaming */
    private void playAndStream(Args args) {
        playing();
        streamIfReady(args);   // Bug 5103
    }

    /** Perl: _StreamIfReady */
    private void streamIfReady(Args args) {
        S song = nextTrack;
        if (song == null) return;

        if (device.isReadyToStream(song, playingSong())) stream(args);
    }

    /** Perl: _Start — start → Playing (the fade-in starts in playing) */
    private void start(Args args) {
        if (!rebuffering) {
            device.resume();
            playing();
        } else {
            resumeAction();
        }
    }

    /** Perl: _willRetry — bug 3161: retry a song with retry data later, unless the limit is reached */
    private boolean willRetry(S song) {
        if (song == null) song = streamingSong();
        if (song == null) return false;

        RetryState retry = song.getRetry();
        if (retry == null) {
            LOGGER.info("no retry data");
            return false;
        }

        Integer next = nextsong(null);
        long limit = next != null && next != song.getIndex() ? RETRY_LIMIT_PLAYLIST : RETRY_LIMIT;

        int interval = RETRY_INTERVALS[Math.min(retry.count(), RETRY_INTERVALS.length - 1)];
        long retryTime = System.currentTimeMillis() + interval * 1000L;

        if (retry.startMillis() + limit * 1000 < retryTime) {
            // too late, give up
            song.setRetry(null);
            errorOpening(song, "RETRY_LIMIT_EXCEEDED");
            stop(false);
            consecutiveErrors = 1;   // the failed retry counts as one error
            return false;
        }

        song.setRetry(retry.next());
        int id = ++nextTrackCallbackId;
        clearNextTrack();
        setStreamingState(TRACKWAIT);

        S retrySong = song;
        driver.schedule(() -> {
            retrySong.setStatus(SongStatus.READY);
            consecutiveErrors = 0;
            nextTrackReady(id, retrySong, null);
        }, Duration.ofSeconds(interval));

        message(PlaybackMessage.RETRYING, song, null, Duration.ofSeconds(interval + 1));

        return true;
    }

    /** Perl: _StartIfReady (and _WaitToSync without a sync group) */
    private void startIfReady(Args args) {
        if (device.isBufferReady()) start(args);
    }

    /** Perl: _StartStreamout — start → Playing, Streamout */
    private void startStreamout(Args args) {
        setStreamingState(STREAMOUT);
        start(args);
    }

    /**
     * Perl: _Pause — pause → Paused: the volume fades out shortly, then the player pauses ("Bug 9752: check that we are
     * still paused")
     */
    private void pauseAction() {
        resumeTime = playingSongElapsed();
        setPlayingState(PAUSED);
        device.fadeVolume(-SHORT_FADE, () -> {
            if (playingState == PAUSED) device.pause();
        });
        events.accept(new PlayerEvent.PlaybackStateChanged(playerId, Playback.PAUSED));
    }

    /**
     * Perl: _AutoStart — bug 8861: force a start in case a track was too short to trigger autostart
     * (still relies on a track-start event from the player)
     */
    private void autoStart() {
        setStreamingState(STREAMOUT);

        S song = streamingSong();
        if (song != null && song.getStatus() != SongStatus.PLAYING) {
            LOGGER.info("autostart possibly short track");
            device.resume();
        }
    }

    /** Perl: _JumpOrResume — resume → Streaming, Playing (jumps back to the paused position if streaming stopped) */
    private void jumpOrResume(Args args) {
        if (resumeTime != null) {
            Args jump = new Args();
            jump.newtime = resumeTime;
            jump.restartIfNoSeek = true;
            jumpToTimeAction(jump);
            resumeTime = null;
        } else {
            resumeAction();
        }
    }

    /**
     * Perl: _Resume — resume → Playing; the volume from 0 ("to make sure fade works properly") up over fadeIn, else
     * fadeInDuration, else the short fade (FADEVOLUME)
     */
    private void resumeAction() {
        double fade = fadeIn != null ? fadeIn : driver.fadeInDuration();
        fadeIn = null;
        setPlayingState(PLAYING);
        device.silence();
        device.resume();
        device.fadeVolume(fade > 0 ? fade : SHORT_FADE, null);
        events.accept(new PlayerEvent.PlaybackStateChanged(playerId, Playback.PLAYING));
        resumeTime = null;
    }

    /** Perl: _Rebuffer — pause(noFadeOut) → Buffering(rebuffering) */
    private void rebuffer() {
        setPlayingState(BUFFERING);
        rebuffering = true;
        device.pause();
        device.rebuffer();

        // Bug 17877: need to save resumeTime here so that synchronized-resume works after the rebuffer
        resumeTime = playingSongElapsed();
    }

    // =================================================================================================================
    // Support
    // =================================================================================================================

    /** Perl: _setPlayingState */
    private void setPlayingState(PlayingState newState) {
        playingState = newState;
        LOGGER.info("{}: new playing state {}", playerId, newState);
        if (newState != BUFFERING) rebuffering = false;
    }

    /** Perl: _setStreamingState — switching to IDLE discards any outstanding getNextTrack callback */
    private void setStreamingState(StreamingState newState) {
        streamingState = newState;
        LOGGER.info("{}: new streaming state {}", playerId, newState);
        if (newState == IDLE) {
            nextTrackCallbackId++;
            clearNextTrack();
        }
    }

    private void clearNextTrack() {
        if (nextTrack != null) {
            S discarded = nextTrack;
            nextTrack = null;
            songs.discard(discarded);
        }
    }

    private void logQueue() {
        if (LOGGER.isInfoEnabled() && !songqueue.isEmpty()) {
            LOGGER.info("{}: Song queue is now {}", playerId, songqueue.stream().map(s -> String.valueOf(s.getIndex())).toList());
        }
    }
}
