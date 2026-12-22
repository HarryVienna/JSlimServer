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
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ogg Vorbis and Ogg Opus as the LMS scanner reads them (Perl: Slim::Formats::Ogg getTag; Audio::Scan ogg.c, opus.c)
 * — on files built here: the header pages, an audio page, a last page with the granule position. The parser does not
 * check the page CRC (Audio::Scan neither), so the pages carry none.
 */
class OggFormatTest {

    private static final int SERIAL = 0x1234;

    @TempDir
    Path folder;

    /** A page: header type (2 first, 1 continued), granule position, the data laced into segments */
    private static byte[] page(int headerType, long granule, int sequence, byte[] data) {
        int full = data.length / 255;
        int segments = full + 1;
        ByteBuffer b = ByteBuffer.allocate(27 + segments + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("OggS".getBytes(StandardCharsets.US_ASCII)).put((byte) 0).put((byte) headerType);
        b.putLong(granule).putInt(SERIAL).putInt(sequence).putInt(0).put((byte) segments);
        for (int i = 0; i < full; i++) b.put((byte) 255);
        b.put((byte) (data.length % 255));
        b.put(data);
        return b.array();
    }

    /** The comments: vendor, count, each "NAME=value" (as in a FLAC VORBIS_COMMENT block) */
    private static byte[] comments(String... comments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] vendor = "test".getBytes(StandardCharsets.UTF_8);
        out.writeBytes(le32(vendor.length));
        out.writeBytes(vendor);
        out.writeBytes(le32(comments.length));
        for (String c : comments) {
            byte[] bytes = c.getBytes(StandardCharsets.UTF_8);
            out.writeBytes(le32(bytes.length));
            out.writeBytes(bytes);
        }
        return out.toByteArray();
    }

    private static byte[] le32(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    /**
     * Vorbis: identification header (44.1 kHz, stereo, bitrates upper/nominal/lower, blocksize_0 4096 as the parser
     * reads it), comment header, an audio page of 10000 bytes, the last page at 3 s
     */
    private static byte[] vorbis(int upper, int nominal, int lower, String... tags) {
        ByteBuffer id = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
        id.put((byte) 1).put("vorbis".getBytes(StandardCharsets.US_ASCII)).putInt(0).put((byte) 2).putInt(44100);
        id.putInt(upper).putInt(nominal).putInt(lower).put((byte) 0xB8).put((byte) 1);
        byte[] comment = concat(new byte[]{3}, "vorbis".getBytes(StandardCharsets.US_ASCII), comments(tags),
                new byte[]{1});
        return concat(page(2, 0, 0, id.array()), page(0, 0, 1, comment), page(0, 1000, 2, new byte[10000]),
                page(4, 3 * 44100, 3, new byte[100]));
    }

    private Path write(String name, byte[] content) throws IOException {
        return Files.write(folder.resolve(name), content);
    }

    @Test
    void vorbis_theIdentificationHeader_theComments_theLengthFromTheLastPage() throws IOException {
        byte[] content = vorbis(160000, 128000, 96000, "TITLE=Ogg Title", "ARTIST=Ogg Artist",
                "TRACKNUMBER=3", "DATE=2004-05-06", "ALBUM ARTIST=Album Artist");
        Optional<FileMetadata> read = OggFormat.read(write("a.ogg", content), false, false);

        assertThat(read).isPresent();
        TrackTags tags = read.get().tags();
        assertThat(tags.first("TITLE")).contains("Ogg Title");
        assertThat(tags.first("ARTIST")).contains("Ogg Artist");
        // Perl: %tagMapping, the year from the date
        assertThat(tags.first("TRACKNUM")).contains("3");
        assertThat(tags.first("YEAR")).contains("2004");
        assertThat(tags.first("ALBUMARTIST")).contains("Album Artist");
        FileMetadata.Audio audio = read.get().audio();
        assertThat(audio.songLengthMs()).isEqualTo(3000);
        assertThat(audio.samplerate()).isEqualTo(44100);
        assertThat(audio.channels()).contains(2);
        // upper and lower differ: VBR
        assertThat(audio.vbrScale()).contains(1);
        // the average over the audio pages: from the first audio page to the end of the file
        long audioSize = content.length - (27 + 1 + 30) - (27 + 1 + 1 + 7 + comments("TITLE=Ogg Title",
                "ARTIST=Ogg Artist", "TRACKNUMBER=3", "DATE=2004-05-06", "ALBUM ARTIST=Album Artist").length);
        assertThat(audio.bitrate()).isEqualTo((long) (audioSize * 1.0 / 3000 * 8000));
    }

    @Test
    void theOriginalYearWinsOverTheDate_aYearOverBoth() throws IOException {
        assertThat(year("DATE=2015-01-01", "ORIGINALDATE=1973-03-01", "ORIGINALYEAR=1972")).contains("1972");
        assertThat(year("DATE=2015-01-01", "ORIGINALDATE=1973-03-01")).contains("1973");
        assertThat(year("DATE=2015-01-01", "ORIGINALYEAR=1972", "YEAR=1980")).contains("1980");
    }

    private Optional<String> year(String... tags) throws IOException {
        return OggFormat.read(write("year.ogg", vorbis(128000, 128000, 128000, tags)), false, false)
                .orElseThrow().tags().first("YEAR");
    }

    @Test
    void vorbis_sameBitrates_noVbr() throws IOException {
        Optional<FileMetadata> read = OggFormat.read(write("cbr.ogg", vorbis(128000, 128000, 128000, "TITLE=x")),
                false, false);
        assertThat(read).isPresent();
        assertThat(read.get().audio().vbrScale()).contains(0);
    }

    @Test
    void anId3TagInFront_isSkipped() throws IOException {
        byte[] id3 = concat(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, 20}, new byte[20]);
        Optional<FileMetadata> read = OggFormat.read(write("id3.ogg", concat(id3,
                vorbis(160000, 128000, 96000, "TITLE=Behind ID3"))), false, false);
        assertThat(read).isPresent();
        assertThat(read.get().tags().first("TITLE")).contains("Behind ID3");
        assertThat(read.get().audio().songLengthMs()).isEqualTo(3000);
    }

