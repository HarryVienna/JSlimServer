package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * WAV and AIFF (Perl: Slim::Formats::Wav and Slim::Formats::AIFF getTag, doTagMapping; Audio::Scan 1.02 src/wav.c
 * get_wav_metadata, _parse_wav, _parse_wav_fmt, _parse_wav_list, _parse_aiff, _parse_aiff_comm — as bundled with LMS
 * 8.3.0): the format and length from the chunks, the tags of a LIST INFO chunk (WAV) and of an ID3 chunk.
 */
public final class WavFormat {

    /** Perl: Slim::Formats::Wav %tagMapping — the LIST INFO names */
    private static final String[][] TAG_MAPPING = {
            {"IART", "ARTIST"}, {"ICMT", "COMMENT"}, {"ICRD", "YEAR"}, {"IGNR", "GENRE"}, {"INAM", "TITLE"},
            {"IPRD", "ALBUM"}, {"TRCK", "TRACKNUM"}, {"ITRK", "TRACKNUM"},
    };

    private WavFormat() {
    }

    /**
     * Audio::Scan 1.02 wav.c _parse_wav_fmt, _parse_aiff_comm — 16 bit with up to 2 channels: LPCM at 44.1 or 48 kHz,
     * LPCM_low at 8 to 32 kHz; else none
     */
    static String dlnaProfile(int channels, int bitsPerSample, int samplerate) {
        if (channels > 2 || bitsPerSample != 16) return null;
        if (samplerate == 44100 || samplerate == 48000) return "LPCM";
        if (samplerate >= 8000 && samplerate <= 32000) return "LPCM_low";
        return null;
    }

