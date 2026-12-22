package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * DSD audio: DSF and DSDIFF (Perl: Slim::Formats::DSD getTag, which Slim::Formats::DSF and DFF inherit; Audio::Scan
 * 1.02 src/dsf.c get_dsf_metadata and src/dsdiff.c get_dsdiff_metadata — as bundled with LMS 8.3.0): the format
 * chunks, the ID3 tag they point to; DSDIFF's own artist and title (DIAR, DITI). Lossless, one bit per sample, no
 * bitrate (Perl sets none).
 */
public final class DsdFormat {

    private DsdFormat() {
    }

    /** What the chunks tell */
    private record Info(long songLengthMs, int samplerate, int channels, long audioOffset, long audioSize,
                        long metadataOffset, String artist, String title) {
    }

    /** Perl: DSD getTag — empty without a length */
    public static Optional<FileMetadata> read(Path file, boolean dff, FileFormats.Options options, boolean withCover)
            throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            Optional<Info> parsed = dff ? dsdiff(in, fileSize) : dsf(in, fileSize);
            if (parsed.isEmpty() || parsed.get().songLengthMs() <= 0) return Optional.empty();
            Info info = parsed.get();

            Map<String, Object> tags = new LinkedHashMap<>();
            boolean id3 = false;
            if (info.metadataOffset() > 0 && info.metadataOffset() + 10 <= fileSize) {
                byte[] h = new byte[10];
                in.seek(info.metadataOffset());
                in.readFully(h);
                if (Id3Tags.v2Size(h) > 0) {
                    tags = Id3Tags.readAt(in, info.metadataOffset(), withCover);
                    id3 = true;
                }
            }
            if (info.artist() != null && !info.artist().isEmpty()) tags.put("ARTIST", info.artist());
            if (info.title() != null && !info.title().isEmpty()) tags.put("TITLE", info.title());
            Optional<FileMetadata.Picture> cover = Optional.empty();
            if (id3) {
                cover = Id3Tags.cover(tags);
                Id3Tags.map(tags, options.tpe2AsAlbumArtist(), false);
            }
            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            builder.set("LOSSLESS", List.of("1"));
            // Perl: DSD getTag — TAGVERSION = id3_version if the file has an ID3 tag
            FileMetadata.Audio audio = new FileMetadata.Audio(info.songLengthMs(), 0, Optional.empty(),
                    info.samplerate(), Optional.of(1), Optional.of(info.channels()), info.audioOffset(), fileSize,
                    Id3Tags.version(tags), Optional.empty());
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    /** Perl: get_dsf_metadata — the DSD, fmt and data chunks (little endian) */
    private static Optional<Info> dsf(RandomAccessFile in, long fileSize) throws IOException {
        if (fileSize < 92) return Optional.empty();
        ByteBuffer b = read(in, 0, 92, ByteOrder.LITTLE_ENDIAN);
        if (!text(b, 0, 4).equals("DSD ")) return Optional.empty();
        b.position(4);
        long chunkSize = b.getLong();
        long totalSize = b.getLong();
        long metadataOffset = b.getLong();
        if (chunkSize != 28 || Long.compareUnsigned(metadataOffset, totalSize) > 0) return Optional.empty();
        if (!text(b, 28, 4).equals("fmt ")) return Optional.empty();
        b.position(32);
        chunkSize = b.getLong();
        int formatVersion = b.getInt();
        int formatId = b.getInt();
        b.getInt(); // channel type
        int channels = b.getInt();
        int samplerate = b.getInt();
        b.getInt(); // bits per sample
        long sampleCount = b.getLong();
        int blockSize = b.getInt();
        if (chunkSize != 52 || formatVersion != 1 || formatId != 0 || blockSize != 4096 || b.getInt() != 0) {
            return Optional.empty();
        }
        if (!text(b, 80, 4).equals("data")) return Optional.empty();
        b.position(84);
        long sampleBytes = b.getLong() - 12;
        long songLengthMs = (long) ((sampleCount * 1.0 / samplerate) * 1000) & 0xFFFFFFFFL;
        return Optional.of(new Info(songLengthMs, samplerate, channels, 28 + 52 + 12, sampleBytes, metadataOffset,
                null, null));
    }

