package net.haraldkreuzer.jslimserver.core.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ID3 as the LMS scanner reads it (Perl: Audio::Scan id3.c; Slim::Formats::MP3 doTagMapping; Slim::Formats readTags)
 * — on tags built here
 */
class Id3TagsTest {

    @TempDir
    Path folder;

    /** A v2.3 frame: id, size, flags, data */
    private static byte[] frame23(String id, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(10 + data.length);
        b.put(id.getBytes(StandardCharsets.ISO_8859_1)).putInt(data.length).putShort((short) 0).put(data);
        return b.array();
    }

    /** A v2.4 frame: the size syncsafe */
    private static byte[] frame24(String id, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(10 + data.length);
        b.put(id.getBytes(StandardCharsets.ISO_8859_1)).put(syncsafe(data.length)).putShort((short) 0).put(data);
        return b.array();
    }

    /** A v2.2 frame: 3-char id, 3-byte size */
    private static byte[] frame22(String id, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(6 + data.length);
        b.put(id.getBytes(StandardCharsets.ISO_8859_1));
        b.put((byte) (data.length >> 16)).put((byte) (data.length >> 8)).put((byte) data.length).put(data);
        return b.array();
    }

    private static byte[] latin1(String text) {
        return concat(new byte[]{0}, text.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static byte[] utf16(String text) {
        return concat(new byte[]{1, (byte) 0xff, (byte) 0xfe}, text.getBytes(StandardCharsets.UTF_16LE));
    }

    private static byte[] syncsafe(int size) {
        return new byte[]{(byte) (size >> 21 & 0x7f), (byte) (size >> 14 & 0x7f), (byte) (size >> 7 & 0x7f),
                (byte) (size & 0x7f)};
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private Path file(int major, byte[]... frames) throws IOException {
        byte[] body = concat(frames);
        byte[] header = concat(new byte[]{'I', 'D', '3', (byte) major, 0, 0}, syncsafe(body.length));
        Path file = folder.resolve("t" + major + ".mp3");
        Files.write(file, concat(header, body, new byte[200]));
        return file;
    }

    private static Map<String, Object> read(Path file, boolean tpe2AsAlbumArtist) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            Map<String, Object> tags = Id3Tags.read(in, in.length(), false);
            Id3Tags.map(tags, tpe2AsAlbumArtist, false);
            return tags;
        }
    }

    @Test
    void v23_textFrames_underPerlsNames() throws IOException {
        Path file = file(3, frame23("TIT2", latin1("Popcorn")), frame23("TPE1", utf16("Hot Butter")),
                frame23("TPE2", latin1("The Band")), frame23("TRCK", latin1("3/12")), frame23("TPOS", latin1("1/2")),
                frame23("TYER", latin1("1972")), frame23("TDAT", latin1("0105")), frame23("TCMP", latin1("1")));
        Map<String, Object> tags = read(file, false);
        assertThat(tags).containsEntry("TITLE", "Popcorn").containsEntry("ARTIST", "Hot Butter")
                .containsEntry("BAND", "The Band").containsEntry("TRACKNUM", "3/12").containsEntry("SET", "1/2")
                .containsEntry("YEAR", "1972").containsEntry("COMPILATION", "1").doesNotContainKey("ALBUMARTIST");
        // Bug 8001: TPE2 is the album artist only if the user wants it
        assertThat(read(file, true)).containsEntry("ALBUMARTIST", "The Band").doesNotContainKey("BAND");
    }

    @Test
    void txxx_underItsDescription_tconGenres() throws IOException {
        Path file = file(3, frame23("TXXX", concat(latin1("MusicBrainz Artist Id"), new byte[]{0},
                        "6bb2d2d8-5ad2-4b4e-b2b1-0123456789ab".getBytes(StandardCharsets.ISO_8859_1))),
                frame23("TCON", latin1("(17)(Indie)")));
        Map<String, Object> tags = read(file, false);
        assertThat(tags).containsEntry("MUSICBRAINZ_ARTIST_ID", "6bb2d2d8-5ad2-4b4e-b2b1-0123456789ab");
        assertThat(tags.get("GENRE")).isEqualTo(List.of("Rock", "Indie"));
    }

    @Test
    void v24_severalStrings_aList_numbersAreGenres() throws IOException {
        Path file = file(4, frame24("TPE1", concat(latin1("A"), new byte[]{0}, "B".getBytes(StandardCharsets.ISO_8859_1))),
                frame24("TCON", latin1("13")), frame24("TDRC", latin1("2006-05-01")));
        Map<String, Object> tags = read(file, false);
        assertThat(tags.get("ARTIST")).isEqualTo(List.of("A", "B"));
        assertThat(tags).containsEntry("GENRE", "Pop").containsEntry("YEAR", "2006");
    }

    @Test
    void v22_framesAsTheirV24Equivalents() throws IOException {
        Path file = file(2, frame22("TT2", latin1("Old")), frame22("TP1", latin1("Someone")),
                frame22("PIC", concat(new byte[]{0}, "JPG".getBytes(StandardCharsets.ISO_8859_1), new byte[]{3, 0},
                        new byte[40])));
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            Map<String, Object> tags = Id3Tags.read(in, in.length(), false);
            assertThat(Id3Tags.cover(tags)).map(FileMetadata.Picture::length).contains(40L);
            Id3Tags.map(tags, false, false);
            assertThat(tags).containsEntry("TITLE", "Old").containsEntry("ARTIST", "Someone");
        }
    }

