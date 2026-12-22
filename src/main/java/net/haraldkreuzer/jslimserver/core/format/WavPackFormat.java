package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * WavPack (Perl: Slim::Formats::WavPack getTag; Audio::Scan 1.02 src/wavpack.c _wavpack_parse, _wavpack_parse_block,
 * _wavpack_parse_old — as bundled with LMS 8.3.0): the first block with samples, its sample rate and channel
 * sub-blocks, DSD; the APE tag at the end.
 */
public final class WavPackFormat {

    private static final int[] SAMPLE_RATES = {6000, 8000, 9600, 11025, 12000, 16000, 22050, 24000, 32000, 44100,
            48000, 64000, 88200, 96000, 192000};
    private static final int ID_LARGE = 0x80, ID_ODD_SIZE = 0x40, ID_WV_BITSTREAM = 0xa, ID_CHANNEL_INFO = 0xd,
            ID_DSD_BLOCK = 0xe, ID_SAMPLE_RATE = 0x27;

    private WavPackFormat() {
    }

    /** What the blocks tell (Perl: the info hash of Audio::Scan) */
    private static final class Info {
        int samplerate, channels, bitsPerSample;
        long songLengthMs, bitrate;
    }

    /** Perl: WavPack getTag — empty without a length */
    public static Optional<FileMetadata> read(Path file, boolean withCover) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            Info info = new Info();
            long offset = 0;
            long audioOffset = 0; // the junk before the blocks (Perl: audio_offset)
            boolean done = false;
            for (int blocks = 0; !done && blocks < 1000; blocks++) {
                if (offset + 32 > fileSize) return Optional.empty();
                ByteBuffer head = read(in, offset, 32);
                // If first byte is 'R', assume old version
                if (head.get(0) == 'R') {
                    if (!old(in, fileSize, info)) return Optional.empty();
                    break;
                }
                // May need to read past some junk before wvpk header
                long found = find(in, offset, fileSize);
                if (found < 0) return Optional.empty();
                audioOffset += found - offset;
                offset = found;
                long next = block(in, offset, audioOffset, fileSize, info);
                if (next < 0) done = true;
                else offset = next;
            }
            if (info.songLengthMs <= 0) return Optional.empty();

            Map<String, Object> tags = ApeTags.read(in, withCover);
            Optional<FileMetadata.Picture> cover = ApeTags.map(tags);
            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            // Perl: WAVPACKDSD — readTags makes the type wvpx
            if (info.bitsPerSample == 1) builder.set("CONTENT_TYPE", List.of("wvpx"));
            FileMetadata.Audio audio = new FileMetadata.Audio(info.songLengthMs, info.bitrate, Optional.of(1),
                    info.samplerate, Optional.of(info.bitsPerSample), Optional.of(info.channels), audioOffset, fileSize);
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    private static long find(RandomAccessFile in, long offset, long fileSize) throws IOException {
        byte[] buf = new byte[65536];
        while (offset + 4 <= fileSize) {
            in.seek(offset);
            int read = in.read(buf);
            if (read < 4) return -1;
            for (int i = 0; i + 4 <= read; i++) {
                if (buf[i] == 'w' && buf[i + 1] == 'v' && buf[i + 2] == 'p' && buf[i + 3] == 'k') return offset + i;
            }
            offset += read - 3;
        }
        return -1;
    }

