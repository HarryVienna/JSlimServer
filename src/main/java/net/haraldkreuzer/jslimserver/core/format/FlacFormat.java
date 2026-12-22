package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tags and audio values of a FLAC file (Perl: Slim::Formats::FLAC getTag with _getStandardTag, _doTagMapping,
 * _addInfoTags, _addArtworkTags; Audio::Scan 1.02 src/flac.c _flac_parse, _flac_parse_streaminfo,
 * _flac_parse_picture, src/ogg.c _parse_vorbis_comments, src/common.c _split_vorbis_comment, _decode_flac_picture,
 * _bitrate — as bundled with LMS 8.3.0). Read like the LMS scanner reads (AUDIO_SCAN_NO_ARTWORK): the pictures only
 * by their length, unless the cover is asked for.
 * <p>
 * An ID3 tag in front of the FLAC data is read too, mapped like MP3, the FLAC tags win (Perl: TAGVERSION).
 * <p>
 * TODO Perl: the embedded cue sheet (CUESHEET block or tag: the file is a playlist of its tracks), the Escient artwork in an
 * APPLICATION block, the duration from the first and last frame when STREAMINFO has no sample count.
 */
public final class FlacFormat {

    private static final int STREAMINFO = 0, VORBIS_COMMENT = 4, PICTURE = 6;
    private static final int FRONT_COVER = 3;

    /** Perl: Slim::Formats::FLAC %tagMapping — in the order of the table (Perl walks the hash in any order) */
    private static final String[][] TAG_MAPPING = {
            {"TRACKNUMBER", "TRACKNUM"}, {"DISCNUMBER", "DISC"}, {"DISCTOTAL", "DISCC"}, {"URL", "URLTAG"},
            {"BPM", "BPM"}, {"MUSICBRAINZ_SORTNAME", "ARTISTSORT"}, {"MUSICBRAINZ_ALBUMARTIST", "ALBUMARTIST"},
            {"MUSICBRAINZ_ALBUMARTISTID", "MUSICBRAINZ_ALBUMARTIST_ID"}, {"MUSICBRAINZ_ALBUMID", "MUSICBRAINZ_ALBUM_ID"},
            {"MUSICBRAINZ_ALBUMSTATUS", "MUSICBRAINZ_ALBUM_STATUS"}, {"MUSICBRAINZ_ALBUMTYPE", "MUSICBRAINZ_ALBUM_TYPE"},
            {"MUSICBRAINZ_ARTISTID", "MUSICBRAINZ_ARTIST_ID"}, {"MUSICBRAINZ_TRACKID", "MUSICBRAINZ_ID"},
            {"MUSICBRAINZ_TRMID", "MUSICBRAINZ_TRM_ID"}, {"DESCRIPTION", "COMMENT"}, {"ORIGINALYEAR", "YEAR"},
            {"UNSYNCEDLYRICS", "LYRICS"}, {"REPLAY GAIN", "REPLAYGAIN_TRACK_GAIN"},
            {"PEAK LEVEL", "REPLAYGAIN_TRACK_PEAK"}, {"DISC #", "DISC"}, {"ALBUM ARTIST", "ALBUMARTIST"},
            {"TOTALDISCS", "DISCC"},
    };

    /** Perl: _doTagMapping — ($tags->{YEAR} = $tags->{DATE}) =~ s/.*(\d\d\d\d).* /$1/ */
    private static final Pattern YEAR_IN_DATE = Pattern.compile("^.*(\\d\\d\\d\\d).*$", Pattern.DOTALL);

    private FlacFormat() {
    }

    /** The file read; empty if it is no FLAC file or has no sample rate (Perl: getTag returns nothing then) */
    public static Optional<FileMetadata> read(Path file, boolean withCover) throws IOException {
        return read(file, new FileFormats.Options(false), withCover);
    }

    /** The file read; options: the ID3 tag of a FLAC file is mapped as Slim::Formats::MP3 maps it */
    public static Optional<FileMetadata> read(Path file, FileFormats.Options options, boolean withCover)
            throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();

            // Check for ID3 tags
            byte[] head = new byte[10];
            if (in.read(head) < 10) return Optional.empty();
            long audioOffset = Id3Tags.v2Size(head);
            boolean id3 = audioOffset > 0;

            // Verify fLaC magic
            in.seek(audioOffset);
            byte[] magic = new byte[4];
            if (in.read(magic) < 4 || !new String(magic, StandardCharsets.ISO_8859_1).equals("fLaC")) {
                return Optional.empty();
            }
            audioOffset += 4;

