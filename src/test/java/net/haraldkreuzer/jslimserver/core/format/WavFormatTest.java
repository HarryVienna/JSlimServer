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

/** WAV and AIFF as the LMS scanner reads them (Perl: Slim::Formats::Wav, ::AIFF; Audio::Scan wav.c) */
class WavFormatTest {

    @TempDir
    Path folder;

    private static byte[] chunkLe(String id, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(8 + data.length + data.length % 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put(id.getBytes(StandardCharsets.ISO_8859_1)).putInt(data.length).put(data);
        return b.array();
    }

    private static byte[] chunkBe(String id, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(8 + data.length + data.length % 2);
        b.put(id.getBytes(StandardCharsets.ISO_8859_1)).putInt(data.length).put(data);
        return b.array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    @Test
    void wav_theLengthFromTheDataChunk_theInfoTags() throws IOException {
        ByteBuffer fmt = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        fmt.putShort((short) 1).putShort((short) 2).putInt(44100).putInt(44100 * 4).putShort((short) 4)
                .putShort((short) 16);
        byte[] info = concat("INFO".getBytes(StandardCharsets.ISO_8859_1),
                chunkLe("INAM", "Song\0".getBytes(StandardCharsets.ISO_8859_1)),
                chunkLe("IART", "Artist".getBytes(StandardCharsets.ISO_8859_1)),
                chunkLe("ICRD", "2004-05-06".getBytes(StandardCharsets.ISO_8859_1)));
        byte[] body = concat("WAVE".getBytes(StandardCharsets.ISO_8859_1), chunkLe("fmt ", fmt.array()),
                chunkLe("LIST", info), chunkLe("data", new byte[44100 * 4 * 2]));
        Path file = folder.resolve("t.wav");
        Files.write(file, concat(chunkLe("RIFF", body)));
        FileMetadata metadata = WavFormat.read(file, new FileFormats.Options(false), false).orElseThrow();
        assertThat(metadata.audio().songLengthMs()).isEqualTo(2000);
        assertThat(metadata.audio().bitrate()).isEqualTo(1411200);
        assertThat(metadata.audio().samplesize()).contains(16);
        assertThat(metadata.tags().first("TITLE")).contains("Song");
        assertThat(metadata.tags().first("ARTIST")).contains("Artist");
        // the date as it is: _preCheckAttributes keeps only a YEAR of digits
        assertThat(metadata.tags().first("YEAR")).contains("2004-05-06");
    }

    @Test
    void aiff_theSampleRateAsAnExtendedFloat() throws IOException {
        // 44100 as an 80-bit IEEE extended float: 0x400E AC44 0000 0000 0000
        byte[] rate = {0x40, 0x0E, (byte) 0xAC, 0x44, 0, 0, 0, 0, 0, 0};
        ByteBuffer comm = ByteBuffer.allocate(18);
        comm.putShort((short) 2).putInt(88200).putShort((short) 16).put(rate);
        byte[] ssnd = new byte[8 + 100];
        byte[] body = concat("AIFF".getBytes(StandardCharsets.ISO_8859_1), chunkBe("COMM", comm.array()),
                chunkBe("SSND", ssnd));
        Path file = folder.resolve("t.aif");
        Files.write(file, chunkBe("FORM", body));
        FileMetadata metadata = WavFormat.read(file, new FileFormats.Options(false), false).orElseThrow();
        assertThat(metadata.audio().samplerate()).isEqualTo(44100);
        assertThat(metadata.audio().songLengthMs()).isEqualTo(2000);
        assertThat(metadata.audio().channels()).contains(2);
        assertThat(WavFormat.ieeeExtended(rate, 0)).isEqualTo(44100.0);
    }

    @Test
    void wavSamples_theDataChunk_notTheChunksAfterIt() throws IOException {
        // Perl: audio_offset 44 + 8 (a LIST before data), audio_size the data chunk; a LIST chunk follows the samples
        byte[] list = chunkLe("LIST", "INFOjunk".getBytes(StandardCharsets.ISO_8859_1));
        byte[] body = concat("WAVE".getBytes(StandardCharsets.ISO_8859_1), chunkLe("fmt ", new byte[16]), list,
                chunkLe("data", new byte[400]), list);
        Path file = folder.resolve("s.wav");
        Files.write(file, chunkLe("RIFF", body));
        long dataOffset = 12 + 24 + list.length + 8;
        assertThat(WavFormat.samples(file)).contains(new WavFormat.Samples(dataOffset, 400));

        // a CUE slice from the middle keeps its bytes, the whole file only its samples
        assertThat(AudioFormats.withoutHeader(file, StreamRange.whole()))
                .isEqualTo(new StreamRange(0, 0, dataOffset, dataOffset + 400));
        assertThat(AudioFormats.withoutHeader(file, new StreamRange(0, 0, dataOffset + 100, dataOffset + 200)))
                .isEqualTo(new StreamRange(0, 0, dataOffset + 100, dataOffset + 200));
        // the first CUE track starts at 0, the last ends at the end of the file
        assertThat(AudioFormats.withoutHeader(file, new StreamRange(0, 0, 0, dataOffset + 200)))
                .isEqualTo(new StreamRange(0, 0, dataOffset, dataOffset + 200));
        assertThat(AudioFormats.withoutHeader(file, new StreamRange(0, 0, dataOffset + 300, -1)))
                .isEqualTo(new StreamRange(0, 0, dataOffset + 300, dataOffset + 400));
    }

    @Test
    void wavSamples_aDataChunkLongerThanTheFile_endsWithTheFile() throws IOException {
        ByteBuffer data = ByteBuffer.allocate(8 + 100).order(ByteOrder.LITTLE_ENDIAN);
        data.put("data".getBytes(StandardCharsets.ISO_8859_1)).putInt(1_000_000);
        byte[] body = concat("WAVE".getBytes(StandardCharsets.ISO_8859_1), chunkLe("fmt ", new byte[16]), data.array());
        Path file = folder.resolve("cut.wav");
        Files.write(file, chunkLe("RIFF", body));
        assertThat(WavFormat.samples(file)).contains(new WavFormat.Samples(44, 100));
    }

    @Test
    void aiffSamples_theSsndChunkAfterItsOffsetAndBlockSize() throws IOException {
        // Perl: audio_offset = SSND data + 8 + offset, audio_size = chunk size - 8 - offset
        ByteBuffer ssnd = ByteBuffer.allocate(8 + 4 + 100);
        ssnd.putInt(4).putInt(0);
        byte[] body = concat("AIFF".getBytes(StandardCharsets.ISO_8859_1), chunkBe("COMM", new byte[18]),
                chunkBe("SSND", ssnd.array()));
        Path file = folder.resolve("s.aif");
        Files.write(file, chunkBe("FORM", body));
        long ssndData = 12 + 26 + 8;
        assertThat(WavFormat.samples(file)).contains(new WavFormat.Samples(ssndData + 8 + 4, 100));
    }

    @Test
    void samples_noneInAnotherFormat() throws IOException {
        Path file = folder.resolve("x.flac");
        Files.write(file, "fLaC0000000000000000".getBytes(StandardCharsets.ISO_8859_1));
        assertThat(WavFormat.samples(file)).isEmpty();
    }
}
