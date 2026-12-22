package net.haraldkreuzer.jslimserver.core.format;

import net.haraldkreuzer.jslimserver.TestFlac;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static net.haraldkreuzer.jslimserver.TestFlac.block;
import static net.haraldkreuzer.jslimserver.TestFlac.comments;
import static net.haraldkreuzer.jslimserver.TestFlac.picture;
import static net.haraldkreuzer.jslimserver.TestFlac.streaminfo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * FLAC as the LMS scanner reads it (Perl: Slim::Formats::FLAC getTag; Audio::Scan flac.c, ogg.c) — on files built
 * here: STREAMINFO, Vorbis comments, pictures, then some audio bytes
 */
class FlacFormatTest {

    @TempDir
    Path folder;

    private Path flac(byte[]... blocks) throws IOException {
        Path file = folder.resolve("test.flac");
        Files.write(file, TestFlac.file(blocks));
        return file;
    }

    @Test
    void theAudioValues_asAudioScan() throws IOException {
        Path file = flac(block(0, false, streaminfo(441000)), block(4, true, comments("TITLE=x")));
        FileMetadata.Audio audio = FlacFormat.read(file, false).orElseThrow().audio();
        assertThat(audio.songLengthMs()).isEqualTo(10000);
        assertThat(audio.samplerate()).isEqualTo(44100);
        assertThat(audio.channels()).contains(2);
        assertThat(audio.samplesize()).contains(16);
        assertThat(audio.vbrScale()).contains(1);
        // _bitrate: the audio bytes after the metadata over the length
        assertThat(audio.audioOffset()).isEqualTo(4 + 38 + 4 + comments("TITLE=x").length);
        assertThat(audio.bitrate()).isEqualTo((long) (10000 * 1.0 / 10000 * 8000));
    }

    @Test
    void theTagsUnderPerlsNames() throws IOException {
        Path file = flac(block(0, false, streaminfo(44100)), block(4, true, comments(
                "title=Song", "TrackNumber=3", "DISCNUMBER=1", "DISCTOTAL=2", "Album Artist=The Band",
                "DATE=2006-05-01", "GENRE=Rock", "GENRE=Indie", "MUSICBRAINZ_ARTISTID=abc", "no equals sign")));
        TrackTags tags = FlacFormat.read(file, false).orElseThrow().tags();
        assertThat(tags.first("TITLE")).contains("Song");
        assertThat(tags.first("TRACKNUM")).contains("3");
        assertThat(tags.first("DISC")).contains("1");
        assertThat(tags.first("DISCC")).contains("2");
        assertThat(tags.first("ALBUMARTIST")).contains("The Band");
        assertThat(tags.first("YEAR")).contains("2006");
        assertThat(tags.all("GENRE")).containsExactly("Rock", "Indie");
        assertThat(tags.first("MUSICBRAINZ_ARTIST_ID")).contains("abc");
        assertThat(tags.has("TRACKNUMBER")).isFalse();
        assertThat(tags.first("VENDOR")).contains("test");
    }

    @Test
    void theYearOfTheEarliestDate_orTheDateAsItIs() {
        TrackTags.Builder tags = new TrackTags.Builder().add("DATE", "2010").add("DATE", "1999-12");
        FlacFormat.doTagMapping(tags);
        assertThat(tags.get("YEAR")).containsExactly("1999");
        TrackTags.Builder odd = new TrackTags.Builder().add("DATE", "spring");
        FlacFormat.doTagMapping(odd);
        assertThat(odd.get("YEAR")).containsExactly("spring");
        TrackTags.Builder both = new TrackTags.Builder().add("DATE", "2001").add("ORIGINALYEAR", "1970");
        FlacFormat.doTagMapping(both);
        assertThat(both.get("YEAR")).containsExactly("1970");
    }

    @Test
    void theFrontCoverFirst_elseTheLowestType() throws IOException {
        Path file = flac(block(0, false, streaminfo(44100)), block(6, false, picture(4, 100)),
                block(6, false, picture(3, 200)), block(6, true, picture(3, 300)));
        FileMetadata metadata = FlacFormat.read(file, false).orElseThrow();
        assertThat(metadata.cover()).map(FileMetadata.Picture::length).contains(200L);
        assertThat(metadata.cover().orElseThrow().data()).isEmpty();
        assertThat(FlacFormat.read(file, true).orElseThrow().cover().orElseThrow().data()).isPresent();

        Path other = flac(block(0, false, streaminfo(44100)), block(6, false, picture(5, 100)),
                block(6, true, picture(1, 50)));
        assertThat(FlacFormat.read(other, false).orElseThrow().cover()).map(FileMetadata.Picture::length)
                .contains(50L);
    }

    @Test
    void picturesInTheComments() throws IOException {
        String block = Base64.getEncoder().encodeToString(picture(3, 70));
        Path file = flac(block(0, false, streaminfo(44100)),
                block(4, true, comments("METADATA_BLOCK_PICTURE=" + block)));
        assertThat(FlacFormat.read(file, false).orElseThrow().cover()).map(FileMetadata.Picture::length).contains(70L);

        // COVERART: without reading artwork its length is the base64 text's (Perl: AUDIO_SCAN_NO_ARTWORK)
        String coverart = Base64.getEncoder().encodeToString(new byte[30]);
        Path jriver = flac(block(0, false, streaminfo(44100)), block(4, true, comments("COVERART=" + coverart)));
        assertThat(FlacFormat.read(jriver, false).orElseThrow().cover()).map(FileMetadata.Picture::length)
                .contains((long) coverart.length());
    }