    /** Perl: getTag of Slim::Formats::Wav or ::AIFF — empty without a length ("return unless song_length_ms") */
    public static Optional<FileMetadata> read(Path file, FileFormats.Options options, boolean withCover)
            throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            if (fileSize < 12) return Optional.empty();
            byte[] head = new byte[12];
            in.readFully(head);
            String magic = new String(head, 0, 4, StandardCharsets.ISO_8859_1);
            String form = new String(head, 8, 4, StandardCharsets.ISO_8859_1);
            Info info = new Info();
            Map<String, Object> tags = new LinkedHashMap<>();
            boolean wav;
            if (magic.equals("RIFF") && form.equals("WAVE")) {
                wav = true;
                parseWav(in, fileSize, info, tags, withCover);
            } else if (magic.equals("FORM") && (form.equals("AIFF") || form.equals("AIFC"))) {
                wav = false;
                parseAiff(in, fileSize, info, tags, withCover);
            } else {
                return Optional.empty();
            }
            if (info.songLengthMs <= 0) return Optional.empty();
            if (wav) {
                // Perl: Wav doTagMapping — the INFO names, then the ID3 tag if any
                for (String[] map : TAG_MAPPING) {
                    if (tags.containsKey(map[0])) tags.put(map[1], tags.remove(map[0]));
                }
            }
            if (info.id3) Id3Tags.map(tags, options.tpe2AsAlbumArtist(), false);
            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            // Perl: TAGVERSION = id3_version if the file has an ID3 tag, DLNA_PROFILE = dlna_profile || undef
            FileMetadata.Audio audio = new FileMetadata.Audio(info.songLengthMs, info.bitrate, Optional.empty(), info.samplerate,
                    Optional.of(info.bitsPerSample), Optional.of(info.channels), info.audioOffset, fileSize,
                    Id3Tags.version(tags), Optional.ofNullable(dlnaProfile(info.channels, info.bitsPerSample,
                            info.samplerate)));
            return Optional.of(new FileMetadata(builder.build(), audio,
                    info.id3 ? Id3Tags.cover(tags) : Optional.empty()));
        }
    }

    /**
     * Where the samples are in the file (Perl: audio_offset and audio_size of Audio::Scan) — WAV the data chunk,
     * AIFF the SSND chunk without its offset and block size fields. Cut at the end of the file.
     */
    public record Samples(long offset, long size) {
        public long end() {
            return offset + size;
        }
    }

    /** Perl: audio_offset and audio_size (Audio::Scan _parse_wav, _parse_aiff); empty if the file has no samples */
    public static Optional<Samples> samples(Path file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            if (fileSize < 12) return Optional.empty();
            byte[] head = new byte[12];
            in.readFully(head);
            String magic = new String(head, 0, 4, StandardCharsets.ISO_8859_1);
            String form = new String(head, 8, 4, StandardCharsets.ISO_8859_1);
            boolean wav = magic.equals("RIFF") && form.equals("WAVE");
            if (!wav && !(magic.equals("FORM") && (form.equals("AIFF") || form.equals("AIFC")))) {
                return Optional.empty();
            }
            ByteOrder order = wav ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
            long offset = 12;
            while (offset <= fileSize - 8) {
                in.seek(offset);
                byte[] header = new byte[8];
                in.readFully(header);
                String id = new String(header, 0, 4, StandardCharsets.ISO_8859_1);
                long size = ByteBuffer.wrap(header, 4, 4).order(order).getInt() & 0xFFFFFFFFL;
                offset += 8;
                if (wav && id.equals("data")) {
                    return Optional.of(new Samples(offset, Math.min(size, fileSize - offset)));
                }
                if (!wav && id.equals("SSND") && size >= 8 && offset + 8 <= fileSize) {
                    long ssndOffset = in.readInt() & 0xFFFFFFFFL;
                    long start = offset + 8 + ssndOffset;
                    if (start > fileSize) return Optional.empty();
                    return Optional.of(new Samples(start, Math.max(0, Math.min(size - 8 - ssndOffset, fileSize - start))));
                }
                offset += size + (size % 2);
            }
            return Optional.empty();
        }
    }

    /** What the chunks tell (Perl: the info hash) */
    private static final class Info {
        long songLengthMs, bitrate, audioOffset;
        int samplerate, channels, bitsPerSample;
        boolean id3;
    }

    /** Perl: _parse_wav */
    private static void parseWav(RandomAccessFile in, long fileSize, Info info, Map<String, Object> tags,
                                 boolean withCover) throws IOException {
        long offset = 12;
        while (offset < fileSize - 8) {
            in.seek(offset);
            byte[] header = new byte[8];
            if (in.read(header) < 8) return;
            String id = new String(header, 0, 4, StandardCharsets.ISO_8859_1);
            long size = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xFFFFFFFFL;
            // Adjust for padding
            if (size % 2 != 0) size++;
            offset += 8;
            switch (id) {
                case "data" -> {
                    info.audioOffset = offset;
                    // Calculate duration, unless we already know it (i.e. from 'fact')
                    if (info.songLengthMs == 0 && info.bitrate > 0) {
                        info.songLengthMs = (long) ((size / (info.bitrate / 8.0)) * 1000) & 0xFFFFFFFFL;
                    }
                    if (size > fileSize - offset) return;
                }
                case "id3 ", "ID3 ", "ID32" -> {
                    if (hasId3(in, offset)) {
                        info.id3 = true;
                        tags.putAll(Id3Tags.readAt(in, offset, withCover));
                    }
                }
                default -> {
                    if (size > fileSize - offset) return;
                    byte[] chunk = new byte[(int) size];
                    in.seek(offset);
                    in.readFully(chunk);
                    ByteBuffer buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN);
                    switch (id) {
                        case "fmt " -> {
                            buf.getShort(); // format
                            info.channels = buf.getShort() & 0xffff;
                            info.samplerate = buf.getInt();
                            info.bitrate = (buf.getInt() & 0xFFFFFFFFL) * 8;
                            buf.getShort(); // block align
                            info.bitsPerSample = buf.getShort() & 0xffff;
                        }
                        case "LIST" -> parseList(chunk, size, tags);
                        case "fact" -> {
                            // A 4-byte fact chunk in a non-PCM wav is the number of samples
                            if (size == 4 && info.samplerate > 0) {
                                long samples = buf.getInt() & 0xFFFFFFFFL;
                                info.songLengthMs = samples * 1000 / info.samplerate;
                            }
                        }
                        default -> {
                            // PEAK, padding and unknown chunks: not needed by the scan
                        }
                    }
                }
            }
            offset += size;
        }
    }

    /** Perl: _parse_wav_list — LIST INFO: four-letter keys, values without trailing NULs */
    private static void parseList(byte[] chunk, long size, Map<String, Object> tags) {
        if (chunk.length < 4 || !new String(chunk, 0, 4, StandardCharsets.ISO_8859_1).equals("INFO")) return;
        int pos = 4;
        while (pos + 8 <= size && pos + 8 <= chunk.length) {
            String key = new String(chunk, pos, 4, StandardCharsets.ISO_8859_1);
            long len = ByteBuffer.wrap(chunk, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xFFFFFFFFL;
            pos += 8;
            // Bug 12250, apparently some WAV files don't use the padding byte
            if (len > size - pos || pos + len > chunk.length) break;
            int end = (int) (pos + len);
            int valueEnd = end;
            // Bug 14946, Strip any nulls from the end of the value
            while (valueEnd > pos && chunk[valueEnd - 1] == 0) valueEnd--;
            tags.put(key, text(chunk, pos, valueEnd - pos));
            pos = end;
            // Handle padding
            if (len % 2 != 0) pos++;
        }
    }

    /** Perl: _parse_aiff */
    private static void parseAiff(RandomAccessFile in, long fileSize, Info info, Map<String, Object> tags,
                                  boolean withCover) throws IOException {
        long offset = 12;
        while (offset < fileSize - 8) {
            in.seek(offset);
            byte[] header = new byte[8];
            if (in.read(header) < 8) return;
            String id = new String(header, 0, 4, StandardCharsets.ISO_8859_1);
            long size = ByteBuffer.wrap(header, 4, 4).getInt();
            if (size % 2 != 0) size++;
            offset += 8;
            switch (id) {
                case "SSND" -> {
                    byte[] ssnd = new byte[8];
                    in.readFully(ssnd);
                    long ssndOffset = ByteBuffer.wrap(ssnd).getInt();
                    info.audioOffset = offset + 8 + ssndOffset;
                }
                case "id3 ", "ID3 ", "ID32" -> {
                    if (hasId3(in, offset)) {
                        info.id3 = true;
                        tags.putAll(Id3Tags.readAt(in, offset, withCover));
                    }
                    // Seen ID3 chunks with the chunk size in little-endian instead of big-endian
                    if (size < 0 || offset + size > fileSize) return;
                }
                default -> {
                    if (size < 0 || size > fileSize - offset) return;
                    if (id.equals("COMM")) {
                        byte[] chunk = new byte[(int) size];
                        in.seek(offset);
                        in.readFully(chunk);
                        ByteBuffer buf = ByteBuffer.wrap(chunk);
                        int channels = buf.getShort() & 0xffff;
                        long frames = buf.getInt() & 0xFFFFFFFFL;
                        int bits = buf.getShort() & 0xffff;
                        double samplerate = ieeeExtended(chunk, 8);
                        info.channels = channels;
                        info.bitsPerSample = bits;
                        info.samplerate = (int) samplerate;
                        info.bitrate = (long) (samplerate * channels * bits);
                        info.songLengthMs = (long) (((frames * 1.0) / samplerate) * 1000);
                    }
                }
            }
            offset += size;
        }
    }

    /** Perl: the ID3 header check of the ID3 chunk */
    private static boolean hasId3(RandomAccessFile in, long offset) throws IOException {
        byte[] b = new byte[10];
        in.seek(offset);
        return in.read(b) == 10 && Id3Tags.v2Size(b) > 0;
    }

    /** Perl: buffer_get_ieee_float — an 80-bit IEEE 754 extended float (big endian) */
    static double ieeeExtended(byte[] b, int pos) {
        int exponent = ((b[pos] & 0x7f) << 8) | (b[pos + 1] & 0xff);
        long mantissa = 0;
        for (int i = 0; i < 8; i++) mantissa = (mantissa << 8) | (b[pos + 2 + i] & 0xff);
        if (exponent == 0 && mantissa == 0) return 0;
        double value = (mantissa >>> 11) * Math.pow(2, exponent - 16383 - 52);
        return (b[pos] & 0x80) != 0 ? -value : value;
    }

    /** The bytes of a LIST value: UTF-8 if they are, else ISO-8859-1 */
    private static String text(byte[] bytes, int offset, int length) {
        try {
            CharBuffer decoded = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, length));
            return decoded.toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, offset, length, StandardCharsets.ISO_8859_1);
        }
    }
}
