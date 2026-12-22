package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/** The unpack patterns of Perl's Slimproto.pm handlers. */
class FrameDecoderTest {

    @Test
    void irFrameGivesTimeAndUpperCaseCode() {
        // time, code format, number of bits, code — 0x7689807F is volup on the Slim remote
        byte[] data = ByteBuffer.allocate(10).putInt(1000).put((byte) 0).put((byte) 32)
                .put(HexFormat.of().parseHex("7689807f")).array();
        assertThat(FrameDecoder.decode("IR  ", data)).isEqualTo(new ClientFrame.Ir(1000, "7689807F"));
    }

    @Test
    void timesAreUnsigned32Bit() {
        byte[] data = ByteBuffer.allocate(10).putInt(0xFFFFFFFF).putShort((short) 32).putInt(0x768920DF).array();
        assertThat(FrameDecoder.decode("IR  ", data)).isEqualTo(new ClientFrame.Ir(0xFFFFFFFFL, "768920DF"));
    }

    @Test
    void wrongLengthsAreMalformed() {
        assertThat(FrameDecoder.decode("IR  ", new byte[11])).isEqualTo(new ClientFrame.Malformed("IR  ", 11));
        assertThat(FrameDecoder.decode("IR  ", new byte[0])).isInstanceOf(ClientFrame.Malformed.class);
        assertThat(FrameDecoder.decode("BUTN", new byte[4])).isInstanceOf(ClientFrame.Malformed.class);
        assertThat(FrameDecoder.decode("BUTN", new byte[9])).isInstanceOf(ClientFrame.Malformed.class);
        assertThat(FrameDecoder.decode("STAT", new byte[3])).isInstanceOf(ClientFrame.Malformed.class);
        assertThat(FrameDecoder.decode("KNOB", new byte[8])).isInstanceOf(ClientFrame.Malformed.class);
    }

    @Test
    void buttonFrame() {
        byte[] data = ByteBuffer.allocate(8).putInt(2000).putInt(0xAABBCCDD).array();
        assertThat(FrameDecoder.decode("BUTN", data)).isEqualTo(new ClientFrame.Button(2000, "AABBCCDD"));
    }

    @Test
    void knobPositionHasASignBit() {
        byte[] data = ByteBuffer.allocate(9).putInt(77).putInt(0x80000005).put((byte) 3).array();
        assertThat(FrameDecoder.decode("KNOB", data)).isEqualTo(new ClientFrame.Knob(77, -5, 3));
    }

    @Test
    void statFrameOfCurrentFirmware() {
        ByteBuffer b = ByteBuffer.allocate(53);
        b.put("STMt".getBytes(StandardCharsets.US_ASCII)).put((byte) 0).put((byte) 'm').put((byte) 0)
                .putInt(1_048_576).putInt(65_536)          // buffer size, fullness
                .putInt(1).putInt(5)                       // bytes received high, low
                .putShort((short) 80)                      // signal strength
                .putInt(123_456)                           // jiffies
                .putInt(3_528_000).putInt(32_768)          // output buffer size, fullness
                .putInt(90).putShort((short) 0)            // elapsed seconds, voltage
                .putInt(90_500).putInt(42).putShort((short) 0);
        ClientFrame.Stat stat = (ClientFrame.Stat) FrameDecoder.decode("STAT", b.array());

        assertThat(stat.event()).isEqualTo("STMt");
        assertThat(stat.fullnessA()).isEqualTo(1_048_576);
        assertThat(stat.fullnessB()).isEqualTo(65_536);
        assertThat(stat.bytesReceived()).isEqualTo((1L << 32) + 5);
        assertThat(stat.signalStrength()).isEqualTo(80);
        assertThat(stat.outputBufferFullness()).isEqualTo(32_768);
        assertThat(stat.elapsedMilliseconds()).isEqualTo(90_500);
        assertThat(stat.serverTimestamp()).isEqualTo(42);
        assertThat(stat.hasPlayPosition()).isTrue();
    }

