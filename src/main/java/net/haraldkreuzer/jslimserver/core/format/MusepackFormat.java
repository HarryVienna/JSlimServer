package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Musepack, .mpc (Perl: Slim::Formats::Musepack getTag; Audio::Scan 1.02 src/mpc.c get_mpcfileinfo,
 * _mpc_read_header_sv7, _mpc_read_header_sv8 — as bundled with LMS 8.3.0): the stream header of SV7 (MP+) or SV8
 * (MPCK), the APE tag at the end.
 */
public final class MusepackFormat {

    private static final int[] SAMPLE_FREQS = {44100, 48000, 37800, 32000};

    private MusepackFormat() {
    }

    /** Perl: Musepack getTag — empty without a length; no sample size, not VBR */
    public static Optional<FileMetadata> read(Path file, boolean withCover) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            long headerPosition = Id3Tags.skipV2(in);
            if (headerPosition < 0 || headerPosition + 128 > fileSize) return Optional.empty();
            ByteBuffer b = read(in, headerPosition, Math.min(1024, fileSize - headerPosition));
            // Perl: the offset of the audio — 6 * 4 bytes after the header, for both versions
            long tagOffset = headerPosition + 6 * 4;
            int sampleFreq;
            int channels;
            long pcmSamples = 0;
            long frames = 0;
            byte[] a = b.array();
            if (a[0] == 'M' && a[1] == 'P' && a[2] == '+') {
                int streamVersion = a[3] & 0xff;
                if ((streamVersion & 15) != 7 || streamVersion > 0x71) return Optional.empty();
                b.position(4);
                frames = b.getInt() & 0xFFFFFFFFL;
                sampleFreq = SAMPLE_FREQS[a[8 + 2] & 0x3];
                channels = 2;
            } else if (a[0] == 'M' && a[1] == 'P' && a[2] == 'C' && a[3] == 'K') {
                b.position(4);
                sampleFreq = 0;
                channels = 0;
                // scan all blocks until audio
                while (b.remaining() >= 3 && !(b.get(b.position()) == 'A' && b.get(b.position() + 1) == 'P')) {
                    char t0 = (char) b.get();
                    char t1 = (char) b.get();
                    long size = varSize(b) - 3; // as Audio::Scan: one byte assumed for the size
                    if (size < 0 || size > b.remaining()) break;
                    if (t0 == 'S' && t1 == 'H') {
                        b.position(b.position() + 4); // CRC
                        b.get(); // stream version
                        pcmSamples = varSize(b);
                        varSize(b); // beginning silence
                        int f0 = b.get() & 0xff;
                        int f1 = b.get() & 0xff;
                        sampleFreq = SAMPLE_FREQS[(f0 & 0xE0) >> 5];
                        channels = ((f1 & 0xF0) >> 4) + 1;
                    } else if (t0 == 'R' && t1 == 'G') {
                        if (b.get() != 1) b.position((int) (b.position() + size - 1));
                        else b.position(b.position() + 8);
                    } else if (t0 == 'E' && t1 == 'I') {
                        b.position(b.position() + 4);
                    } else {
                        break;
                    }
                }
            } else {
                return Optional.empty();
            }
            // estimation, exact value needs too much time
            if (pcmSamples == 0) pcmSamples = 1152 * frames - 576;
            if (sampleFreq == 0) return Optional.empty();
            double totalSeconds = pcmSamples * 1.0 / sampleFreq;
            long songLengthMs = (long) (totalSeconds * 1000) & 0xFFFFFFFFL;
            if (songLengthMs <= 0) return Optional.empty();
            long bitrate = (long) (8 * (double) (fileSize - tagOffset) / totalSeconds) & 0xFFFFFFFFL;

            Map<String, Object> tags = ApeTags.read(in, withCover);
            Optional<FileMetadata.Picture> cover = ApeTags.map(tags);
            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            FileMetadata.Audio audio = new FileMetadata.Audio(songLengthMs, bitrate, Optional.empty(), sampleFreq,
                    Optional.empty(), Optional.of(channels), tagOffset, fileSize);
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    /** Perl: _mpc_bits_get_size — 7 bits per byte, the high bit: more */
    private static long varSize(ByteBuffer b) {
        long size = 0;
        int c;
        do {
            c = b.get() & 0xff;
            size = (size << 7) | (c & 0x7F);
        } while ((c & 0x80) != 0 && b.hasRemaining());
        return size;
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length) throws IOException {
        byte[] data = new byte[(int) Math.max(0, length)];
        in.seek(offset);
        in.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }
}