    @Test
    void noFlac_orNoSampleRate_nothing() throws IOException {
        Path text = folder.resolve("x.flac");
        Files.writeString(text, "not a flac file at all");
        assertThat(FlacFormat.read(text, false)).isEmpty();
        Path noRate = flac(block(0, true, new byte[34]));
        assertThat(FlacFormat.read(noRate, false)).isEmpty();
    }

    @Test
    void anId3TagBeforeTheFlacData_isSkipped() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, 20});
        out.writeBytes(new byte[20]);
        out.writeBytes("fLaC".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(block(0, true, streaminfo(44100)));
        out.writeBytes(new byte[100]);
        Path file = folder.resolve("id3.flac");
        Files.write(file, out.toByteArray());
        Optional<FileMetadata> metadata = FlacFormat.read(file, false);
        assertThat(metadata).isPresent();
        assertThat(metadata.get().audio().audioOffset()).isEqualTo(30 + 4 + 38);
        assertThat(List.of(metadata.get().audio().songLengthMs())).containsExactly(1000L);
    }

    // --- findFrame: the frame of a time, without SEEKTABLE (Perl: findFrameBoundaries — Audio::Scan find_frame) ---

    private static final int FRAMES = 300, FRAME_BYTES = 1000, BLOCK = 4096;

    /** A frame header: fixed blocksize 4096, 44.1 kHz, stereo, 16 bits, the frame number UTF-8 coded, its CRC-8 */
    private static byte[] frameHeader(int number) {
        ByteArrayOutputStream h = new ByteArrayOutputStream();
        h.write(0xFF);
        h.write(0xF8);
        h.write((12 << 4) | 9);
        h.write((1 << 4) | (4 << 1));
        if (number < 0x80) {
            h.write(number);
        } else {
            h.write(0xC0 | (number >> 6));
            h.write(0x80 | (number & 0x3F));
        }
        int crc = 0;
        for (byte b : h.toByteArray()) {
            crc ^= b & 0xFF;
            for (int bit = 0; bit < 8; bit++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x07) & 0xFF : (crc << 1) & 0xFF;
        }
        h.write(crc);
        return h.toByteArray();
    }

    private long firstFrame;

    /** STREAMINFO and Vorbis comments only (as the Volta rip from EAC), then FRAMES frames of FRAME_BYTES bytes */
    private Path flacWithFrames() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("fLaC".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(block(0, false, streaminfo((long) FRAMES * BLOCK)));
        out.writeBytes(block(4, true, comments("TITLE=x")));
        firstFrame = out.size();
        for (int n = 0; n < FRAMES; n++) {
            byte[] frame = new byte[FRAME_BYTES];
            byte[] header = frameHeader(n);
            System.arraycopy(header, 0, frame, 0, header.length);
            for (int i = header.length; i < FRAME_BYTES; i++) frame[i] = (byte) (i % 200);
            // a sync code in the audio data with a wrong CRC is no frame
            frame[500] = (byte) 0xFF;
            frame[501] = (byte) 0xF8;
            out.writeBytes(frame);
        }
        Path file = folder.resolve("frames.flac");
        Files.write(file, out.toByteArray());
        return file;
    }

    private long frameAt(int n) {
        return firstFrame + (long) n * FRAME_BYTES;
    }

    @Test
    void findFrame_withoutSeektable_theFrameHoldingTheTime() throws IOException {
        Path file = flacWithFrames();
        assertThat(FlacFormat.findFrame(file, 0)).isEqualTo(frameAt(0));
        // 1000 ms = sample 44100 → frame 10 (40960..45055)
        assertThat(FlacFormat.findFrame(file, 1000)).isEqualTo(frameAt(10));
        // 20000 ms = sample 882000 → frame 215 (two-byte frame number)
        assertThat(FlacFormat.findFrame(file, 20000)).isEqualTo(frameAt(215));
        for (int n : new int[]{1, 127, 128, 200, 299}) {
            long ms = ((long) n * BLOCK * 1000 + 44099) / 44100; // the first ms inside frame n
            assertThat(FlacFormat.findFrame(file, ms)).as("frame %d", n).isEqualTo(frameAt(n));
        }
    }

    @Test
    void findFrame_pastTheEnd_theLastFrame_noFlac_minusOne() throws IOException {
        Path file = flacWithFrames();
        assertThat(FlacFormat.findFrame(file, 3_600_000)).isEqualTo(frameAt(FRAMES - 1));
        Path text = folder.resolve("x.flac");
        Files.writeString(text, "not a flac file at all");
        assertThat(FlacFormat.findFrame(text, 1000)).isEqualTo(-1);
    }

    @Test
    void aCueTrackFromTheStart_endsAtItsLastFrame_notAtTheHeader() throws IOException {
        // Björk – Volta: track 1 got only the 146 header bytes when the file had no SEEKTABLE
        Path file = flacWithFrames();
        StreamRange track1 = AudioFormats.streamRange(file, 0L, 10_000L);
        assertThat(track1.start()).isZero();
        assertThat(track1.end()).isEqualTo(frameAt(107)); // 10000 ms = sample 441000 → frame 107
        StreamRange track2 = AudioFormats.streamRange(file, 10_000L, null);
        assertThat(track2.start()).isEqualTo(frameAt(107));
        assertThat(track2.headerEnd()).isEqualTo(firstFrame);
    }
}