    /** Perl: get_dsdiff_metadata — FRM8 with PROP (FS, CHNL, ID3), DIIN (DIAR, DITI), DSD and ID3 (big endian) */
    private static Optional<Info> dsdiff(RandomAccessFile in, long fileSize) throws IOException {
        if (fileSize < 16) return Optional.empty();
        ByteBuffer b = read(in, 0, 16, ByteOrder.BIG_ENDIAN);
        if (!text(b, 0, 4).equals("FRM8") || !text(b, 12, 4).equals("DSD ")) return Optional.empty();
        long totalSize = b.getLong(4) + 12;
        long offset = 16;
        int samplerate = 0, channels = 0;
        long sampleCount = 0, audioOffset = 0, metadataOffset = 0;
        String artist = null, title = null;
        boolean prop = false, dsd = false;
        while (offset <= totalSize - 12) {
            if (offset + 12 > fileSize) return Optional.empty();
            ByteBuffer c = read(in, offset, 12, ByteOrder.BIG_ENDIAN);
            String id = text(c, 0, 4);
            long size = c.getLong(4);
            offset += 12;
            switch (id) {
                case "PROP" -> {
                    if (!text(read(in, offset, 4, ByteOrder.BIG_ENDIAN), 0, 4).equals("SND ")) break;
                    long ck = 4;
                    while (ck < size) {
                        if (offset + ck + 16 > fileSize) return Optional.empty();
                        ByteBuffer s = read(in, offset + ck, 16, ByteOrder.BIG_ENDIAN);
                        String sid = text(s, 0, 4);
                        long ssize = s.getLong(4);
                        ck += 12;
                        switch (sid) {
                            case "FS  " -> samplerate = s.getInt(12);
                            case "CHNL" -> channels = s.getShort(12) & 0xffff;
                            case "ID3 " -> metadataOffset = offset + ck;
                            default -> {
                                // skipped
                            }
                        }
                        ck += ssize;
                    }
                    if (channels == 0 || samplerate == 0) return Optional.empty();
                    prop = true;
                }
                case "DIIN" -> {
                    long ck = 0;
                    while (ck < size) {
                        if (offset + ck + 12 > fileSize) return Optional.empty();
                        ByteBuffer s = read(in, offset + ck, 12, ByteOrder.BIG_ENDIAN);
                        String sid = text(s, 0, 4);
                        long ssize = s.getLong(4);
                        ck += 12;
                        if (sid.equals("DIAR") || sid.equals("DITI")) {
                            ByteBuffer t = read(in, offset + ck, ssize, ByteOrder.BIG_ENDIAN);
                            int count = t.getInt();
                            String value = new String(t.array(), 4, Math.min(count, t.limit() - 4),
                                    StandardCharsets.ISO_8859_1);
                            int nul = value.indexOf('\0');
                            if (nul >= 0) value = value.substring(0, nul);
                            if (sid.equals("DIAR")) artist = value;
                            else title = value;
                        }
                        ck += ssize;
                    }
                }
                case "DSD " -> {
                    if (channels == 0) return Optional.empty();
                    sampleCount = 8 * size / channels;
                    audioOffset = offset;
                    dsd = true;
                }
                case "ID3 " -> metadataOffset = offset;
                default -> {
                    // skipped
                }
            }
            offset += size;
        }
        if (!dsd || !prop) return Optional.empty();
        long songLengthMs = (long) ((sampleCount * 1.0 / samplerate) * 1000) & 0xFFFFFFFFL;
        return Optional.of(new Info(songLengthMs, samplerate, channels, audioOffset, sampleCount / 8 * channels,
                metadataOffset, artist, title));
    }

    private static String text(ByteBuffer b, int at, int length) {
        return new String(b.array(), at, length, StandardCharsets.ISO_8859_1);
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length, ByteOrder order) throws IOException {
        byte[] data = new byte[(int) Math.max(0, Math.min(length, in.length() - offset))];
        in.seek(offset);
        in.readFully(data);
        return ByteBuffer.wrap(data).order(order);
    }
}