            TrackTags.Builder tags = new TrackTags.Builder();
            List<FileMetadata.Picture> pictures = new ArrayList<>();
            int samplerate = 0, channels = 0, bitsPerSample = 0;
            long songLengthMs = 0;

            // Parse all metadata blocks
            boolean done = false;
            while (!done) {
                in.seek(audioOffset);
                byte[] header = new byte[4];
                if (in.read(header) < 4) break;
                done = (header[0] & 0x80) != 0;
                int type = header[0] & 0x7f;
                long len = ((long) u8(header[1]) << 16) | (u8(header[2]) << 8) | u8(header[3]);
                if (len > fileSize - audioOffset) break;
                long blockStart = audioOffset + 4;
                audioOffset += 4 + len;

                switch (type) {
                    case STREAMINFO -> {
                        byte[] block = new byte[(int) len];
                        in.seek(blockStart);
                        in.readFully(block);
                        // min/max blocksize (2+2), min/max framesize (3+3), then 64 bits
                        long tmp = 0;
                        for (int i = 10; i < 18; i++) tmp = (tmp << 8) | u8(block[i]);
                        samplerate = (int) ((tmp >>> 44) & 0xFFFFF);
                        long totalSamples = tmp & 0xFFFFFFFFFL;
                        channels = (int) (((tmp >>> 41) & 0x7) + 1);
                        bitsPerSample = (int) (((tmp >>> 36) & 0x1F) + 1);
                        // (uint32_t)(((total_samples * 1.0) / samplerate) * 1000)
                        songLengthMs = samplerate > 0 ? (long) (((totalSamples * 1.0) / samplerate) * 1000) & 0xFFFFFFFFL
                                : 0;
                    }
                    case VORBIS_COMMENT -> {
                        byte[] block = new byte[(int) len];
                        in.seek(blockStart);
                        in.readFully(block);
                        vorbisComments(block, tags, pictures, withCover);
                    }
                    case PICTURE -> {
                        in.seek(blockStart);
                        byte[] block = new byte[(int) Math.min(len, withCover ? len : 64 * 1024)];
                        in.readFully(block);
                        picture(block, withCover).ifPresent(pictures::add);
                    }
                    default -> {
                        // padding, seektable, application, cuesheet: skipped
                    }
                }
            }

            // Perl: getTag — return unless $s->{info}->{samplerate}
            if (samplerate == 0) return Optional.empty();

            // _bitrate(audio_size, song_length_ms) — audio_size as uint32_t, the result as an unsigned integer
            long bitrate = songLengthMs > 0
                    ? (long) ((((fileSize - audioOffset) & 0xFFFFFFFFL) * 1.0 / songLengthMs) * 8000) : 0;

