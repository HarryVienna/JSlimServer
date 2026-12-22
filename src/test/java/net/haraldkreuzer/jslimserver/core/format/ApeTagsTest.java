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
 * The APE tag and the formats that carry it — WavPack, Monkey's Audio, Musepack (Perl: Slim::Formats::APE,
 * WavPack, Musepack; Audio::Scan ape.c, wavpack.c, mac.c, mpc.c) — on files built here
 */
class ApeTagsTest {

    @TempDir
    Path folder;

    private static ByteBuffer le(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] item(String key, byte[] value, int flags) {
        ByteBuffer b = le(8 + key.length() + 1 + value.length);
        b.putInt(value.length).putInt(flags).put(key.getBytes(StandardCharsets.US_ASCII)).put((byte) 0).put(value);
        return b.array();
    }

    private static byte[] apeTag(byte[]... items) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] i : items) body.writeBytes(i);
        int size = body.size() + 32;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(frame(size, items.length, 0xA0000000));
        out.writeBytes(body.toByteArray());
        out.writeBytes(frame(size, items.length, 0x80000000));
        return out.toByteArray();
    }

    private static byte[] frame(int size, int count, int flags) {
        ByteBuffer b = le(32);
        b.put("APETAGEX".getBytes(StandardCharsets.US_ASCII)).putInt(2000).putInt(size).putInt(count).putInt(flags);
        return b.array();
    }

    private static byte[] standardTag() {
        return apeTag(item("Title", utf8("Söng"), 0), item("Track", utf8("3"), 0), item("Year", utf8("2004"), 0),
                item("Album Artist", utf8("The Band"), 0), item("Genre", utf8("Rock\0Pop"), 0),
                item("BPM", utf8("120.5"), 0), item("Cover Art (Front)", concat(utf8("c.jpg\0"), new byte[40]), 2),
                item("id3", utf8("not allowed"), 0));
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private Path write(String name, byte[]... parts) throws IOException {
        Path file = folder.resolve(name);
        Files.write(file, concat(parts));
        return file;
    }

    private static void assertStandardTags(FileMetadata m) {
        assertThat(m.tags().first("TITLE")).contains("Söng");
        assertThat(m.tags().first("TRACKNUM")).contains("3");
        assertThat(m.tags().first("YEAR")).contains("2004");
        assertThat(m.tags().first("ALBUMARTIST")).contains("The Band");
        assertThat(m.tags().all("GENRE")).containsExactly("Rock", "Pop");
        assertThat(m.tags().first("BPM")).contains("120");
        assertThat(m.tags().has("ID3")).isFalse();
        assertThat(m.cover()).map(FileMetadata.Picture::length).contains(40L);
    }

    /** A WavPack 4 block: 44.1 kHz, 16 bits, stereo; a sample rate sub-block, then the bitstream */
    private static byte[] wavpackBlock(int totalSamples) {
        ByteBuffer b = le(32 + 6 + 4 + 1000);
        int flags = 0x1 | (9 << 23); // 16 bits, 44100
        b.put("wvpk".getBytes(StandardCharsets.US_ASCII)).putInt(32 + 6 + 4 + 1000 - 8).putShort((short) 0x410)
                .put((byte) 0).put((byte) 0).putInt(totalSamples).putInt(0).putInt(4410).putInt(flags).putInt(0);
        // ID_SAMPLE_RATE (0x27) with the odd size flag: 3 bytes of 48000, a pad byte
        b.put((byte) (0x27 | 0x40)).put((byte) 2).put((byte) 0x80).put((byte) 0xBB).put((byte) 0x00).put((byte) 0);
        b.put((byte) 0x0a).put((byte) 0).putShort((short) 0); // the bitstream
        return b.array();
    }

    @Test
    void wavPack_theBlockAndTheTag() throws IOException {
        Path file = write("t.wv", wavpackBlock(48000 * 3), standardTag());
        FileMetadata m = WavPackFormat.read(file, false).orElseThrow();
        assertThat(m.audio().samplerate()).isEqualTo(48000);
        assertThat(m.audio().songLengthMs()).isEqualTo(3000);
        assertThat(m.audio().samplesize()).contains(16);
        assertThat(m.audio().channels()).contains(2);
        assertThat(m.audio().vbrScale()).contains(1);
        assertStandardTags(m);
        assertThat(WavPackFormat.read(file, true).orElseThrow().cover().orElseThrow().data()).isPresent();
    }

    @Test
    void monkeysAudio_398Header() throws IOException {
        ByteBuffer b = le(4 + 4 + 7 * 4 + 16 + 24);
        b.put("MAC ".getBytes(StandardCharsets.US_ASCII)).putShort((short) 3990).putShort((short) 0);
        b.putInt(52).putInt(24).putInt(0).putInt(0).putInt(1000).putInt(0).putInt(0).put(new byte[16]);
        b.putShort((short) 2000).putShort((short) 0).putInt(73728 * 4).putInt(44100 * 2).putInt(1)
                .putShort((short) 16).putShort((short) 2).putInt(44100);
        FileMetadata m = MonkeysAudioFormat.read(write("t.ape", b.array(), new byte[1000], standardTag()), false)
                .orElseThrow();
        assertThat(m.audio().songLengthMs()).isEqualTo(2000);
        assertThat(m.audio().samplerate()).isEqualTo(44100);
        assertThat(m.audio().samplesize()).isEmpty();
        assertThat(m.audio().vbrScale()).isEmpty();
        assertStandardTags(m);
    }

    @Test
    void musepack_sv8StreamHeader_andSv7() throws IOException {
        // SH: CRC, version 8, samples 132300 (varint), silence 0, 44.1 kHz, 2 channels
        byte[] sh = {0, 0, 0, 0, 8, (byte) 0x88, (byte) 0x89, 0x4C, 0, 25, 0x18};
        byte[] packet = concat("SH".getBytes(StandardCharsets.US_ASCII), new byte[]{(byte) (sh.length + 3)}, sh);
        FileMetadata m = MusepackFormat.read(write("t.mpc", "MPCK".getBytes(StandardCharsets.US_ASCII), packet,
                "AP".getBytes(StandardCharsets.US_ASCII), new byte[2000], standardTag()), false).orElseThrow();
        assertThat(m.audio().songLengthMs()).isEqualTo(3000);
        assertThat(m.audio().channels()).contains(2);
        assertStandardTags(m);

        // SV7: frames, the sample frequency in the low bits of byte 10; length 1152 * frames - 576
        ByteBuffer v7 = le(200);
        v7.put("MP+".getBytes(StandardCharsets.US_ASCII)).put((byte) 0x17).putInt(100);
        FileMetadata old = MusepackFormat.read(write("t7.mpc", v7.array(), new byte[2000]), false).orElseThrow();
        assertThat(old.audio().songLengthMs()).isEqualTo((long) ((1152 * 100 - 576) * 1000.0 / 44100));
        assertThat(old.tags().has("TITLE")).isFalse();
    }

    @Test
    void theApeTagOfAnMp3_underItsOwnNames_id3Wins() throws IOException {
        byte[] tag = apeTag(item("Title", utf8("APE title"), 0), item("Track", utf8("7"), 0));
        Path file = folder.resolve("t.mp3");
        // a short MP3 stream: MPEG-1 layer III frames, 128 kbps, 44.1 kHz
        byte[] frame = new byte[417];
        frame[0] = (byte) 0xFF;
        frame[1] = (byte) 0xFB;
        frame[2] = (byte) 0x90;
        ByteArrayOutputStream audio = new ByteArrayOutputStream();
        for (int i = 0; i < 50; i++) audio.writeBytes(frame);
        Files.write(file, concat(audio.toByteArray(), tag));
        FileMetadata m = Mp3Format.read(file, new FileFormats.Options(false), false).orElseThrow();
        assertThat(m.tags().first("TITLE")).contains("APE title");
        // Perl: no APE mapping for an MP3 — TRACK stays TRACK
        assertThat(m.tags().first("TRACK")).contains("7");
        assertThat(m.tags().has("TRACKNUM")).isFalse();
    }
}
