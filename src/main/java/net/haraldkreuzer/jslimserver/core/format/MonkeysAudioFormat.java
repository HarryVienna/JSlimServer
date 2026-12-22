package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Monkey's Audio, .ape (Perl: Slim::Formats::APE getTag; Audio::Scan 1.02 src/mac.c get_macfileinfo — as bundled
 * with LMS 8.3.0): the MAC header before and from version 3.98, the APE tag at the end.
 */
public final class MonkeysAudioFormat {

    private MonkeysAudioFormat() {
    }

    /** Perl: APE getTag — empty without a length; no sample size, not VBR */
    public static Optional<FileMetadata> read(Path file, boolean withCover) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            long headerEnd = Id3Tags.skipV2(in);
            if (headerEnd < 0) return Optional.empty();
            // Offset + MAC. Does this need the space as well, to be +4 ?
            long audioStart = headerEnd + 3;
            long pos = headerEnd;
            if (pos + 32 > fileSize) return Optional.empty();
            ByteBuffer b = read(in, pos, 32);
            // An APE tag before the MAC header: Audio::Scan seeks by the bytes "AGEX" read as a length (its "need to
            // test this code path") and finds no header — no length
            if (!text(b, 0, 4).equals("MAC ")) return Optional.empty();
            int version = b.getShort(4) & 0xffff;
            long blocksPerFrame, finalFrame, totalFrames;
            int channels, samplerate;
            if (version < 3980) {
                ByteBuffer h = read(in, pos + 8, 24);
                h.getShort(); // flags
                channels = h.getShort() & 0xffff;
                samplerate = h.getInt();
                h.getInt(); // header size
                h.getInt(); // terminating data bytes
                totalFrames = h.getInt() & 0xFFFFFFFFL;
                finalFrame = h.getInt() & 0xFFFFFFFFL;
                blocksPerFrame = version >= 3950 ? 73728 * 4 : 73728;
            } else {
                // descriptor: padding, 7 lengths, MD5; then the header
                ByteBuffer h = read(in, pos + 6, 2 + 7 * 4 + 16 + 24);
                h.position(2 + 7 * 4 + 16);
                h.getShort(); // profile
                h.getShort(); // flags
                blocksPerFrame = h.getInt() & 0xFFFFFFFFL;
                finalFrame = h.getInt() & 0xFFFFFFFFL;
                totalFrames = h.getInt() & 0xFFFFFFFFL;
                h.getShort(); // bits
                channels = h.getShort() & 0xffff;
                samplerate = h.getInt();
            }
            if (samplerate == 0) return Optional.empty();
            double totalSamples = ((blocksPerFrame * (totalFrames - 1)) + finalFrame) & 0xFFFFFFFFL;
            long totalMs = (long) ((totalSamples * 1000) / samplerate) & 0xFFFFFFFFL;
            if (totalMs <= 0) return Optional.empty();

            Map<String, Object> tags = ApeTags.read(in, withCover);
            Optional<FileMetadata.Picture> cover = ApeTags.map(tags);
            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            FileMetadata.Audio audio = new FileMetadata.Audio(totalMs, WavPackFormat.bitrate(fileSize - audioStart,
                    totalMs), Optional.empty(), samplerate, Optional.empty(), Optional.of(channels), audioStart, fileSize);
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    private static String text(ByteBuffer b, int at, int length) {
        return new String(b.array(), at, length, StandardCharsets.ISO_8859_1);
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length) throws IOException {
        byte[] data = new byte[(int) Math.max(0, Math.min(length, in.length() - offset))];
        in.seek(offset);
        in.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }
}
