package net.haraldkreuzer.jslimserver.core.streaming;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A looping sound (Perl: shouldLoop, Squeezebox2::canLoop): the server repeats it */
class RemoteStreamTest {

    private static RemoteStream stream(InputStream audio) {
        return new RemoteStream("http://x/sound.mp3", "audio/mpeg", 0, null, audio);
    }

    @Test
    void aSmallSoundRepeatsWithoutEnd_andItsSourceIsClosed() throws IOException {
        AtomicBoolean closed = new AtomicBoolean();
        InputStream source = new ByteArrayInputStream(new byte[]{1, 2, 3}) {
            @Override
            public void close() {
                closed.set(true);
            }
        };
        RemoteStream looped = stream(source).looped();

        assertThat(closed).isTrue();
        assertThat(looped.audio().readNBytes(8)).containsExactly(1, 2, 3, 1, 2, 3, 1, 2);
        assertThat(looped.audio().read()).isEqualTo(3);
        assertThat(looped.format()).isEqualTo("mp3");
    }

    @Test
    void aSoundOverThreeMegabytesPlaysOnce() throws IOException {
        byte[] big = new byte[RemoteStream.MAX_LOOP_BYTES + 10];
        big[big.length - 1] = 7;
        RemoteStream once = stream(new ByteArrayInputStream(big)).looped();

        byte[] all = once.audio().readAllBytes();
        assertThat(all).hasSize(big.length);
        assertThat(all[all.length - 1]).isEqualTo((byte) 7);
    }

    @Test
    void anEmptySoundIsAnError() {
        assertThatThrownBy(() -> stream(new ByteArrayInputStream(new byte[0])).looped()).isInstanceOf(IOException.class);
    }

    @Test
    void rawPcmContentTypesReportFormatSampleRateAndChannels() {
        RemoteStream s16 = new RemoteStream("capture://p1", "audio/x-raw-s16le;rate=44100;channels=2", 1411,
                null, new ByteArrayInputStream(new byte[0]));
        assertThat(s16.format()).isEqualTo("s16le");
        assertThat(s16.isRawPcm()).isTrue();
        assertThat(s16.inputSampleRate()).isEqualTo(44100);
        assertThat(s16.inputChannels()).isEqualTo(2);

        RemoteStream s24 = new RemoteStream("capture://p1", "audio/x-raw-s24le;rate=48000;channels=2", 2304,
                null, new ByteArrayInputStream(new byte[0]));
        assertThat(s24.format()).isEqualTo("s24le");
        assertThat(s24.isRawPcm()).isTrue();
        assertThat(s24.inputSampleRate()).isEqualTo(48000);
        assertThat(s24.inputChannels()).isEqualTo(2);

        RemoteStream l16 = new RemoteStream("capture://p1", "audio/L16", 1411,
                null, new ByteArrayInputStream(new byte[0]));
        assertThat(l16.format()).isEqualTo("s16le");
        assertThat(l16.isRawPcm()).isTrue();
        assertThat(l16.inputSampleRate()).isNull();
        assertThat(l16.inputChannels()).isNull();

        assertThat(stream(new ByteArrayInputStream(new byte[0])).isRawPcm()).isFalse();
    }
}