            Optional<String> tagVersion = Optional.empty();
            if (id3) {
                // Parse ID3 last; Map ID3 tags first, so FLAC tags win out (Perl: TAGVERSION, MP3 doTagMapping($tags, 1))
                Map<String, Object> all = new LinkedHashMap<>();
                for (var entry : tags.build().values().entrySet()) all.put(entry.getKey(), entry.getValue());
                all.putAll(Id3Tags.read(in, fileSize, withCover));
                // Perl: $tags->{TAGVERSION} = 'FLAC, ' . $info->{id3_version}
                tagVersion = Id3Tags.version(all).map(v -> "FLAC, " + v);
                Id3Tags.map(all, options.tpe2AsAlbumArtist(), true);
                TrackTags.Builder merged = new TrackTags.Builder();
                Id3Tags.addTo(all, merged);
                tags = merged;
            }
            doTagMapping(tags);
            FileMetadata.Audio audio = new FileMetadata.Audio(songLengthMs, bitrate, Optional.of(1), samplerate,
                    Optional.of(bitsPerSample), Optional.of(channels), audioOffset, fileSize, tagVersion,
                    Optional.empty());
            return Optional.of(new FileMetadata(tags.build(), audio, cover(pictures)));
        }
    }

    /**
     * The byte offset of the audio frame that holds the sample at timeMs — where a CUE track or a seek starts or
     * ends (Perl: Slim::Formats::FLAC findFrameBoundaries — Audio::Scan find_frame_fh). A binary search over the
     * frame headers in the file, so it is exact to the frame and needs no SEEKTABLE (EAC rips often have none). A
     * time past the end gives the last frame; -1 if the file is no FLAC file or has no frame.
     */
    public static long findFrame(Path file, long timeMs) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            Optional<Stream> stream = stream(in);
            if (stream.isEmpty()) return -1;
            long fileSize = in.length();
            FrameHeader first = nextFrame(in, stream.get().audioOffset(), fileSize, null);
            if (first == null) return -1;
            long target = Math.max(timeMs, 0) * stream.get().sampleRate() / 1000;

            // invariant: every frame starting at hi or later begins after target; best is the last frame known to
            // begin at or before target
            FrameHeader best = first;
            long lo = first.offset() + 1, hi = fileSize;
            while (lo < hi && !best.holds(target, first)) {
                long mid = lo + (hi - lo) / 2;
                FrameHeader frame = nextFrame(in, mid, fileSize, first);
                if (frame == null || frame.firstSample(first) > target) {
                    hi = mid;
                } else {
                    best = frame;
                    lo = frame.offset() + 1;
                }
            }
            return best.offset();
        }
    }

    /** Where the audio frames start and the sample rate (STREAMINFO); empty if it is no FLAC file */
    private record Stream(long audioOffset, int sampleRate) {
    }

    private static Optional<Stream> stream(RandomAccessFile in) throws IOException {
        long fileSize = in.length();
        byte[] head = new byte[10];
        in.seek(0);
        if (in.read(head) < 10) return Optional.empty();
        // Perl: _flac_parse with seeking — the same ID3 check as for the scan
        long pos = Id3Tags.v2Size(head);
        in.seek(pos);
        byte[] magic = new byte[4];
        if (in.read(magic) < 4 || !new String(magic, StandardCharsets.ISO_8859_1).equals("fLaC")) {
            return Optional.empty();
        }
        pos += 4;
        int sampleRate = 0;
        boolean last = false;
        while (!last) {
            in.seek(pos);
            byte[] header = new byte[4];
            if (in.read(header) < 4) return Optional.empty();
            last = (header[0] & 0x80) != 0;
            long len = ((long) u8(header[1]) << 16) | (u8(header[2]) << 8) | u8(header[3]);
            if ((header[0] & 0x7f) == STREAMINFO && len >= 18) {
                byte[] block = new byte[18];
                in.readFully(block);
                sampleRate = (u8(block[10]) << 12) | (u8(block[11]) << 4) | (u8(block[12]) >> 4);
            }
            pos += 4 + len;
            if (pos > fileSize) return Optional.empty();
        }
        return sampleRate > 0 ? Optional.of(new Stream(pos, sampleRate)) : Optional.empty();
    }

    /**
     * A frame header (RFC 9639 9.1): where it starts, the frame or sample number, the samples in the frame and what
     * stays the same in all frames of a stream (blocking strategy, channels, sample size)
     */
    record FrameHeader(long offset, boolean variable, long number, int blockSize, int channels, int sampleSize) {

        /** The first sample of this frame; a fixed blocksize stream counts frames of the first frame's size */
        long firstSample(FrameHeader first) {
            return variable ? number : number * first.blockSize();
        }

        boolean holds(long sample, FrameHeader first) {
            long start = firstSample(first);
            return sample >= start && sample < start + blockSize;
        }

        /** A sync code inside the audio data can look like a header: the stream's constants must match too */
        boolean sameStream(FrameHeader other) {
            return variable == other.variable && channels == other.channels && sampleSize == other.sampleSize;
        }
    }

    private static final int FRAME_HEADER_MAX = 16;
    private static final int SCAN_CHUNK = 64 * 1024;

    /** The first frame header at or after from; null if there is none up to the end of the file */
    private static FrameHeader nextFrame(RandomAccessFile in, long from, long fileSize, FrameHeader first)
            throws IOException {
        byte[] buf = new byte[SCAN_CHUNK + FRAME_HEADER_MAX];
        long pos = from;
        while (pos < fileSize) {
            in.seek(pos);
            int len = in.read(buf, 0, (int) Math.min(buf.length, fileSize - pos));
            if (len <= 0) return null;
            // keep room for a whole header behind the last position scanned, unless the file ends here
            int scanEnd = pos + len >= fileSize ? len : Math.max(1, Math.min(len - FRAME_HEADER_MAX, SCAN_CHUNK));
            for (int i = 0; i < scanEnd; i++) {
                if (buf[i] != (byte) 0xFF) continue;
                FrameHeader frame = frameHeader(buf, i, len, pos + i);
                if (frame != null && (first == null || frame.sameStream(first))) return frame;
            }
            pos += scanEnd;
        }
        return null;
    }

    /** The frame header at buf[pos], or null if none is there: sync code, valid codes and its CRC-8 */
    static FrameHeader frameHeader(byte[] buf, int pos, int len, long offset) {
        if (len - pos < 6) return null;
        if (u8(buf[pos]) != 0xFF || (u8(buf[pos + 1]) & 0xFE) != 0xF8) return null;
        boolean variable = (buf[pos + 1] & 1) != 0;
        int blockCode = u8(buf[pos + 2]) >> 4, rateCode = buf[pos + 2] & 0x0F;
        int channelCode = u8(buf[pos + 3]) >> 4, sizeCode = (buf[pos + 3] >> 1) & 0x07;
        if (blockCode == 0 || rateCode == 15 || channelCode > 10 || sizeCode == 3 || (buf[pos + 3] & 1) != 0) {
            return null;
        }

        // the frame (fixed) or sample (variable) number, coded like UTF-8 with up to 7 bytes
        int p = pos + 4;
        int lead = u8(buf[p++]);
        int extra;
        long number;
        if (lead < 0x80) { extra = 0; number = lead; }
        else if (lead >= 0xC0 && lead < 0xE0) { extra = 1; number = lead & 0x1F; }
        else if (lead >= 0xE0 && lead < 0xF0) { extra = 2; number = lead & 0x0F; }
        else if (lead >= 0xF0 && lead < 0xF8) { extra = 3; number = lead & 0x07; }
        else if (lead >= 0xF8 && lead < 0xFC) { extra = 4; number = lead & 0x03; }
        else if (lead >= 0xFC && lead < 0xFE) { extra = 5; number = lead & 0x01; }
        else if (lead == 0xFE && variable) { extra = 6; number = 0; }
        else return null;
        if (p + extra + 5 > len) return null;
        for (int i = 0; i < extra; i++) {
            int c = u8(buf[p++]);
            if ((c & 0xC0) != 0x80) return null;
            number = (number << 6) | (c & 0x3F);
        }

        int blockSize;
        if (blockCode == 1) blockSize = 192;
        else if (blockCode <= 5) blockSize = 576 << (blockCode - 2);
        else if (blockCode == 6) blockSize = u8(buf[p++]) + 1;
        else if (blockCode == 7) { blockSize = ((u8(buf[p]) << 8) | u8(buf[p + 1])) + 1; p += 2; }
        else blockSize = 256 << (blockCode - 8);
        if (rateCode == 12) p += 1;
        else if (rateCode == 13 || rateCode == 14) p += 2;

        int crc = 0;
        for (int i = pos; i < p; i++) crc = CRC8[(crc ^ u8(buf[i])) & 0xFF];
        if (crc != u8(buf[p])) return null;
        int channels = channelCode <= 7 ? channelCode + 1 : 2;
        return new FrameHeader(offset, variable, number, blockSize, channels, sizeCode);
    }

    /** CRC-8 of the frame header: polynomial x^8 + x^2 + x + 1, initialized with 0 */
    private static final int[] CRC8 = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int bit = 0; bit < 8; bit++) c = (c & 0x80) != 0 ? ((c << 1) ^ 0x07) & 0xFF : (c << 1) & 0xFF;
            CRC8[i] = c;
        }
    }

    /** Perl: _doTagMapping — the FLAC names to Perl's, then DATE to YEAR */
    static void doTagMapping(TrackTags.Builder tags) {
        for (String[] map : TAG_MAPPING) tags.rename(map[0], map[1]);
        // Special handling for DATE tags: parse the date down to just the year
        if (tags.has("DATE") && !tags.has("YEAR")) {
            // bug 18112 - Sometimes we get a list of dates. Pick the first.
            String date = tags.get("DATE").stream().sorted().findFirst().orElse("");
            Matcher m = YEAR_IN_DATE.matcher(date);
            tags.set("YEAR", List.of(m.matches() ? m.group(1) : date));
        }
    }

    /**
     * Perl: _addArtworkTags — the front cover (the first picture of type 3), else the picture of the lowest type
     */
    static Optional<FileMetadata.Picture> cover(List<FileMetadata.Picture> pictures) {
        if (pictures.isEmpty()) return Optional.empty();
        List<FileMetadata.Picture> sorted = pictures.stream()
                .sorted(Comparator.comparingInt(FileMetadata.Picture::type)).toList();
        return sorted.stream().filter(p -> p.type() == FRONT_COVER).findFirst().or(() -> Optional.of(sorted.getFirst()));
    }

    /** Perl: Audio::Scan _parse_vorbis_comments */
    static void vorbisComments(byte[] block, TrackTags.Builder tags, List<FileMetadata.Picture> pictures,
                               boolean withCover) {
        int pos = 0;
        if (block.length < 4) return;
        long vendorLength = le32(block, pos);
        pos += 4;
        if (vendorLength > block.length - pos) return;
        tags.add("VENDOR", new String(block, pos, (int) vendorLength, StandardCharsets.UTF_8));
        pos += (int) vendorLength;
        if (block.length - pos < 4) return;
        long count = le32(block, pos);
        pos += 4;
        while (count-- > 0) {
            if (block.length - pos < 4) return;
            long len = le32(block, pos);
            pos += 4;
            // Sanity check length
            if (len > block.length - pos) return;
            String comment = new String(block, pos, (int) len, StandardCharsets.UTF_8);
            int start = pos;
            pos += (int) len;
            if (startsWithIgnoreCase(comment, "METADATA_BLOCK_PICTURE=")) {
                // base64 of a FLAC picture block
                try {
                    byte[] decoded = Base64.getMimeDecoder().decode(
                            new String(block, start + 23, (int) len - 23, StandardCharsets.US_ASCII));
                    picture(decoded, withCover).ifPresent(pictures::add);
                } catch (IllegalArgumentException e) {
                    // Invalid Vorbis METADATA_BLOCK_PICTURE comment
                }
            } else if (startsWithIgnoreCase(comment, "COVERART=")) {
                // decode COVERART into ALLPICTURES: type 0 (Other), mime "image/"; without artwork its length is
                // the length of the base64 text
                Optional<byte[]> data = Optional.empty();
                if (withCover) {
                    try {
                        data = Optional.of(Base64.getMimeDecoder().decode(
                                new String(block, start + 9, (int) len - 9, StandardCharsets.US_ASCII)));
                    } catch (IllegalArgumentException e) {
                        data = Optional.empty();
                    }
                }
                pictures.add(new FileMetadata.Picture(0, "image/", len - 9, data));
            } else {
                // Perl: _split_vorbis_comment — the key up to '=' in upper case, a comment without '=' is skipped
                int eq = comment.indexOf('=');
                if (eq < 0) continue;
                tags.add(comment.substring(0, eq).toUpperCase(Locale.ROOT), comment.substring(eq + 1));
            }
        }
    }

    /** Perl: Audio::Scan _decode_flac_picture — the picture's type, mime type and length (and data if asked) */
    static Optional<FileMetadata.Picture> picture(byte[] block, boolean withData) {
        try {
            int pos = 0;
            int type = (int) be32(block, pos);
            pos += 4;
            int mimeLength = (int) be32(block, pos);
            pos += 4;
            String mime = new String(block, pos, mimeLength, StandardCharsets.US_ASCII);
            pos += mimeLength;
            int descLength = (int) be32(block, pos);
            pos += 4 + descLength;
            pos += 16; // width, height, depth, color index
            long length = be32(block, pos);
            pos += 4;
            Optional<byte[]> data = Optional.empty();
            if (withData && pos + length <= block.length) {
                byte[] image = new byte[(int) length];
                System.arraycopy(block, pos, image, 0, (int) length);
                data = Optional.of(image);
            }
            return Optional.of(new FileMetadata.Picture(type, mime, length, data));
        } catch (IndexOutOfBoundsException | NegativeArraySizeException e) {
            return Optional.empty();
        }
    }

    private static boolean startsWithIgnoreCase(String s, String prefix) {
        return s.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static int u8(byte b) {
        return b & 0xFF;
    }

    private static long le32(byte[] b, int pos) {
        return (b[pos] & 0xFFL) | (b[pos + 1] & 0xFFL) << 8 | (b[pos + 2] & 0xFFL) << 16 | (b[pos + 3] & 0xFFL) << 24;
    }

    private static long be32(byte[] b, int pos) {
        return (b[pos] & 0xFFL) << 24 | (b[pos + 1] & 0xFFL) << 16 | (b[pos + 2] & 0xFFL) << 8 | (b[pos + 3] & 0xFFL);
    }
}
