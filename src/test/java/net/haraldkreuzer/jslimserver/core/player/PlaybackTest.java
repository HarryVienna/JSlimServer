package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.VolumeCurve;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.playback.StreamFormat;
import net.haraldkreuzer.jslimserver.core.playback.PlayerDevice;
import net.haraldkreuzer.jslimserver.core.playback.PlayingState;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.playback.StreamingState;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.TitleFormatter;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.core.streaming.SourceException;
import net.haraldkreuzer.jslimserver.core.streaming.SourceResolver;
import net.haraldkreuzer.jslimserver.core.transcode.Ffmpeg;
import net.haraldkreuzer.jslimserver.core.transcode.TranscodedStream;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.playback.SongSources;
import net.haraldkreuzer.jslimserver.core.streaming.CurrentStreams;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStreamTarget;
import net.haraldkreuzer.jslimserver.core.streaming.StreamTarget;
import net.haraldkreuzer.jslimserver.core.streaming.TranscodedStreamTarget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * The Playback of a player with its PlaybackEngine, its PlayQueue and the core's song source against a mocked player
 * device: what the engine asks of the device (stream, stop, pause, resume) and what /stream serves (CurrentStreams)
 * for the engine's states.
 * The state machine itself is tested in core.playback.PlaybackEngineTest, the strm frames in
 * core.slimproto.StreamDeviceTest.
 */
@SuppressWarnings("unchecked") // the mock of the generic PlayerDevice, also in Mockito's varargs (clearInvocations)
class PlaybackTest {

    private final CurrentStreams currentStreams = new CurrentStreams();
    private final SourceResolver resolver = mock(SourceResolver.class);
    private final PlayerDevice<Song> device = mock(PlayerDevice.class);

    private Track track1;
    private Track track2;
    /** The library tracks by id */
    private final Map<Long, Track> library = new LinkedHashMap<>();
    /** the server settings: their defaults */
    private final SettingsStore settings = mock(SettingsStore.class);
    private final PlayerSettingsService playerSettings = mock(PlayerSettingsService.class);

    private static final PlayerId ID = PlayerId.of("00:11:22:33:44:55");
    /** The player's playback; each test fills its queue */
    private Playback playback;
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    /** What the playback published (from the mailbox, read after awaitMailbox) */
    private final List<PlayerEvent> published = new CopyOnWriteArrayList<>();
    /** a ShuffleInhibitor switches shuffle off (Random Mix) */
    private boolean shuffleInhibited;

    private static final String SWR3 = "https://liveradio.swr.de/sw282p3/swr3/play.mp3";
    private static final List<String> SQUEEZEBOX2_FORMATS = List.of("wma", "ogg", "flc", "aif", "pcm", "mp3");
    private final Ffmpeg ffmpeg = mock(Ffmpeg.class);
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private RemoteTitles remoteTitles;

    @BeforeEach
    void setUp() {
        when(device.profile()).thenReturn(profile(SQUEEZEBOX2_FORMATS));
        when(device.isBufferReady()).thenReturn(true);   // the StreamDevice sets it at STMl
        when(device.isReadyToStream(any(), any())).thenReturn(true);
        when(device.reportsTrackStart()).thenReturn(true);
        when(device.stream(any())).thenReturn(true);
        when(playerSettings.get(PlayerSettings.AREA, ID))
                .thenReturn(PlayerSettings.defaults(profile(SQUEEZEBOX2_FORMATS)));
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);

        remoteTitles = new RemoteTitles(remoteTracks, TestProtocols.HANDLERS, event -> { });
        // the library: the tracks the test added; a jump sets the position as the command does
        playback = new Playback(ID, device, playerSettings, settings,
                ids -> ids.stream().map(library::get).filter(Objects::nonNull).toList(),
                new PlayerTitles(playerSettings, settings, new TitleFormatter(mock(TrackRepository.class),
                        TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS, TestProtocols.HANDLERS), mock(LibraryCatalog.class)),
                remoteTitles, new SongSources(resolver, TestProtocols.HANDLERS, ffmpeg, currentStreams, mailboxes, remoteTitles), mailboxes, published::add,
                (index, noPlay) -> playback.jump(index), () -> shuffleInhibited);

