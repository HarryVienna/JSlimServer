package net.haraldkreuzer.jslimserver.core.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DSD, ADTS AAC and WMA as the LMS scanner reads them (Perl: Slim::Formats::DSD, Movie, WMA; Audio::Scan dsf.c,
 * dsdiff.c, aac.c, asf.c) — on files built here
 */
class DsdFormatTest {

    private static final int RATE = 2822400;

    @TempDir
    Path folder;

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    /** An ID3v2.3 tag with a title */
    private static byte[] id3(String title) {
        byte[] text = concat(new byte[]{0}, title.getBytes(StandardCharsets.ISO_8859_1));
        ByteBuffer frame = ByteBuffer.allocate(10 + text.length);
        frame.put("TIT2".getBytes(StandardCharsets.ISO_8859_1)).putInt(text.length).putShort((short) 0).put(text);
        int size = frame.capacity();
        return concat(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, (byte) (size >> 7), (byte) (size & 0x7f)},
                frame.array());
    }

    @Test
    void dsf_theFormatChunk_theId3TagAtTheEnd() throws IOException {
        long count = RATE * 2L;
        byte[] audio = new byte[2 * 4096 * 4];
        byte[] tag = id3("DSF Song");
        ByteBuffer b = ByteBuffer.allocate(92).order(ByteOrder.LITTLE_ENDIAN);
        b.put("DSD ".getBytes(StandardCharsets.US_ASCII)).putLong(28).putLong(92 + audio.length + tag.length)
                .putLong(92 + audio.length);
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putLong(52).putInt(1).putInt(0).putInt(2).putInt(2)
                .putInt(RATE).putInt(1).putLong(count).putInt(4096).putInt(0);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putLong(12 + audio.length);
        Path file = folder.resolve("t.dsf");
        Files.write(file, concat(b.array(), audio, tag));
        FileMetadata m = DsdFormat.read(file, false, new FileFormats.Options(false), false).orElseThrow();
        assertThat(m.audio().songLengthMs()).isEqualTo(2000);
        assertThat(m.audio().samplerate()).isEqualTo(RATE);
        assertThat(m.audio().samplesize()).contains(1);
        assertThat(m.audio().bitrate()).isZero();
        assertThat(m.tags().first("TITLE")).contains("DSF Song");
        assertThat(m.tags().first("LOSSLESS")).contains("1");
    }

    private static byte[] chunk(String id, byte[] payload) {
        ByteBuffer b = ByteBuffer.allocate(12 + payload.length + (payload.length % 2));
        b.put(id.getBytes(StandardCharsets.US_ASCII)).putLong(payload.length).put(payload);
        return b.array();
    }

    @Test
    void dff_propAndDsdChunks_diinArtistAndTitle_id3Wins() throws IOException {
        byte[] prop = concat("SND ".getBytes(StandardCharsets.US_ASCII),
                chunk("FS  ", ByteBuffer.allocate(4).putInt(RATE).array()),
                chunk("CHNL", concat(ByteBuffer.allocate(2).putShort((short) 2).array(),
                        "SLFTSRGT".getBytes(StandardCharsets.US_ASCII))));
        byte[] diin = concat(chunk("DIAR", concat(ByteBuffer.allocate(4).putInt(6).array(),
                        "Artist".getBytes(StandardCharsets.US_ASCII))),
                chunk("DITI", concat(ByteBuffer.allocate(4).putInt(6).array(),
                        "Titles".getBytes(StandardCharsets.US_ASCII))));
        byte[] audio = new byte[RATE / 8 * 2 * 3];
        byte[] body = concat("DSD ".getBytes(StandardCharsets.US_ASCII), chunk("PROP", prop), chunk("DIIN", diin),
                chunk("DSD ", audio));
        Path file = folder.resolve("t.dff");
        Files.write(file, concat("FRM8".getBytes(StandardCharsets.US_ASCII),
                ByteBuffer.allocate(8).putLong(body.length).array(), body));
        FileMetadata m = DsdFormat.read(file, true, new FileFormats.Options(false), false).orElseThrow();
        assertThat(m.audio().songLengthMs()).isEqualTo(3000);
        assertThat(m.audio().channels()).contains(2);
        assertThat(m.tags().first("ARTIST")).contains("Artist");
        assertThat(m.tags().first("TITLE")).contains("Titles");

        byte[] tagged = concat(body, chunk("ID3 ", id3("ID3 Title")));
        Path withId3 = folder.resolve("t2.dff");
        Files.write(withId3, concat("FRM8".getBytes(StandardCharsets.US_ASCII),
                ByteBuffer.allocate(8).putLong(tagged.length).array(), tagged));
        FileMetadata m2 = DsdFormat.read(withId3, true, new FileFormats.Options(false), false).orElseThrow();
        assertThat(m2.tags().first("TITLE")).contains("ID3 Title");
        assertThat(m2.tags().first("ARTIST")).contains("Artist");
    }

    /** ADTS frames: AAC LC, 44.1 kHz, stereo, 400 bytes each */
    @Test
    void adts_allFrames_forLengthAndBitrate() throws IOException {
        int length = 400;
        byte[] frame = new byte[length];
        frame[0] = (byte) 0xFF;
        frame[1] = (byte) 0xF1;
        frame[2] = (byte) ((1 << 6) | (4 << 2)); // LC, 44100
        frame[3] = (byte) ((2 << 6) | ((length >> 11) & 0x3));
        frame[4] = (byte) ((length >> 3) & 0xff);
        frame[5] = (byte) ((length & 0x7) << 5);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(id3("AAC Song"));
        out.writeBytes(new byte[]{1, 2, 3}); // junk before the sync
        for (int i = 0; i < 431; i++) out.writeBytes(frame);
        Path file = folder.resolve("t.aac");
        Files.write(file, out.toByteArray());
        FileMetadata m = AacFormat.read(file, new FileFormats.Options(false), false).orElseThrow();
        // 431 frames of 1024 samples at 44100: 10 s; 400 bytes per frame at 43.07 frames/s
        assertThat(m.audio().songLengthMs()).isBetween(10000L, 10010L);
        assertThat(m.audio().bitrate()).isEqualTo(138000);
        assertThat(m.audio().samplerate()).isEqualTo(44100);
        assertThat(m.audio().channels()).contains(2);
        assertThat(m.tags().first("TITLE")).contains("AAC Song");
    }
}