    @Test
    void theCoverOfTheLowestPictureType_commentsAsText() throws IOException {
        byte[] apic4 = concat(new byte[]{0}, "image/jpeg".getBytes(StandardCharsets.ISO_8859_1), new byte[]{0, 4, 0},
                new byte[50]);
        byte[] apic3 = concat(new byte[]{0}, "image/png".getBytes(StandardCharsets.ISO_8859_1), new byte[]{0, 3, 0},
                new byte[30]);
        byte[] comm = concat(new byte[]{0}, "eng".getBytes(StandardCharsets.ISO_8859_1),
                "desc".getBytes(StandardCharsets.ISO_8859_1), new byte[]{0}, "text".getBytes(StandardCharsets.ISO_8859_1));
        Path file = file(3, frame23("APIC", apic4), frame23("APIC", apic3), frame23("COMM", comm));
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            Map<String, Object> tags = Id3Tags.read(in, in.length(), false);
            Optional<FileMetadata.Picture> cover = Id3Tags.cover(tags);
            assertThat(cover).map(FileMetadata.Picture::length).contains(30L);
            assertThat(cover).map(FileMetadata.Picture::mimeType).contains("image/png");
            Id3Tags.map(tags, false, false);
            assertThat(tags.get("COMMENT")).isEqualTo(List.of("desc: text"));
        }
    }

    @Test
    void v1_alone_andV2Wins() throws IOException {
        byte[] v1 = new byte[128];
        v1[0] = 'T';
        v1[1] = 'A';
        v1[2] = 'G';
        System.arraycopy("Title v1".getBytes(StandardCharsets.ISO_8859_1), 0, v1, 3, 8);
        System.arraycopy("Artist v1  ".getBytes(StandardCharsets.ISO_8859_1), 0, v1, 33, 11);
        System.arraycopy("1999".getBytes(StandardCharsets.ISO_8859_1), 0, v1, 93, 4);
        v1[97 + 29] = 7; // ID3v1.1 track
        v1[127] = 17;    // Rock
        Path only = folder.resolve("v1.mp3");
        Files.write(only, concat(new byte[300], v1));
        Map<String, Object> tags = read(only, false);
        assertThat(tags).containsEntry("TITLE", "Title v1").containsEntry("ARTIST", "Artist v1")
                .containsEntry("YEAR", "1999").containsEntry("TRACKNUM", "7").containsEntry("GENRE", "Rock");

        Path both = folder.resolve("both.mp3");
        byte[] v2 = Files.readAllBytes(file(3, frame23("TIT2", latin1("Title v2"))));
        Files.write(both, concat(v2, v1));
        assertThat(read(both, false)).containsEntry("TITLE", "Title v2").containsEntry("ARTIST", "Artist v1");
    }

    @Test
    void theCommonPartOfReadTags() {
        TrackTags tags = new TrackTags.Builder().add("SET", "01/02").add("TITLE", "﻿Song\u0000")
                .add("MUSICBRAINZ_ARTIST_ID", "not an id")
                .add("MUSICBRAINZ_ALBUM_ID", "id: 6BB2D2D8-5AD2-4B4E-B2B1-0123456789AB").build();
        FileMetadata.Audio audio = new FileMetadata.Audio(1000, 128000, Optional.empty(), 44100, Optional.empty(),
                Optional.of(2), 0, 1000);
        TrackTags read = FileFormats.readTags(new FileMetadata(tags, audio, Optional.empty())).tags();
        assertThat(read.first("DISC")).contains("1");
        assertThat(read.first("DISCC")).contains("2");
        assertThat(read.first("TITLE")).contains("Song");
        assertThat(read.has("MUSICBRAINZ_ARTIST_ID")).isFalse();
        assertThat(read.first("MUSICBRAINZ_ALBUM_ID")).contains("6bb2d2d8-5ad2-4b4e-b2b1-0123456789ab");
    }

    /** An ID3v2 header: version, flags and the four size bytes as they are */
    private static byte[] header(int major, int flags, int... size) {
        return new byte[]{'I', 'D', '3', (byte) major, 0, (byte) flags,
                (byte) size[0], (byte) size[1], (byte) size[2], (byte) size[3]};
    }

    @Test
    void v2Size_theHeaderCheckOfTheFormats() {
        int syncsafe = (1 << 21) | (2 << 14) | (3 << 7) | 4;
        assertThat(Id3Tags.v2Size(header(3, 0, 1, 2, 3, 4))).isEqualTo(10L + syncsafe);
        // footer flag: 10 more
        assertThat(Id3Tags.v2Size(header(4, 0x10, 0, 0, 1, 0))).isEqualTo(10 + 128 + 10);
        // other flags do not matter here
        assertThat(Id3Tags.v2Size(header(3, 0x0f, 0, 0, 0, 5))).isEqualTo(15);
        // no tag: a version byte of 0xff, a size byte with the high bit, no "ID3"
        assertThat(Id3Tags.v2Size(header(0xff, 0, 0, 0, 0, 5))).isZero();
        assertThat(Id3Tags.v2Size(header(3, 0, 0, 0, 0x80, 5))).isZero();
        byte[] noTag = header(3, 0, 0, 0, 0, 5);
        noTag[2] = 'X';
        assertThat(Id3Tags.v2Size(noTag)).isZero();
    }

    @Test
    void skipV2_theCheckOfMonkeysAudioAndMusepack() throws IOException {
        assertThat(skipV2(concat(header(3, 0, 0, 0, 1, 0), new byte[200]))).isEqualTo(10 + 128);
        assertThat(skipV2(concat(header(4, 0x10, 0, 0, 0, 20), new byte[40]))).isEqualTo(10 + 20 + 10);
        // the version byte is not checked
        assertThat(skipV2(concat(header(0xff, 0, 0, 0, 0, 5), new byte[20]))).isEqualTo(15);
        // a tag it cannot read: one of the lowest flag bits, a size byte with the high bit
        assertThat(skipV2(concat(header(3, 0x01, 0, 0, 0, 5), new byte[20]))).isEqualTo(-1);
        assertThat(skipV2(concat(header(3, 0, 0x80, 0, 0, 5), new byte[20]))).isEqualTo(-1);
        // no tag
        assertThat(skipV2(concat("MAC ".getBytes(StandardCharsets.ISO_8859_1), new byte[40]))).isZero();
    }

    private long skipV2(byte[] content) throws IOException {
        Path file = Files.write(Files.createTempFile(folder, "skip", ".ape"), content);
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            return Id3Tags.skipV2(in);
        }
    }
}