    /**
     * Perl: _wavpack_parse_block — the values of a block; -1 when it was the one (done), else where the next block
     * starts (a block without samples)
     */
    private static long block(RandomAccessFile in, long offset, long audioOffset, long fileSize, Info info) throws IOException {
        ByteBuffer h = read(in, offset, 32);
        h.position(4);
        long ckSize = h.getInt() & 0xFFFFFFFFL;
        int version = h.getShort() & 0xffff;
        h.get();
        h.get();
        long totalSamples = h.getInt() & 0xFFFFFFFFL;
        h.getInt(); // block index
        long blockSamples = h.getInt() & 0xFFFFFFFFL;
        int flags = h.getInt();
        // Perl: a block before version 4 is not read (its comment: the 'R' check does not catch the old version)
        if (version < 0x4) return -1;
        info.bitsPerSample = 8 * ((flags & 0x3) + 1);
        // samplerate, may be overridden by a later ID_SAMPLE_RATE metadata block
        int samplerateIndex = (flags & 0x7800000) >> 23;
        info.samplerate = samplerateIndex < 0xF ? SAMPLE_RATES[samplerateIndex] : 44100;
        // Channels, may be overridden by a later ID_CHANNEL_INFO metadata block
        info.channels = (flags & 0x4) != 0 ? 1 : 2;
        int remaining = (int) ((ckSize - 24) & 0xffff); // ckSize is 8 less than the block size
        long pos = offset + 32;
        // If block_samples is 0, we need to skip to the next block
        if (blockSamples == 0) return pos + remaining;

        while (remaining > 0 && remaining <= 0xffff) {
            if (pos + 4 > fileSize) return -1;
            ByteBuffer s = read(in, pos, Math.min(fileSize - pos, 8));
            int id = s.get() & 0xff;
            pos++;
            remaining--;
            int size;
            // Size is in words
            if ((id & ID_LARGE) != 0) {
                id &= ~ID_LARGE;
                size = ((s.get() & 0xff) | (s.get() & 0xff) << 8 | (s.get() & 0xff) << 16) << 1;
                pos += 3;
                remaining -= 3;
            } else {
                size = (s.get() & 0xff) << 1;
                pos++;
                remaining--;
            }
            if ((id & ID_ODD_SIZE) != 0) {
                id &= ~ID_ODD_SIZE;
                size--;
            }
            // Found the bitstream, don't read any farther
            if (id == ID_WV_BITSTREAM || size == 0) break;
            ByteBuffer data = read(in, pos, Math.min(size, Math.max(0, fileSize - pos)));
            switch (id) {
                case ID_SAMPLE_RATE -> {
                    // only the 24 bits are read: what follows them is read as the next sub-block (as Audio::Scan)
                    info.samplerate = (data.get(0) & 0xff) | (data.get(1) & 0xff) << 8 | (data.get(2) & 0xff) << 16;
                    pos += 3;
                }
                case ID_CHANNEL_INFO -> {
                    info.channels = size == 6 ? ((data.get(0) & 0xff) | ((data.get(2) & 0xf) << 8)) + 1
                            : data.get(0) & 0xff;
                    pos += size;
                }
                case ID_DSD_BLOCK -> {
                    if ((flags & 0x80000000) != 0) {
                        info.samplerate = samplerateIndex < 0xF
                                ? SAMPLE_RATES[samplerateIndex] * (1 << (data.get(0) & 0xff)) * 8 : 64 * 44100;
                        info.bitsPerSample = 1;
                    }
                    pos += size;
                }
                default -> pos += size;
            }
            remaining = (remaining - size) & 0xffff;
            // If size was odd, skip a byte
            if ((size & 0x1) != 0) {
                pos++;
                remaining = (remaining - 1) & 0xffff;
            }
        }
        // Calculate bitrate
        if (totalSamples != 0 && fileSize > 0) {
            // DSD
            if ((flags & 0x80000000) != 0) totalSamples = (totalSamples * 8) & 0xFFFFFFFFL;
            info.songLengthMs = (long) ((totalSamples * 1.0 / info.samplerate) * 1000) & 0xFFFFFFFFL;
            info.bitrate = bitrate(fileSize - audioOffset, info.songLengthMs);
        }
        return -1;
    }

    /** Perl: _wavpack_parse_old — a RIFF header and a WavPack 3 header */
    private static boolean old(RandomAccessFile in, long fileSize, Info info) throws IOException {
        ByteBuffer riff = read(in, 0, 12);
        if (!new String(riff.array(), 0, 4, StandardCharsets.ISO_8859_1).equals("RIFF")
                || !new String(riff.array(), 8, 4, StandardCharsets.ISO_8859_1).equals("WAVE")) {
            return false;
        }
        long pos = 12;
        int channels = 0, samplerate = 0, blockAlign = 0, bits = 0, format = 0;
        long chunkSize = 0;
        while (pos + 8 <= fileSize) {
            ByteBuffer c = read(in, pos, 8);
            String id = new String(c.array(), 0, 4, StandardCharsets.ISO_8859_1);
            chunkSize = c.getInt(4) & 0xFFFFFFFFL;
            pos += 8;
            // Adjust for padding
            if (chunkSize % 2 != 0) chunkSize++;
            if (id.equals("data")) break;
            if (id.equals("fmt ")) {
                if (chunkSize < 16) return false;
                ByteBuffer f = read(in, pos, 16);
                format = f.getShort() & 0xffff;
                channels = f.getShort() & 0xffff;
                samplerate = f.getInt();
                f.getInt();
                blockAlign = f.getShort() & 0xffff;
                bits = f.getShort() & 0xffff;
            }
            pos += chunkSize;
        }
        // Verify wav header, this code comes from unpack3.c
        if (format != 1 || channels == 0 || channels > 2 || samplerate == 0 || bits < 16 || bits > 24
                || blockAlign / channels > 3 || blockAlign % channels != 0 || blockAlign / channels < (bits + 7) / 8) {
            return false;
        }
        // chunk_size here is the size of the data chunk
        long totalSamples = chunkSize / channels / (bits > 16 ? 3 : 2);
        ByteBuffer w = read(in, pos, Math.min(20, fileSize - pos));
        if (w.limit() < 10 || w.get(0) != 'w' || w.get(1) != 'v' || w.get(2) != 'p' || w.get(3) != 'k') return false;
        int version = w.getShort(8) & 0xffff;
        if (version == 3 && w.limit() >= 20) totalSamples = w.getInt(16) & 0xFFFFFFFFL;
        info.bitsPerSample = bits;
        info.channels = channels;
        info.samplerate = samplerate;
        info.songLengthMs = (long) ((totalSamples * 1.0 / samplerate) * 1000) & 0xFFFFFFFFL;
        info.bitrate = bitrate(fileSize, info.songLengthMs);
        return true;
    }

    /** Perl: _bitrate — the bytes over the length (both 32 bits) */
    static long bitrate(long audioSize, long songLengthMs) {
        return (long) (((audioSize & 0xFFFFFFFFL) * 1.0 / (songLengthMs & 0xFFFFFFFFL)) * 8000) & 0xFFFFFFFFL;
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length) throws IOException {
        byte[] data = new byte[(int) Math.max(0, length)];
        in.seek(offset);
        in.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }
}
