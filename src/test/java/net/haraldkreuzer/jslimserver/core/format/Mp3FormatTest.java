package net.haraldkreuzer.jslimserver.core.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Seeking in MP3 files like Audio::Scan mp3_find_frame, on generated files (silent MPEG-1 Layer III frames). */
class Mp3FormatTest {

    /** MPEG-1 Layer III, 128 kbit/s, 44.1 kHz, no padding, stereo: 144 * 128000 / 44100 = 417 bytes */
    private static final byte[] HEADER = {(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00};
    private static final int FRAME = 417;
    private static final int ID3 = 10;
    private static final int FRAMES = 2000;   // ~52 s

    @TempDir
    Path dir;

    /** An ID3 tag without frames, then the frames; the first frame may carry a Xing header with a TOC */
    private Path mp3(boolean xing) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0});
        for (int f = 0; f < FRAMES; f++) {
            byte[] frame = new byte[FRAME];
            System.arraycopy(HEADER, 0, frame, 0, 4);
            if (f == 0 && xing) {
                int p = 4 + 32;   // side info of MPEG-1 stereo
                System.arraycopy(new byte[]{'X', 'i', 'n', 'g', 0, 0, 0, 7}, 0, frame, p, 8);   // frames, bytes, toc
                writeInt(frame, p + 8, FRAMES);
                writeInt(frame, p + 12, FRAMES * FRAME);
                for (int i = 0; i < 100; i++) frame[p + 16 + i] = (byte) (i * 256 / 100);
            }
            out.write(frame);
        }
        Path file = dir.resolve(xing ? "vbr.mp3" : "cbr.mp3");
        Files.write(file, out.toByteArray());
        return file;
    }

    private static void writeInt(byte[] b, int at, int v) {
        b[at] = (byte) (v >> 24);
        b[at + 1] = (byte) (v >> 16);
        b[at + 2] = (byte) (v >> 8);
        b[at + 3] = (byte) v;
    }

    private static boolean isFrameStart(long offset) {
        return (offset - ID3) % FRAME == 0;
    }

    @Test
    void parseFindsTheAudioAfterTheId3Tag() throws IOException {
        Mp3Format.Info info = Mp3Format.parse(mp3(false));
        assertThat(info.audioOffset()).isEqualTo(ID3);
        assertThat(info.bitrate()).isEqualTo(128000);
        assertThat(info.xingToc()).isNull();
        assertThat(info.songLengthMs()).isBetween(52000L, 52300L);
    }

    @Test
    void cbrSeeksByTheBitrateToTheNextFrame() throws IOException {
        Path file = mp3(false);
        long offset = Mp3Format.findFrame(file, 10_000);

        // 128 kbit/s = 16 bytes per ms: 160000 bytes after the ID3 tag, then the next frame header
        assertThat(isFrameStart(offset)).isTrue();
        assertThat(offset).isBetween(ID3 + 160_000L, ID3 + 160_000L + FRAME);
    }

    @Test
    void vbrSeeksByTheXingTableOfContents() throws IOException {
        Path file = mp3(true);
        Mp3Format.Info info = Mp3Format.parse(file);
        assertThat(info.xingToc()).hasSize(100);

        long offset = Mp3Format.findFrame(file, info.songLengthMs() / 2);

        // toc[50] = 128 of 256 → half of the stream bytes
        long expected = ID3 + (long) FRAMES * FRAME / 2;
        assertThat(isFrameStart(offset)).isTrue();
        assertThat(offset).isBetween(expected - FRAME, expected + FRAME);
    }

    @Test
    void beyondTheEndThereIsNoFrame() throws IOException {
        assertThat(Mp3Format.findFrame(mp3(false), 3_600_000)).isEqualTo(-1);
    }

    @Test
    void theSecondFrameEndsTheInitialBlock() throws IOException {
        assertThat(Mp3Format.findFrameAfter(mp3(true), ID3 + 1)).isEqualTo(ID3 + FRAME);
    }

    @Test
    void streamRangeFromTheMiddleSendsTheFirstFrameFirst() throws IOException {
        Path file = mp3(true);
        StreamRange range = AudioFormats.streamRange(file, 20_000L, null);

        assertThat(range.headerStart()).isEqualTo(ID3);
        assertThat(range.headerEnd()).isEqualTo(ID3 + FRAME);
        assertThat(isFrameStart(range.start())).isTrue();
        assertThat(range.end()).isEqualTo(-1);
    }

    @Test
    void streamRangeFromTheStartIsTheWholeFile() throws IOException {
        StreamRange range = AudioFormats.streamRange(mp3(false), 0L, null);
        assertThat(range.hasHeader()).isFalse();
        assertThat(range.start()).isZero();
    }

    @Test
    void canSeekByExtension() {
        assertThat(AudioFormats.canSeek("file:///C:/Music/a%20b.MP3")).isTrue();
        assertThat(AudioFormats.canSeek("file:///music/x.flac")).isTrue();
        assertThat(AudioFormats.canSeek("file:///music/x.m4a")).isFalse();
        assertThat(AudioFormats.canSeek("file:///music.dir/noext")).isFalse();
    }
}