    @Test
    void aShortStatHasNoPlayPosition() {
        byte[] data = ByteBuffer.allocate(20).put("STMs".getBytes(StandardCharsets.US_ASCII)).array();
        ClientFrame.Stat stat = (ClientFrame.Stat) FrameDecoder.decode("STAT", data);
        assertThat(stat.event()).isEqualTo("STMs");
        assertThat(stat.hasPlayPosition()).isFalse();
        assertThat(stat.elapsedMilliseconds()).isZero();
    }

    @Test
    void heloWithUuidAndCapabilities() {
        String caps = "Model=baby,ModelName=Squeezebox Radio,MaxSampleRate=48000,SyncgroupID=1234567890";
        ByteBuffer b = ByteBuffer.allocate(36 + caps.length());
        b.put((byte) 12).put((byte) 0).put(HexFormat.of().parseHex("0004202b0591"))
                .put(HexFormat.of().parseHex("ABCDEF0123456789ABCDEF0123456789"))
                .putShort((short) (0x8000 | 0x4000 | 0x07FF))
                .putInt(0).putInt(1234).put("de".getBytes(StandardCharsets.US_ASCII))
                .put(caps.getBytes(StandardCharsets.US_ASCII));
        ClientFrame.Helo helo = (ClientFrame.Helo) FrameDecoder.decode("HELO", b.array());

        assertThat(helo.deviceId()).isEqualTo(12);
        assertThat(helo.id()).isEqualTo(PlayerId.of("00:04:20:2b:05:91"));
        assertThat(helo.uuid()).isEqualTo("abcdef0123456789abcdef0123456789");
        assertThat(helo.bitmapped()).isTrue();
        assertThat(helo.reconnect()).isTrue();
        assertThat(helo.wlanChannels()).isEqualTo(0x07FF);
        assertThat(helo.bytesReceived()).isEqualTo(1234);
        assertThat(helo.lang()).isEqualTo("de");
        assertThat(helo.capabilities()).isEqualTo(caps);
    }

    @Test
    void heloOfOlderFirmwareHasNoUuid() {
        // SoftSqueeze, Squeezebox 1: 20 bytes
        ByteBuffer b = ByteBuffer.allocate(20);
        b.put((byte) 3).put((byte) 7).put(HexFormat.of().parseHex("8fa6611a0e39")).putShort((short) 0)
                .putInt(0).putInt(0).put("en".getBytes(StandardCharsets.US_ASCII));
        ClientFrame.Helo helo = (ClientFrame.Helo) FrameDecoder.decode("HELO", b.array());

        assertThat(helo.id()).isEqualTo(PlayerId.of("8f:a6:61:1a:0e:39"));
        assertThat(helo.uuid()).isNull();
        assertThat(helo.capabilities()).isEmpty();
    }

    @Test
    void disconnectReason() {
        assertThat(FrameDecoder.decode("DSCO", new byte[]{2})).isEqualTo(new ClientFrame.Disconnect(2));
        assertThat(FrameDecoder.decode("DSCO", new byte[0])).isEqualTo(new ClientFrame.Disconnect(0));
        assertThat(new ClientFrame.Disconnect(4).reasonText()).isEqualTo("Connection timed out");
    }

    @Test
    void theLineInAndOutOfTheBoom() {
        // Perl: Boom::lineInOutStatus — unpack 'n'
        assertThat(FrameDecoder.decode("LIOS", new byte[]{0, 3})).isEqualTo(new ClientFrame.LineInOut(3));
        assertThat(FrameDecoder.decode("LIOS", new byte[]{0})).isInstanceOf(ClientFrame.Malformed.class);
    }

    @Test
    void framesWithoutHandlerAreKept() {
        assertThat(FrameDecoder.decode("META", new byte[]{1, 2})).isInstanceOf(ClientFrame.Unhandled.class)
                .extracting(ClientFrame::op).isEqualTo("META");
    }
}