    @Test
    void opus_theHead_theTags_theLengthLessThePreSkip() throws IOException {
        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 2).putShort((short) 312);
        head.putInt(44100).putShort((short) 0).put((byte) 0);
        byte[] tags = concat("OpusTags".getBytes(StandardCharsets.US_ASCII),
                comments("TITLE=Opus Title", "DISCNUMBER=2"));
        byte[] content = concat(page(2, 0, 0, head.array()), page(0, 0, 1, tags), page(0, 960, 2, new byte[2000]),
                page(4, 3 * 48000 + 312, 3, new byte[100]));

        Optional<FileMetadata> read = OggFormat.read(write("a.opus", content), true, false);

        assertThat(read).isPresent();
        assertThat(read.get().tags().first("TITLE")).contains("Opus Title");
        assertThat(read.get().tags().first("DISC")).contains("2");
        FileMetadata.Audio audio = read.get().audio();
        // Opus only supports 48 kHz, whatever the head says it was made from
        assertThat(audio.samplerate()).isEqualTo(48000);
        assertThat(audio.songLengthMs()).isEqualTo(3000);
        assertThat(audio.channels()).contains(2);
        assertThat(audio.vbrScale()).contains(0);
    }

    @Test
    void noOggPage_orNoLength_isNoTrack() throws IOException {
        assertThat(OggFormat.read(write("text.ogg", "not an ogg file at all".getBytes(StandardCharsets.US_ASCII)),
                false, false)).isEmpty();
        // headers only: no granule position and no nominal bitrate
        ByteBuffer id = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
        id.put((byte) 1).put("vorbis".getBytes(StandardCharsets.US_ASCII)).putInt(0).put((byte) 2).putInt(44100);
        id.putInt(0).putInt(0).putInt(0).put((byte) 0xB8).put((byte) 1);
        assertThat(OggFormat.read(write("empty.ogg", page(2, 0, 0, id.array())), false, false)).isEmpty();
    }
}