        track1 = new Track();
        track1.setId(1L);
        track1.setUrl("file:///music/track1.flac");
        track1.setSecs(180.0);

        track2 = new Track();
        track2.setId(2L);
        track2.setUrl("file:///music/track2.mp3");
        track2.setSecs(210.0);

    }

    /** A Squeezebox2-like device (48 kHz, 24 bit) that decodes these formats */
    private static DeviceProfile profile(List<String> formats) {
        return new DeviceProfile("squeezebox2", "squeezebox2", null, formats, 48000, 24,
                EnumSet.noneOf(DeviceProfile.Feature.class),
                DeviceProfile.Mixer.CLIENT, VolumeCurve.SQUEEZEBOX2, DeviceProfile.Display.SQUEEZEBOX2,
                DeviceProfile.Home.SQUEEZEBOX);
    }

    /** Adds the track at the end of the queue, as the commands do; it is in the library from now on */
    private void append(Track track) {
        library.put(track.getId(), track);
        playback.add(List.of(new LibraryTrack(track.getId(), track.getUrl())), false);
    }

    /** What /stream serves the player now */
    private void assertStream(Object expected) {
        assertEquals(expected, currentStreams.get(ID));
    }

    /** Helper: set up single-track playlist and call play(). */
    private void playTrack1() {
        append(track1);
        playback.play(0);
    }

    /** Helper: set up two-track playlist and call play(). */
    private void playTrack1Of2() {
        append(track1);
        append(track2);
        playback.play(0);
    }

    @Test
    void shuffleIsOffWhileSomethingInhibitsIt() {
        // Perl: Playlist::shuffle — "If Random Play mode is active, return 0"; the stored mode stays
        PlayerSettings shuffled = PlayerSettings.defaults(profile(SQUEEZEBOX2_FORMATS));
        shuffled = shuffled.withPlayback(shuffled.playback().withShuffle(PlayerSettings.Shuffle.values()[1]));
        when(playerSettings.get(PlayerSettings.AREA, ID)).thenReturn(shuffled);
        assertEquals(1, playback.shuffle());

        shuffleInhibited = true;
        assertEquals(0, playback.shuffle());
    }

    /** Perl: reshuffle — the artist of a remote entry is the one its handler tells */
    @Test
    void theBalancedShuffleSpreadsTheArtistsOfRemoteEntriesToo() {
        PlayerSettings shuffled = PlayerSettings.defaults(profile(SQUEEZEBOX2_FORMATS));
        shuffled = shuffled.withPlayback(shuffled.playback().withShuffle(PlayerSettings.Shuffle.values()[1]));
        when(playerSettings.get(PlayerSettings.AREA, ID)).thenReturn(shuffled);
        assertTrue(ServerSettings.DEFAULTS.queue().balancedShuffle());
        Map<String, String> artists = Map.of("http://radio/1", "A", "http://radio/2", "A", "http://radio/3", "B",
                "http://radio/4", "B");
        artists.forEach((url, artist) -> remoteTitles.titleChanged(ID, url, artist + " - Song"));
        playback.add(artists.keySet().stream().map(RemoteEntry::of).toList(), false);

        int together = 0;
        for (int i = 0; i < 300; i++) {
            playback.reshuffle(true);
            if (artists.get(playback.item(0).url()).equals(artists.get(playback.item(1).url()))) together++;
        }
        // without their artists the first two would be of the same one in a third of the orders
        assertTrue(together < 50, "the same artist twice at the start: " + together + " of 300");
    }

    @Test
    void aRadioStreamIsACurrentEntry_withoutALibraryTrack() {
        // Perl: Playlist::track($client) — also a remote entry (resumeOnPower, bug 7426)
        assertFalse(playback.hasCurrentEntry());

        playback.add(List.of(RemoteEntry.of(SWR3)), false);

        assertNull(playback.currentTrack());
        assertTrue(playback.hasCurrentEntry());
    }

    /** Who gets the entry asks for it by its URL or id alone, however it came into the queue */
    @Test
    void aRemoteEntryIsKnownToTheServer_addedOrRestored() {
        playback.add(List.of(new RemoteEntry(SWR3, "SWR3", "http://swr3/logo.png", 0)), false);
        assertEquals("SWR3", remoteTracks.fetch(SWR3).getTitle());
        assertEquals("http://swr3/logo.png", remoteTracks.fetch(SWR3).getImage());

        Playback.Snapshot before = playback.snapshot();
        playback.add(List.of(new RemoteEntry(SWR3, "Radio", null, 0)), false);
        playback.restore(before);
        assertEquals("SWR3", remoteTracks.fetch(SWR3).getTitle());
    }

    /** What a preset or a favorite keeps of an entry of the queue */
    @Test
    void anEntryAsSomethingToKeep_aStationWithItsTitleAndLogo_aTrackWithItsTitle() {
        track1.setTitle("Track One");
        append(track1);
        playback.add(List.of(new RemoteEntry(SWR3, "SWR3", "http://swr3/logo.png", 0)), false);
        // what the stream plays now is no name for a preset: the station keeps its own
        remoteTitles.titleChanged(ID, SWR3, "Artist - Song");

        assertEquals(Optional.of(Playable.audio("file:///music/track1.flac", "Track One")), playback.playable(0));
        assertEquals(Optional.of(Playable.audio(SWR3, "SWR3", Optional.of("http://swr3/logo.png"))),
                playback.playable(1));
        assertEquals(Optional.empty(), playback.playable(2));
        assertEquals(Optional.empty(), playback.playable(-1));
    }

    @Test
    void theHandlersKnowWhetherTheCurrentEntryIsAnInputAndWhichOne() {
        // Perl: isLineIn/isDigitalInput(Playlist::url) and valueForSourceName — the protocol handlers know them
        assertFalse(playback.playsInput());
        assertEquals(0, playback.currentInput());
        Map<String, Integer> inputs = new LinkedHashMap<>();
        inputs.put("linein:1", 1);
        inputs.put("source:aes-ebu", 1);
        inputs.put("source:bnc-spdif", 2);
        inputs.put("source:rca-spdif", 3);
        inputs.put("source:toslink", 4);
        inputs.put(SWR3, 0);
        inputs.put("file:///music/a.flac", 0);
        inputs.forEach((url, value) -> {
            playback.stopAndClear();
            playback.add(List.of(RemoteEntry.of(url)), false);
            assertEquals(value > 0, playback.playsInput(), url);
            assertEquals(value, playback.currentInput(), url);
        });
    }

    @Test
    void initialState_isStoppedAndIdle() {
        assertEquals(StreamingState.IDLE, playback.engine().streamingState());
        assertEquals(PlayingState.STOPPED, playback.engine().playingState());
        assertFalse(playback.isPlaying());
        assertFalse(playback.isPaused());
        assertTrue(playback.isStopped());
        assertFalse(playback.engine().isStreamout());
    }

    // -----------------------------------------------------------------------
    // play()
    // -----------------------------------------------------------------------

    @Test
    void play_setsBufferingAndStreaming() {
        playTrack1();

        assertEquals(PlayingState.BUFFERING, playback.engine().playingState());
        assertEquals(StreamingState.STREAMING, playback.engine().streamingState());
        assertFalse(playback.isPlaying()); // not PLAYING yet — still buffering
        assertFalse(playback.isStopped());
    }

    @Test
    void play_sendsStreamStopThenStart() {
        playTrack1();

        InOrder inOrder = inOrder(device);
        inOrder.verify(device).stop();
        inOrder.verify(device).stream(any());
    }

    @Test
    void play_registersFileWithStreamController() {
        playTrack1();

        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/track1.flac"), null, null);
        assertStream(expectedTarget);
    }

    @Test
    void play_cueTrack_registersSliceOfAudioFile() {
        // Second track of a CUE sheet: one WAV file, the track is the slice 233013..440386 ms
        Track cueTrack = new Track();
        cueTrack.setId(3L);
        cueTrack.setUrl("file:///music/Empire.wav#2");
        cueTrack.setSecs(207.373);
        cueTrack.setCueTrack(true);
        cueTrack.setStartOffset(233013L);
        cueTrack.setEndOffset(440386L);
        append(cueTrack);

        playback.play(0);

        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/Empire.wav"), 233013L, 440386L);
        assertStream(expectedTarget);
    }

    @Test
    void play_wavAsPcm_streamsOnlyTheSamples() {
        // Perl: TranscodingHelper stripHeader — wav to pcm with the rule "-": the header never reaches the player
        Track wav = new Track();
        wav.setId(5L);
        wav.setUrl("file:///music/song.wav");
        wav.setContent_type("wav");
        append(wav);

        playback.play(0);

        assertStream(new StreamTarget(Path.of("/music/song.wav"), null, null).withoutHeader());
    }

    @Test
    void play_flac_streamsTheFileAsItIs() {
        track1.setContent_type("flc");
        playTrack1();

        assertStream(new StreamTarget(Path.of("/music/track1.flac"), null, null));
    }

    @Test
    void play_firstCueTrack_startsAtZeroButIsStillACueTrack() {
        Track cueTrack = new Track();
        cueTrack.setId(4L);
        cueTrack.setUrl("file:///music/Empire.wav#1");
        cueTrack.setCueTrack(true);
        cueTrack.setStartOffset(0L);
        cueTrack.setEndOffset(233013L);
        append(cueTrack);

        playback.play(0);

        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/Empire.wav"), 0L, 233013L);
        assertStream(expectedTarget);
        assertTrue(expectedTarget.isCueTrack());
    }

    @Test
    void play_streamsFromStopped() {
        // the StreamDevice resets the elapsed time of a song started from stopped
        playTrack1();
        verify(device).stream(argThat(request -> request.fromStopped() && request.song().getTrack() == track1));
    }

    @Test
    void play_whenPaused_stopsTheDeviceBeforeItStreamsAgain() {
        playTrack1();
        playback.engine().playerBufferReady(); // → PLAYING
        playback.pause();             // → PAUSED

        clearInvocations(device);

        playback.play(0);

        InOrder inOrder = inOrder(device);
        inOrder.verify(device).stop();
        inOrder.verify(device).stream(any());
    }

    // -----------------------------------------------------------------------
    // stop()
    // -----------------------------------------------------------------------

    @Test
    void stop_setsStoppedAndIdle() {
        playTrack1();
        playback.stop();

        assertEquals(PlayingState.STOPPED, playback.engine().playingState());
        assertEquals(StreamingState.IDLE, playback.engine().streamingState());
        assertTrue(playback.isStopped());
    }

    @Test
    void stop_sendsStreamStop() {
        playTrack1();
        playback.stop();

        verify(device, times(2)).stop(); // once from play(), once from stop()
    }

    @Test
    void stop_whenPaused_onlyStops() {
        // Perl: _stopClient → Squeezebox::stop — strm 'q' only; an unpause first plays the old buffer for a moment
        playTrack1();
        playback.engine().playerBufferReady(); // → PLAYING
        playback.pause();             // → PAUSED

        clearInvocations(device);

        playback.stop();

        verify(device, never()).resume();
        verify(device).stop();
    }

    // -----------------------------------------------------------------------
    // pause() / resume()
    // -----------------------------------------------------------------------

    @Test
    void pause_whenPlaying_setsPausedAndSendsPauseCommand() {
        playTrack1();
        playback.engine().playerBufferReady(); // BUFFERING → PLAYING
        // the fade out ends at once (Perl: _Pause pauses at the end of fade_volume(-FADEVOLUME))
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(device).fadeVolume(anyDouble(), any());

        playback.pause();

        assertEquals(PlayingState.PAUSED, playback.engine().playingState());
        assertTrue(playback.isPaused());
        verify(device).pause();
    }

    @Test
    void pause_whenPaused_resumes() {
        playTrack1();
        playback.engine().playerBufferReady(); // → PLAYING
        playback.pause();             // → PAUSED
        clearInvocations(device);
        playback.pause();             // → PLAYING (resume)

        assertEquals(PlayingState.PLAYING, playback.engine().playingState());
        verify(device).resume();
    }

    @Test
    void resume_whenPaused_setsPlayingAndSendsUnpause() {
        playTrack1();
        playback.engine().playerBufferReady(); // → PLAYING
        playback.pause();             // → PAUSED

        clearInvocations(device);

        playback.resume();

        assertEquals(PlayingState.PLAYING, playback.engine().playingState());
        verify(device).resume();
    }

    // -----------------------------------------------------------------------
    // playerBufferReady() — STMl
    // -----------------------------------------------------------------------

    @Test
    void playerBufferReady_transitionsToPlaying() {
        playTrack1();
        playback.engine().playerBufferReady();

        assertEquals(PlayingState.PLAYING, playback.engine().playingState());
        assertEquals(StreamingState.STREAMING, playback.engine().streamingState());
        assertTrue(playback.isPlaying());
    }

    @Test
    void playerBufferReady_startsThePlayer() {
        // Perl: _Start — $self->master()->resume() (strm 'u')
        playTrack1();
        clearInvocations(device);
        playback.engine().playerBufferReady();

        verify(device).resume();
    }

    @Test
    void playerBufferReady_waitsWhileTheBufferIsNotReady() {
        when(device.isBufferReady()).thenReturn(false);
        playTrack1();
        playback.engine().playerBufferReady();

        assertEquals(PlayingState.BUFFERING, playback.engine().playingState());
    }

    // -----------------------------------------------------------------------
    // playerTrackStarted() — STMs
    // -----------------------------------------------------------------------

    @Test
    void playerTrackStarted_setsPlayingState() {
        // STMs arrives only while BUFFERING — must reach that state first via play()
        playTrack1();

        playback.engine().playerTrackStarted();

        assertEquals(PlayingState.PLAYING, playback.engine().playingState());
    }

    // -----------------------------------------------------------------------
    // playerReadyToStream() — STMd
    // -----------------------------------------------------------------------

    @Test
    void playerReadyToStream_setsStreamout() {
        // STMd arrives while PLAYING, not while BUFFERING — need playerBufferReady() first
        playTrack1();
        playback.engine().playerBufferReady(); // BUFFERING/STREAMING → PLAYING/STREAMING

        playback.engine().playerReadyToStream();

        // ReadyToStream while PLAYING/STREAMING → NextIfMore → IDLE (no next track)
        assertEquals(StreamingState.IDLE, playback.engine().streamingState());
    }

    // -----------------------------------------------------------------------
    // playerEndOfStream() — synthetic EoS from DSCO
    // -----------------------------------------------------------------------

    @Test
    void playerEndOfStream_whenStreaming_setsStreamout() {
        playTrack1();
        playback.engine().playerEndOfStream();

        assertEquals(StreamingState.STREAMOUT, playback.engine().streamingState());
    }

    @Test
    void playerEndOfStream_whenIdle_doesNotChangeState() {
        playback.engine().playerEndOfStream();

        assertEquals(StreamingState.IDLE, playback.engine().streamingState());
    }

    // -----------------------------------------------------------------------
    // playerStopped() — STMu — playlist auto-advance
    // -----------------------------------------------------------------------

    @Test
    void playerStopped_withNextTrack_advancesPlaylist() {
        append(track1);
        append(track2);
        playback.play(0);
        playback.engine().playerBufferReady();       // STMl — BUFFERING → PLAYING
        playback.engine().playerReadyToStream();     // STMd — gapless: pre-fetch song2 → strm 's'

        playback.engine().playerStopped();           // STMu — PLAYING → BUFFERING (song2 already queued)

        // Should be buffering song2 (already queued via gapless pre-fetch)
        assertEquals(PlayingState.BUFFERING, playback.engine().playingState());
        assertEquals(StreamingState.STREAMING, playback.engine().streamingState());
        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/track2.mp3"), null, null);
        assertStream(expectedTarget);
    }

    @Test
    void playerStopped_atEndOfPlaylist_stopsPlayback() {
        append(track1);
        playback.play(0);
        playback.engine().playerBufferReady();       // STMl — BUFFERING → PLAYING/STREAMING
        playback.engine().playerEndOfStream();       // EoS (DSCO) — PLAYING/STREAMING → PLAYING/STREAMOUT
        playback.engine().playerReadyToStream();     // STMd — no next track → PLAYING/IDLE

        playback.engine().playerStopped();           // STMu — PLAYING/IDLE → _Stopped → STOPPED/IDLE

        assertEquals(PlayingState.STOPPED, playback.engine().playingState());
        assertEquals(StreamingState.IDLE, playback.engine().streamingState());
        assertTrue(playback.isStopped());
    }

    // -----------------------------------------------------------------------
    // playerStreamingFailed() — STMn
    // -----------------------------------------------------------------------

    @Test
    void playerStreamingFailed_onTheOnlySong_stops() {
        // Perl: _StopNextIfMore → _Stop, no retry data, nextsong: end of the playlist → Stopped, Idle
        playTrack1();
        playback.engine().playerStreamingFailed("DECODE_ERROR", false);

        assertEquals(PlayingState.STOPPED, playback.engine().playingState());
        assertEquals(StreamingState.IDLE, playback.engine().streamingState());
    }

    @Test
    void theStreamedNextTrackIsRemoved_theDeviceFlushesItAndStreamsTheOneAfterIt() throws InterruptedException {
        Track track3 = new Track();
        track3.setId(3L);
        track3.setUrl("file:///music/track3.mp3");
        track3.setSecs(200.0);
        mailboxes.of(ID).run(() -> {
            playTrack1Of2();
            append(track3);
            playback.engine().playerBufferReady();
            playback.engine().playerReadyToStream();
        });
        assertEquals(1, playback.streamingSongIndex());

        mailboxes.of(ID).run(() -> playback.remove(1, 1));
        awaitMailbox(() -> playback.engine().streamingSong().getItem().url().equals(track3.getUrl()));

        verify(device).flush();
        assertEquals(1, playback.streamingSongIndex());
        assertEquals(0, playback.playingSongIndex());
        assertStream(new StreamTarget(Path.of("/music/track3.mp3"), null, null));
    }

    /** A playlist with a station first and a local track second; the remote entry resolves on a virtual thread */
    private void playRemoteFirst() {
        playback.add(List.of(RemoteEntry.of(SWR3)), false);
        append(track2);
        playback.reshuffle(false);
        mailboxes.of(ID).run(() -> playback.play(0));
    }

    /** Waits until the mailbox has done what the resolver posted */
    private void awaitMailbox(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 100 && !mailboxes.of(ID).call(done::getAsBoolean); i++) Thread.sleep(20);
    }

    @Test
    void play_remoteEntry_isProxiedWithTheBufferThresholdOfItsBitrate() throws Exception {
        RemoteStream stream = new RemoteStream("https://d141.rndfnk.com/stream.mp3?token=x", "audio/mpeg", 128,
                "SWR3 MP3 128", new ByteArrayInputStream(new byte[0]));
        when(resolver.open(eq(SWR3), any())).thenReturn(stream);

        playRemoteFirst();
        awaitMailbox(() -> playback.engine().playingState() == PlayingState.BUFFERING);

        assertEquals(0, playback.playingSong().getIndex());
        assertStream(new RemoteStreamTarget(stream));
        // the StreamDevice makes the strm of the remote stream (StreamDeviceTest: 48 KB for 128 kbit/s)
        verify(device).stream(argThat(request -> request.song().getRemoteStream() == stream));
        // Perl: HTTP parseHeaders — the icy-name is the current title until the first ICY title, and the title of
        // the entry that came without one (bug 7979)
        assertEquals("SWR3 MP3 128", playback.title(0));
        assertEquals("SWR3 MP3 128", playback.remoteTitle((RemoteEntry) playback.item(0)));
    }

    /** The ICY titles the player got (Perl: setCurrentTitle → newsong) */
    private List<String> streamTitles() {
        return published.stream().filter(PlayerEvent.StreamTitleChanged.class::isInstance)
                .map(e -> ((PlayerEvent.StreamTitleChanged) e).title()).toList();
    }

    @Test
    void streamTitles_endWithTheStream_alsoTheDelayedOnes() throws Exception {
        // a title that waits for the player's buffer must not arrive after a stop or another station
        RemoteStream stream = new RemoteStream("https://d141.rndfnk.com/stream.mp3?token=x", "audio/mpeg", 128,
                "SWR3 MP3 128", new ByteArrayInputStream(new byte[0]));
        AtomicReference<Consumer<String>> titles =
                new AtomicReference<>();
        when(resolver.open(eq(SWR3), any())).thenAnswer(call -> {
            titles.set(call.getArgument(1));
            return stream;
        });
        // 3200 bytes at 128 kbit/s: a later title waits 0.2 s for the buffer to play out
        when(device.bufferFullness()).thenReturn(3200);

        playRemoteFirst();
        awaitMailbox(() -> titles.get() != null);
        Song song = mailboxes.of(ID).call(() -> playback.playingSong());

        titles.get().accept("First");               // the first title at once
        awaitMailbox(() -> !streamTitles().isEmpty());
        titles.get().accept("Delayed");             // waits for the buffer
        mailboxes.of(ID).run(() -> playback.stop());
        titles.get().accept("After the stop");     // the reader thread had it already

        Thread.sleep(500);
        assertEquals(List.of("First"), mailboxes.of(ID).call(this::streamTitles));
        assertNull(song.getRemoteStream());
    }

    @Test
    void theCurrentTitleBelongsToTheUrl_alsoForAnEntryThatDoesNotPlay_andAfterTheStop() throws Exception {
        // Perl: Music::Info %currentTitles — LMS 8.3.0: both entries of the station show it
        RemoteStream stream = new RemoteStream("https://d141.rndfnk.com/stream.mp3?token=x", "audio/mpeg", 128, "SWR3",
                new ByteArrayInputStream(new byte[0]));
        AtomicReference<Consumer<String>> titles =
                new AtomicReference<>();
        when(resolver.open(eq(SWR3), any())).thenAnswer(call -> {
            titles.set(call.getArgument(1));
            return stream;
        });
        playback.add(List.of(RemoteEntry.of(SWR3), new RemoteEntry(SWR3, "SWR3 Zwei", null, 0)), false);
        playback.reshuffle(false);
        mailboxes.of(ID).run(() -> playback.play(0));
        awaitMailbox(() -> titles.get() != null);

        titles.get().accept("Foreigner - Urgent");
        awaitMailbox(() -> !streamTitles().isEmpty());

        assertEquals("Foreigner - Urgent", mailboxes.of(ID).call(() -> playback.currentTitle(1)));
        // the player shows it in its title format, TITLE
        assertEquals("Urgent", mailboxes.of(ID).call(() -> playback.title(1)));
        assertEquals("SWR3 Zwei", mailboxes.of(ID).call(() -> playback.standardTitle(1)));
        mailboxes.of(ID).run(() -> playback.stop());
        assertEquals("Foreigner - Urgent", mailboxes.of(ID).call(() -> playback.currentTitle(0)));
    }

    @Test
    void play_remoteEntryThatCannotBeResolved_playsTheNextSong() throws Exception {
        when(resolver.open(eq(SWR3), any())).thenThrow(new SourceException("PROBLEM_CONNECTING", "no network"));

        playRemoteFirst();
        awaitMailbox(() -> playback.engine().playingState() == PlayingState.BUFFERING);

        assertEquals(1, playback.playingSong().getIndex());
        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/track2.mp3"), null, null);
        assertStream(expectedTarget);
    }

    @Test
    void play_alacForASqueezebox2_isConvertedToFlacByFfmpeg() throws Exception {
        Track alac = new Track();
        alac.setId(7L);
        alac.setUrl("file:///music/song.m4a");
        alac.setContent_type("alc");
        alac.setSamplerate(44100);
        alac.setSecs(200.0);
        append(alac);
        when(ffmpeg.isAvailable()).thenReturn(true);
        TranscodedStream converted = mock(TranscodedStream.class);
        when(ffmpeg.start(any(), isNull())).thenReturn(converted);

        playback.play(0);

        verify(ffmpeg).start(argThat(args -> args.contains("/music/song.m4a".replace('/', File.separatorChar))
                && args.containsAll(List.of("-c:a", "flac"))), isNull());
        assertStream(new TranscodedStreamTarget(converted, "flc"));
        verify(device).stream(argThat(request ->
                new Song.Conversion(new StreamFormat("flc", 44100, null, null, null, null), 705_600)
                        .equals(request.song().getConversion())));
    }

    @Test
    void theBitrateThePlayerGets_theOneOfTheTrack_afterAConversionItsOwn() {
        Track alac = new Track();
        alac.setUrl("file:///music/song.m4a");
        alac.setBitrate(900_000f);
        Song song = Song.create(0, new LibraryTrack(7, alac.getUrl()), alac, null, TestProtocols.HANDLERS);
        assertEquals(900_000, song.streamBitrate());

        song.setConversion(new Song.Conversion(new StreamFormat("mp3", null, null, null, null, null), 320_000));
        assertEquals(320_000, song.streamBitrate());

        Song station = Song.create(0, RemoteEntry.of(SWR3), null, null, TestProtocols.HANDLERS);
        assertEquals(0, station.streamBitrate());
        station.setRemoteBitrate(128_000);
        assertEquals(128_000, station.streamBitrate());
    }

    @Test
    void play_alacWithoutFfmpeg_cannotBePlayed() {
        Track alac = new Track();
        alac.setId(7L);
        alac.setUrl("file:///music/song.m4a");
        alac.setContent_type("alc");
        append(alac);

        playback.play(0);

        assertEquals(PlayingState.STOPPED, playback.engine().playingState());
        assertStream(null);
    }

    @Test
    void play_aacStationForTheSoftSqueeze_isConvertedOnTheWay() throws Exception {
        when(device.profile()).thenReturn(profile(List.of("flc", "aif", "pcm", "mp3")));
        when(ffmpeg.isAvailable()).thenReturn(true);
        TranscodedStream converted = mock(TranscodedStream.class);
        when(ffmpeg.start(any(), any())).thenReturn(converted);
        InputStream audio = new ByteArrayInputStream(new byte[0]);
        when(resolver.open(eq(SWR3), any())).thenReturn(
                new RemoteStream("https://f111.rndfnk.com/stream.aac?token=x", "audio/aac", 96, "SWR3 AAC 96", audio));

        playRemoteFirst();
        awaitMailbox(() -> playback.engine().playingState() == PlayingState.BUFFERING);

        // like the LMS for the SoftSqueeze: aac -> flc, the stream on stdin
        verify(ffmpeg).start(argThat(args -> args.containsAll(List.of("-f", "aac", "-i", "pipe:0", "-c:a", "flac"))), eq(audio));
        assertStream(new TranscodedStreamTarget(converted, "flc"));
        verify(device).stream(argThat(request ->
                new Song.Conversion(new StreamFormat("flc", null, null, null, null, null), 705_600)
                        .equals(request.song().getConversion())));
    }

    @Test
    void playerStreamingFailed_playsTheNextSong() {
        playTrack1Of2();
        playback.engine().playerStreamingFailed("DECODE_ERROR", false);

        assertEquals(PlayingState.BUFFERING, playback.engine().playingState());
        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/track2.mp3"), null, null);
        assertStream(expectedTarget);
    }

    @Test
    void jumpToTime_inAFlacStreamsFromThePosition() {
        playTrack1();
        playback.engine().playerBufferReady();
        playback.jumpToTime(60);

        StreamTarget expectedTarget = new StreamTarget(Path.of("/music/track1.flac"), 60000L, null);
        assertStream(expectedTarget);
    }

    // -----------------------------------------------------------------------
    // isStreamout() helper
    // -----------------------------------------------------------------------

    @Test
    void isStreamout_falseWhenStreaming() {
        playTrack1();
        assertFalse(playback.engine().isStreamout());
    }

    @Test
    void isStreamout_trueAfterEndOfStream() {
        playTrack1();
        playback.engine().playerEndOfStream();
        assertTrue(playback.engine().isStreamout());
    }

    @Test
    void aSnapshotPutsBackEntriesOrderAndLoadedPlaylist() {
        // the preview of an alarm sound: the queue comes back as it was, remote entries with their titles
        List<QueueItem> items = List.of(
                new RemoteEntry("http://a/1", "One", "icon1", 0), new RemoteEntry("http://a/2", "Two", null, 0),
                new RemoteEntry("http://a/3", "Three", null, 0));
        Playback.Snapshot before = new Playback.Snapshot(items, List.of(2, 0, 1), 1, track1, true);

        playback.restore(before);

        assertEquals(items, playback.queue().items());
        assertEquals(List.of(2, 0, 1), playback.queue().shuffleList());
        assertEquals(items.get(2), playback.queue().item(0));
        assertSame(track1, playback.loaded());
        assertTrue(playback.modified());
        Playback.Snapshot again = playback.snapshot();
        assertEquals(before.items(), again.items());
        assertEquals(before.order(), again.order());
        assertTrue(published.contains(new PlayerEvent.PlaylistChanged(ID)));
    }
}
