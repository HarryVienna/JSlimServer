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
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WMA as the LMS scanner reads it (Perl: Slim::Formats::WMA getTag; Audio::Scan asf.c) — on ASF headers built here:
 * file properties, an audio stream, the content description, the extended content description, the codec list.
 */
class WmaFormatTest {

    private static final String HEADER = "75b22630-668e-11cf-a6d9-00aa0062ce6c";
    private static final String CONTENT_DESCRIPTION = "75b22633-668e-11cf-a6d9-00aa0062ce6c";
    private static final String FILE_PROPERTIES = "8cabdca1-a947-11cf-8ee4-00c00c205365";
    private static final String STREAM_PROPERTIES = "b7dc0791-a9b7-11cf-8ee6-00c00c205365";
    private static final String EXTENDED_CONTENT_DESCRIPTION = "d2d0a440-e307-11d2-97f0-00a0c95ea850";
    private static final String CODEC_LIST = "86d15240-311d-11d0-a3a4-00a0c90348f6";
    private static final String AUDIO_MEDIA = "f8699e40-5b4d-11cf-a8fd-00805f5c442b";
    private static final String NO_ERROR_CORRECTION = "20fb5700-5b55-11cf-a8fd-00805f5c442b";

    @TempDir
    Path folder;

    private static ByteBuffer le(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** A GUID in the byte order of the file: the first three parts little endian */
    private static byte[] guid(String text) {
        String[] parts = text.split("-");
        ByteBuffer b = le(16);
        b.putInt((int) Long.parseLong(parts[0], 16)).putShort((short) Integer.parseInt(parts[1], 16))
                .putShort((short) Integer.parseInt(parts[2], 16));
        b.put(HexFormat.of().parseHex(parts[3] + parts[4]));
        return b.array();
    }

    private static byte[] object(String id, byte[] body) {
        return le(24 + body.length).put(guid(id)).putLong(24 + body.length).put(body).array();
    }

    /** UTF-16LE with the NUL at the end, as ASF stores its texts */
    private static byte[] utf16(String text) {
        return (text + "\0").getBytes(StandardCharsets.UTF_16LE);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    /** File properties: play duration and preroll, broadcast flag, maximum bitrate */
    private static byte[] fileProperties(long playMs, long prerollMs, boolean broadcast, int maxBitrate) {
        ByteBuffer b = le(80);
        b.put(new byte[16]).putLong(0).putLong(0).putLong(0);
        b.putLong(playMs * 10000).putLong(playMs * 10000).putLong(prerollMs);
        b.putInt(broadcast ? 1 : 0).putInt(0).putInt(0).putInt(maxBitrate);
        return object(FILE_PROPERTIES, b.array());
    }

    /** An audio stream: WAVEFORMATEX with codec, channels, samplerate, bits per sample */
    private static byte[] audioStream(int number, int codec, int channels, int samplerate, int bits) {
        ByteBuffer format = le(18);
        format.putShort((short) codec).putShort((short) channels).putInt(samplerate).putInt(samplerate * channels * 2)
                .putShort((short) 4).putShort((short) bits).putShort((short) 0);
        ByteBuffer b = le(16 + 16 + 8 + 4 + 4 + 2 + 4 + 18);
        b.put(guid(AUDIO_MEDIA)).put(guid(NO_ERROR_CORRECTION)).putLong(0).putInt(18).putInt(0)
                .putShort((short) number).putInt(0).put(format.array());
        return object(STREAM_PROPERTIES, b.array());
    }

    /** Title, Author, Copyright, Description, Rating */
    private static byte[] contentDescription(String title, String author) {
        byte[] t = utf16(title), a = utf16(author);
        ByteBuffer b = le(10 + t.length + a.length);
        b.putShort((short) t.length).putShort((short) a.length).putShort((short) 0).putShort((short) 0)
                .putShort((short) 0).put(t).put(a);
        return object(CONTENT_DESCRIPTION, b.array());
    }

    /** One named value: a text (type 0) or a DWORD (type 3) */
    private static byte[] entry(String name, Object value) {
        byte[] n = utf16(name);
        byte[] v = value instanceof Integer i ? le(4).putInt(i).array() : utf16((String) value);
        int type = value instanceof Integer ? 3 : 0;
        return le(2 + n.length + 4 + v.length).putShort((short) n.length).put(n).putShort((short) type)
                .putShort((short) v.length).put(v).array();
    }

    private static byte[] extendedContentDescription(byte[]... entries) {
        return object(EXTENDED_CONTENT_DESCRIPTION,
                concat(le(2).putShort((short) entries.length).array(), concat(entries)));
    }

    private static byte[] codecList(String name) {
        byte[] n = utf16(name), d = utf16("");
        ByteBuffer b = le(16 + 4 + 2 + 2 + n.length + 2 + d.length + 2);
        b.put(new byte[16]).putInt(1).putShort((short) 2).putShort((short) (n.length / 2)).put(n)
                .putShort((short) (d.length / 2)).put(d).putShort((short) 0);
        return object(CODEC_LIST, b.array());
    }

    /** The header object around the others, then a Data object start and some audio bytes */
    private Path asf(String name, byte[]... objects) throws IOException {
        byte[] body = concat(objects);
        ByteBuffer header = le(30);
        header.put(guid(HEADER)).putLong(30 + body.length).putInt(objects.length).put((byte) 1).put((byte) 2);
        return Files.write(folder.resolve(name), concat(header.array(), body, new byte[50], new byte[1000]));
    }

    @Test
    void theLengthLessThePreroll_theStream_theTagsOfBothDescriptions() throws IOException {
        Path file = asf("a.wma", fileProperties(6000, 3000, false, 128000), audioStream(1, 0x161, 2, 44100, 16),
                contentDescription("Wma Title", "Wma Artist"),
                extendedContentDescription(entry("WM/AlbumTitle", "Wma Album"), entry("WM/TrackNumber", 3),
                        entry("WM/Year", "2004"), entry("WM/Genre", "Rock"), entry("WM/Genre", "Pop"),
                        entry("IsVBR", 1)));

        Optional<FileMetadata> read = WmaFormat.read(file, false);

        assertThat(read).isPresent();
        TrackTags tags = read.get().tags();
        assertThat(tags.first("TITLE")).contains("Wma Title");
        assertThat(tags.first("ARTIST")).contains("Wma Artist");
        assertThat(tags.first("ALBUM")).contains("Wma Album");
        assertThat(tags.first("TRACKNUM")).contains("3");
        assertThat(tags.first("YEAR")).contains("2004");
        // a name twice: both values
        assertThat(tags.all("GENRE")).containsExactly("Rock", "Pop");
        assertThat(tags.has("CONTENT_TYPE")).isFalse();
        FileMetadata.Audio audio = read.get().audio();
        assertThat(audio.songLengthMs()).isEqualTo(3000);
        // Perl: BITRATE is the maximum bitrate of the file properties
        assertThat(audio.bitrate()).isEqualTo(128000);
        assertThat(audio.samplerate()).isEqualTo(44100);
        assertThat(audio.channels()).contains(2);
        assertThat(audio.samplesize()).contains(16);
        assertThat(audio.vbrScale()).contains(1);
        assertThat(audio.dlnaProfile()).contains("WMABASE");
        long headerSize = Files.size(file) - 50 - 1000;
        assertThat(audio.audioOffset()).isEqualTo(headerSize + 50);
    }

    @Test
    void aLosslessCodec_wmal() throws IOException {
        Path file = asf("lossless.wma", fileProperties(5000, 0, false, 900000), audioStream(1, 0x163, 2, 44100, 16),
                codecList("Windows Media Audio 9.2 Lossless"));

        Optional<FileMetadata> read = WmaFormat.read(file, false);

        assertThat(read).isPresent();
        assertThat(read.get().tags().all("CONTENT_TYPE")).isEqualTo(List.of("wmal"));
        assertThat(read.get().tags().first("LOSSLESS")).contains("1");
        assertThat(read.get().audio().dlnaProfile()).contains("WMALSL");
        assertThat(read.get().audio().vbrScale()).isEmpty();
    }

    @Test
    void aBroadcast_orNoAsfHeader_isNoTrack() throws IOException {
        Path broadcast = asf("live.wma", fileProperties(6000, 3000, true, 128000),
                audioStream(1, 0x161, 2, 44100, 16));
        assertThat(WmaFormat.read(broadcast, false)).isEmpty();

        Path text = Files.write(folder.resolve("text.wma"), new byte[100]);
        assertThat(WmaFormat.read(text, false)).isEmpty();
    }
}
