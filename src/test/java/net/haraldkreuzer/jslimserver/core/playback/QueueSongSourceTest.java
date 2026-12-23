package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.PlayQueue;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.CurrentStreams;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.core.streaming.SourceResolver;
import net.haraldkreuzer.jslimserver.core.transcode.Ffmpeg;
import net.haraldkreuzer.jslimserver.core.transcode.TranscodedStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Resolving and opening a remote entry: resolving (the handler's URL, redirects, playlists) is off the player's
 * mailbox, opening uses what was resolved; a stream that cannot be passed on is not left open
 */
class QueueSongSourceTest {

    private static final String URL = "http://radio.example/aac";

    private final SourceResolver resolver = mock(SourceResolver.class);
    private final Ffmpeg ffmpeg = mock(Ffmpeg.class);
    private final ClosingInput audio = new ClosingInput();
    private final PlayQueue queue = mock(PlayQueue.class);
    private final PlayerDevice<Song> device = mockDevice();
    private final PlaybackSettings settings = mock(PlaybackSettings.class);
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    private QueueSongSource source;
    private Song song;

    /** The audio of the stream; knows whether it was closed */
    private static final class ClosingInput extends ByteArrayInputStream {
        volatile boolean closed;
        private final CountDownLatch closing = new CountDownLatch(1);

        ClosingInput() {
            super(new byte[0]);
        }

        @Override
        public void close() {
            closed = true;
            closing.countDown();
        }

        /** For a close on another thread: the mailbox closes after the task it runs in has gone on */
        boolean awaitClosed() throws InterruptedException {
            return closing.await(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @SuppressWarnings("unchecked")
    private static PlayerDevice<Song> mockDevice() {
        DeviceProfile profile = mock(DeviceProfile.class);
        when(profile.formats()).thenReturn(List.of("mp3", "flc"));
        PlayerDevice<Song> device = mock(PlayerDevice.class);
        when(device.profile()).thenReturn(profile);
        return device;
    }

    private QueueSongSource source(ProtocolHandlers protocols) {
        return new QueueSongSource(PlayerId.of("00:04:20:12:34:56"), queue, item -> null, device, settings,
                event -> { }, mailbox, resolver, protocols, ffmpeg, new CurrentStreams(),
                mock(RemoteTitles.class));
    }

    @BeforeEach
    void setUp() throws Exception {
        org.mockito.Mockito.doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mailbox).post(any());
        when(resolver.open(org.mockito.ArgumentMatchers.eq(URL), any()))
                .thenReturn(new RemoteStream(URL, "audio/aac", 128, "Radio", audio));

        source = source(TestProtocols.HANDLERS);
        song = Song.create(0, new RemoteEntry(URL, "Radio", null, 0), null, null, TestProtocols.HANDLERS);
        CountDownLatch ready = new CountDownLatch(1);
        source.resolve(song, ready::countDown, err -> ready.countDown());
        ready.await();
    }

    /** A station of a directory: its stream URL is asked of the directory, which takes its time */
    private static final class DirectoryProtocol implements ProtocolHandler {
        final CountDownLatch answers = new CountDownLatch(1);
        volatile Thread askedOn;

        @Override
        public Set<String> protocols() {
            return Set.of("directory");
        }

        @Override
        public boolean isRemote() {
            return true;
        }

        @Override
        public String fetchUrl(String url) {
            askedOn = Thread.currentThread();
            try {
                answers.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return URL;
        }
    }

    /** The handler's URL is asked for off the caller's thread (the player's mailbox), like the rest of resolving */
    @Test
    void theHandlersUrlIsFetchedOffThePlayersMailbox() throws Exception {
        DirectoryProtocol directory = new DirectoryProtocol();
        ProtocolHandlers protocols = TestProtocols.of(directory);
        Song station = Song.create(0, RemoteEntry.of("directory://fm4"), null, null, protocols);

        assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> source(protocols).resolve(station, () -> { }, error -> { }));
        directory.answers.countDown();

        verify(resolver, timeout(2000).atLeast(2)).open(org.mockito.ArgumentMatchers.eq(URL), any());
        assertThat(directory.askedOn).isNotSameAs(Thread.currentThread());
    }

    /** Opening uses the stream opened off-mailbox; it never calls SourceResolver in the mailbox */
    @Test
    void openingNeedsWhatWasResolved_andUsesItOnce() throws Exception {
        when(ffmpeg.isAvailable()).thenReturn(false);
        source.open(song, null);
        assertThat(source.needsResolving(song)).isTrue();

        assertThatThrownBy(() -> source.open(song, null)).isInstanceOf(IllegalStateException.class);
        verify(resolver).open(org.mockito.ArgumentMatchers.eq(URL), any());
    }

    @Test
    void discardedSongDuringResolveClosesTheOpenedStreamImmediately() throws Exception {
        ClosingInput discardedAudio = new ClosingInput();
        when(resolver.open(org.mockito.ArgumentMatchers.eq("http://radio.example/slow"), any()))
                .thenReturn(new RemoteStream("http://radio.example/slow", "audio/mpeg", 128, "Slow", discardedAudio));
        Song slow = Song.create(0, RemoteEntry.of("http://radio.example/slow"), null, null, TestProtocols.HANDLERS);
        CountDownLatch done = new CountDownLatch(1);

        source.resolve(slow, () -> {
            slow.setStatus(SongStatus.FINISHED);
            done.countDown();
        }, err -> done.countDown());

        assertThat(done.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        // the mailbox discards it after onReady, which is what counted down: wait for the close itself
        assertThat(discardedAudio.awaitClosed()).isTrue();
    }

    @Test
    void ffmpegThatDoesNotStartClosesTheStream() throws Exception {
        when(ffmpeg.isAvailable()).thenReturn(true);
        when(ffmpeg.start(any(), any())).thenThrow(new IOException("no ffmpeg"));

        OpenResult result = source.open(song, null);

        assertThat(result.error()).isEqualTo("PROBLEM_CONVERT_STREAM");
        assertThat(audio.closed).isTrue();
        assertThat(song.getRemoteStream()).isNull();
    }

    @Test
    void streamWithoutConversionIsClosed() {
        when(ffmpeg.isAvailable()).thenReturn(false);

        OpenResult result = source.open(song, null);

        assertThat(result.error()).isEqualTo("PROBLEM_CONVERT_STREAM");
        assertThat(audio.closed).isTrue();
        assertThat(song.getRemoteStream()).isNull();
    }

    @Test
    void transcodeFormatsCanSeekWhenFfmpegIsAvailable() {
        Track m4a = new Track();
        m4a.setId(1L);
        m4a.setUrl("file:///music/song.m4a");
        m4a.setContent_type("mp4");
        LibraryTrack item = new LibraryTrack(1L, "file:///music/song.m4a");
        when(queue.item(0)).thenReturn(item);
        QueueSongSource localSource = new QueueSongSource(PlayerId.of("00:04:20:12:34:56"), queue, q -> m4a,
                device, settings, event -> { }, mock(PlayerMailbox.class), resolver, TestProtocols.HANDLERS,
                ffmpeg, new CurrentStreams(), mock(RemoteTitles.class));

        when(ffmpeg.isAvailable()).thenReturn(true);
        assertThat(localSource.newSong(0, null).canSeek()).isTrue();

        when(ffmpeg.isAvailable()).thenReturn(false);
        assertThat(localSource.newSong(0, null).canSeek()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void protocolHandlerCanOpenDirectRawPcmStreamWithoutSourceResolver() throws Exception {
        ClosingInput rawPcm = new ClosingInput();
        ProtocolHandler capture = new ProtocolHandler() {
            @Override
            public Set<String> protocols() {
                return Set.of("capture");
            }

            @Override
            public boolean isRemote() {
                return true;
            }

            @Override
            public Optional<RemoteStream> openStream(String url, Consumer<String> titleListener) {
                return Optional.of(new RemoteStream(url, "audio/x-raw-s16le;rate=44100;channels=2", 1411,
                        "Capture", rawPcm));
            }

            @Override
            public Optional<ExternalPlaybackState> playbackState(String url) {
                return Optional.of(new ExternalPlaybackState(12.5, 221.5, true));
            }
        };

        ProtocolHandlers protocols = TestProtocols.of(capture);
        Song directSong = Song.create(0, RemoteEntry.of("capture://player1"), null, null, protocols);
        assertThat(directSong.canSeek()).isTrue();
        assertThat(directSong.getDuration()).isEqualTo(221.5);

        QueueSongSource directSource = source(protocols);
        CountDownLatch ready = new CountDownLatch(1);
        directSource.resolve(directSong, ready::countDown, err -> ready.countDown());
        assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();

        verify(resolver, never()).open(org.mockito.ArgumentMatchers.eq("capture://player1"), any());

        when(ffmpeg.isAvailable()).thenReturn(true);
        when(ffmpeg.start(any(), any())).thenReturn(mock(TranscodedStream.class));
        OpenResult result = directSource.open(directSong, null);
        assertThat(result.error()).isNull();
        assertThat(directSong.getConversion()).isNotNull();
        assertThat(directSong.getConversion().format().bufferThreshold()).isEqualTo(64);

        ArgumentCaptor<List<String>> argsCaptor = ArgumentCaptor.forClass(List.class);
        verify(ffmpeg).start(argsCaptor.capture(), org.mockito.ArgumentMatchers.same(rawPcm));
        assertThat(argsCaptor.getValue()).containsSubsequence("-probesize", "32768", "-analyzeduration", "0",
                "-f", "s16le", "-ar", "44100", "-ac", "2", "-i", "pipe:0");
    }
}
