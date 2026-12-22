package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.streaming.CurrentStreams;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStreamTarget;
import net.haraldkreuzer.jslimserver.core.streaming.StreamTarget;
import net.haraldkreuzer.jslimserver.core.streaming.TranscodedStreamTarget;
import net.haraldkreuzer.jslimserver.core.transcode.TranscodedStream;
import net.haraldkreuzer.jslimserver.web.HttpBoundaryConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import reactor.core.scheduler.Schedulers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** /stream?player=&lt;mac&gt;: what the playback set up for the player (Perl: Slim::Web::HTTP, the stream to a player) */
class StreamControllerTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:12:34:56");

    @TempDir
    Path folder;

    private final CurrentStreams streams = new CurrentStreams();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Players players = new Players();
    private final StreamController controller = new StreamController(streams, Schedulers.boundedElastic(), mailboxes,
            players);
    @SuppressWarnings("unchecked")
    private final PlaybackEngine<?> engine = mock(PlaybackEngine.class);

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void connect() {
        Player player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        Playback playback = mock(Playback.class);
        when(playback.engine()).thenReturn((PlaybackEngine) engine);
        mailboxes.of(ID).run(() -> player.playback(playback));
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    private MockServerHttpResponse stream(String player) {
        MockServerHttpResponse response = new MockServerHttpResponse();
        controller.streamAudio(player, response).block();
        return response;
    }

    private static byte[] body(MockServerHttpResponse response) {
        DataBuffer joined = DataBufferUtils.join(response.getBody()).block();
        if (joined == null) return new byte[0];
        byte[] bytes = new byte[joined.readableByteCount()];
        joined.read(bytes);
        return bytes;
    }

    /** What the player's mailbox had to do after the stream has run */
    private void afterTheMailbox() {
        mailboxes.of(ID).call(() -> null);
    }

    @Test
    void theWholeFile_thenTheEndOfTheLocalStream() throws IOException {
        Path file = Files.write(folder.resolve("song.flac"), new byte[]{1, 2, 3, 4, 5});
        streams.set(ID, new StreamTarget(file, null, null));

        MockServerHttpResponse response = stream(ID.value());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.parseMediaType("audio/flac"));
        assertThat(response.getHeaders().getContentLength()).isEqualTo(5);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONNECTION)).isEqualTo("close");
        assertThat(body(response)).containsExactly(1, 2, 3, 4, 5);
        afterTheMailbox();
        verify(engine).localEndOfStream();
    }

    @Test
    void afterALostConnectionTheFileGoesOnAtTheBytesThePlayerHas() throws IOException {
        // Perl: restartOffset
        Path file = Files.write(folder.resolve("song.mp3"), new byte[]{1, 2, 3, 4, 5});
        streams.set(ID, new StreamTarget(file, null, null, 3));

        MockServerHttpResponse response = stream(ID.value());

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.parseMediaType("audio/mpeg"));
        assertThat(response.getHeaders().getContentLength()).isEqualTo(2);
        assertThat(body(response)).containsExactly(4, 5);
    }

    @Test
    void aRemoteStreamUntilItsEnd_withoutALength() {
        RemoteStream radio = new RemoteStream("http://radio/live", "audio/mpeg", 128, "Radio",
                new ByteArrayInputStream(new byte[]{9, 8, 7}));
        streams.set(ID, new RemoteStreamTarget(radio));

        MockServerHttpResponse response = stream(ID.value());

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.parseMediaType("audio/mpeg"));
        assertThat(response.getHeaders().getContentLength()).isEqualTo(-1);
        assertThat(response.getHeaders().getFirst(HttpBoundaryConfig.RAW_BODY)).isEqualTo("1");
        assertThat(body(response)).containsExactly(9, 8, 7);
        afterTheMailbox();
        verify(engine).localEndOfStream();
    }

    @Test
    void aReplacedTrackDoesNotEndTheNewOnesStream() {
        StreamTarget next = new StreamTarget(folder.resolve("next.mp3"), null, null);
        // the next track starts while the player still reads this stream
        InputStream audio = new ByteArrayInputStream(new byte[]{1, 2}) {
            @Override
            public synchronized int read(byte[] buffer, int offset, int length) {
                streams.set(ID, next);
                return super.read(buffer, offset, length);
            }
        };
        streams.set(ID, new RemoteStreamTarget(new RemoteStream("http://radio/live", "audio/mpeg", 128, "Radio", audio)));

        assertThat(body(stream(ID.value()))).containsExactly(1, 2);
        afterTheMailbox();
        verify(engine, never()).localEndOfStream();
    }

    @Test
    void cancellingATranscodedStreamClosesIt() throws Exception {
        PipedOutputStream producer = new PipedOutputStream();
        PipedInputStream audio = new PipedInputStream(producer);
        CountDownLatch closed = new CountDownLatch(1);
        TranscodedStream converted = mock(TranscodedStream.class);
        when(converted.audio()).thenReturn(audio);
        org.mockito.Mockito.doAnswer(inv -> {
            closed.countDown();
            producer.close();
            audio.close();
            return null;
        }).when(converted).close();
        streams.set(ID, new TranscodedStreamTarget(converted, "flc"));

        MockServerHttpResponse response = new MockServerHttpResponse();
        var sub = controller.streamAudio(ID.value(), response).subscribe();
        producer.write(new byte[]{1, 2, 3});
        producer.flush();
        sub.dispose();

        assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
        verify(converted).close();
    }

    @Test
    void withoutAPlayerOrATargetOrTheFileNothingIsServed() {
        assertThat(stream(null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(stream("not a player").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(stream(ID.value()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        streams.set(ID, new StreamTarget(folder.resolve("gone.mp3"), null, null));
        assertThat(stream(ID.value()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
