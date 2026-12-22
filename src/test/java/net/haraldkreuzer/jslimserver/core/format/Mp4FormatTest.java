package net.haraldkreuzer.jslimserver.core.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MP4 as the LMS scanner reads it (Perl: Slim::Formats::Movie getTag; Audio::Scan mp4.c) — on files built here: ftyp,
 * moov with mvhd, one track (tkhd, mdhd, stsd with mp4a/esds or alac) and the iTunes items, mdat before or after it
 */
class Mp4FormatTest {

    @TempDir
    Path folder;

    private static byte[] box(String type, byte[]... children) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] c : children) body.writeBytes(c);
        ByteBuffer b = ByteBuffer.allocate(8 + body.size());
        b.putInt(8 + body.size()).put(type.getBytes(StandardCharsets.ISO_8859_1)).put(body.toByteArray());
        return b.array();
    }

    private static byte[] bytes(int length) {
        return new byte[length];
    }

    private static byte[] mvhd(int timescale, int duration) {
        ByteBuffer b = ByteBuffer.allocate(100);
        b.putInt(0).putInt(0).putInt(0).putInt(timescale).putInt(duration);
        return box("mvhd", b.array());
    }

    private static byte[] tkhd(int width) {
        ByteBuffer b = ByteBuffer.allocate(84);
        b.putInt(0).putInt(0).putInt(0).putInt(1).putInt(0).putInt(0);
        b.position(4 + 8 + 4 + 4 + 4 + 52);
        b.putShort((short) width).putShort((short) 0);
        return box("tkhd", b.array());
    }

    private static byte[] mdhd(int timescale) {
        ByteBuffer b = ByteBuffer.allocate(24);
        b.putInt(0).putInt(0).putInt(0).putInt(timescale).putInt(0);
        return box("mdhd", b.array());
    }

    /** A sample entry: 28 bytes with channels and sample size, then its children */
    private static byte[] sampleEntry(String type, byte[]... children) {
        ByteBuffer b = ByteBuffer.allocate(28);
        b.position(16);
        b.putShort((short) 2).putShort((short) 16);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.writeBytes(b.array());
        for (byte[] c : children) all.writeBytes(c);
        return box(type, all.toByteArray());
    }

    /** esds: ES descriptor, decoder config with the average bitrate, the AAC-LC config for 44.1 kHz stereo */
    private static byte[] esds(int avgBitrate) {
        ByteBuffer b = ByteBuffer.allocate(4 + 2 + 3 + 2 + 13 + 2 + 2);
        b.putInt(0);
        b.put((byte) 0x03).put((byte) 25).putShort((short) 1).put((byte) 0);
        b.put((byte) 0x04).put((byte) 15).put((byte) 0x40).putInt(0x15000000).putInt(avgBitrate).putInt(avgBitrate);
        b.put((byte) 0x05).put((byte) 2).put((byte) 0x12).put((byte) 0x10);
        return box("esds", b.array());
    }

    private static byte[] stsd(byte[] entry) {
        return box("stsd", new byte[8], entry);
    }

    private static byte[] text(String key, String value) {
        byte[] v = value.getBytes(StandardCharsets.UTF_8);
        ByteBuffer d = ByteBuffer.allocate(8 + v.length);
        d.putInt(1).putInt(0).put(v);
        return box(key, box("data", d.array()));
    }

    private static byte[] pair(String key, int n, int total) {
        ByteBuffer d = ByteBuffer.allocate(16);
        d.putInt(0).putInt(0).putShort((short) 0).putShort((short) n).putShort((short) total).putShort((short) 0);
        return box(key, box("data", d.array()));
    }

    private static byte[] ilst(byte[]... items) {
        ByteBuffer hdlr = ByteBuffer.allocate(25);
        hdlr.putInt(0).putInt(0).put("mdir".getBytes(StandardCharsets.ISO_8859_1));
        byte[] meta = box("meta", new byte[4], box("hdlr", hdlr.array()), box("ilst", items));
        return box("udta", meta);
    }

    private Path file(boolean leadingMdat, byte[] entry, int width) throws IOException {
        byte[] trak = box("trak", tkhd(width), box("mdia", mdhd(44100),
                box("minf", box("stbl", stsd(entry)))));
        byte[] moov = box("moov", mvhd(1000, 3000), trak, ilst(text("©nam", "Song"),
                text("©ART", "Artist"), text("aART", "The Band"), text("©day", "2004-05-06"),
                pair("trkn", 3, 12), pair("disk", 1, 2), text("©cmt", "nice")));
        byte[] mdat = box("mdat", bytes(48000));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(box("ftyp", "M4A ".getBytes(StandardCharsets.ISO_8859_1), new byte[4]));
        if (leadingMdat) {
            out.writeBytes(mdat);
            out.writeBytes(moov);
        } else {
            out.writeBytes(moov);
            out.writeBytes(mdat);
        }
        Path file = folder.resolve("t" + System.nanoTime() + ".m4a");
        Files.write(file, out.toByteArray());
        return file;
    }

    @Test
    void aac_theItemsUnderPerlsNames_theBitrateOfEsds() throws IOException {
        FileMetadata m = Mp4Format.read(file(false, sampleEntry("mp4a", esds(128000)), 0), false).orElseThrow();
        assertThat(m.tags().first("TITLE")).contains("Song");
        assertThat(m.tags().first("ARTIST")).contains("Artist");
        assertThat(m.tags().first("ALBUMARTIST")).contains("The Band");
        assertThat(m.tags().first("YEAR")).contains("2004");
        assertThat(m.tags().first("TRACKNUM")).contains("3/12");
        assertThat(m.tags().first("DISC")).contains("1");
        assertThat(m.tags().first("DISCC")).contains("2");
        assertThat(m.tags().first("COMMENT")).contains("nice");
        assertThat(m.tags().first("CONTENT_TYPE")).contains("mp4");
        assertThat(m.audio().songLengthMs()).isEqualTo(3000);
        assertThat(m.audio().bitrate()).isEqualTo(128000);
        assertThat(m.audio().samplerate()).isEqualTo(44100);
        assertThat(m.audio().channels()).contains(2);
        assertThat(m.audio().vbrScale()).isEmpty();
    }

    @Test
    void alac_lossless_aLeadingMdatMakesItAlcx() throws IOException {
        FileMetadata m = Mp4Format.read(file(true, sampleEntry("alac"), 0), false).orElseThrow();
        assertThat(m.tags().first("CONTENT_TYPE")).contains("alcx");
        assertThat(m.tags().first("LOSSLESS")).contains("1");
        assertThat(m.audio().vbrScale()).contains(1);
        assertThat(m.audio().samplesize()).contains(16);
        // no bitrate in the file: the bytes after the mdat start over the length
        assertThat(m.audio().bitrate()).isGreaterThan(0);

        FileMetadata aac = Mp4Format.read(file(true, sampleEntry("mp4a", esds(96000)), 0), false).orElseThrow();
        assertThat(aac.tags().first("CONTENT_TYPE")).contains("mp4x");
    }

    @Test
    void aVideoTrack_isNotRead() throws IOException {
        assertThat(Mp4Format.read(file(false, sampleEntry("mp4a", esds(128000)), 640), false)).isEmpty();
    }
}
