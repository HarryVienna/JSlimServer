package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WMA, the audio of an ASF file (Perl: Slim::Formats::WMA getTag; Audio::Scan 1.02 src/asf.c _asf_parse and the
 * parse functions of the header objects — as bundled with LMS 8.3.0): the length from the file properties less the
 * preroll, the bitrate as the maximum bitrate, the stream values of the first stream, the tags of the content
 * description, the extended content description and the metadata library.
 * <p>
 * The content type: wmap for WMA Professional, wmal for WMA Lossless.
 */
public final class WmaFormat {

    private static final String HEADER = "75b22630-668e-11cf-a6d9-00aa0062ce6c";
    private static final String CONTENT_DESCRIPTION = "75b22633-668e-11cf-a6d9-00aa0062ce6c";
    private static final String FILE_PROPERTIES = "8cabdca1-a947-11cf-8ee4-00c00c205365";
    private static final String STREAM_PROPERTIES = "b7dc0791-a9b7-11cf-8ee6-00c00c205365";
    private static final String HEADER_EXTENSION = "5fbf03b5-a92e-11cf-8ee3-00c00c205365";
    private static final String METADATA = "c5f8cbea-5baf-4877-8467-aa8c44fa4cca";
    private static final String EXTENDED_STREAM_PROPERTIES = "14e6a5cb-c672-4332-8399-a96952065b5a";
    private static final String EXTENDED_CONTENT_DESCRIPTION = "d2d0a440-e307-11d2-97f0-00a0c95ea850";
    private static final String CODEC_LIST = "86d15240-311d-11d0-a3a4-00a0c90348f6";
    private static final String STREAM_BITRATE_PROPERTIES = "7bf875ce-468d-11d1-8d82-006097c9a2b2";
    private static final String METADATA_LIBRARY = "44231c94-9498-49d1-a141-1d134e457054";
    private static final String DATA = "75b22636-668e-11cf-a6d9-00aa0062ce6c";
    private static final String AUDIO_MEDIA = "f8699e40-5b4d-11cf-a8fd-00805f5c442b";

    private static final int TYPE_UNICODE = 0, TYPE_BYTE = 1, TYPE_BOOL = 2, TYPE_DWORD = 3, TYPE_QWORD = 4,
            TYPE_WORD = 5, TYPE_GUID = 6;

    /** Perl: Slim::Formats::WMA %tagMapping (a later name wins where two map to the same tag) */
    private static final String[][] TAG_MAPPING = {
            {"Author", "ARTIST"}, {"Title", "TITLE"}, {"WM/BeatsPerMinute", "BPM"}, {"WM/AlbumArtist", "ALBUMARTIST"},
            {"WM/AlbumTitle", "ALBUM"}, {"WM/Composer", "COMPOSER"}, {"WM/Conductor", "CONDUCTOR"},
            {"WM/Genre", "GENRE"}, {"WM/TrackNumber", "TRACKNUM"}, {"WM/PartOfACompilation", "COMPILATION"},
            {"compilation", "COMPILATION"}, {"Compilation", "COMPILATION"}, {"WM/IsCompilation", "COMPILATION"},
            {"Description", "COMMENT"}, {"replaygain_track_gain", "REPLAYGAIN_TRACK_GAIN"},
            {"replaygain_track_peak", "REPLAYGAIN_TRACK_PEAK"}, {"replaygain_album_gain", "REPLAYGAIN_ALBUM_GAIN"},
            {"replaygain_album_peak", "REPLAYGAIN_ALBUM_PEAK"}, {"WM/PartOfSet", "DISC"},
            {"WM/ArtistSortOrder", "ARTISTSORT"}, {"WM/AlbumSortOrder", "ALBUMSORT"}, {"WM/Comments", "COMMENT"},
            {"WM/Lyrics", "LYRICS"}, {"WM/Year", "YEAR"},
            {"MusicBrainz/Album Artist Id", "MUSICBRAINZ_ALBUMARTIST_ID"},
            {"MusicBrainz/Album Id", "MUSICBRAINZ_ALBUM_ID"}, {"MusicBrainz/Album Status", "MUSICBRAINZ_ALBUM_STATUS"},
            {"MusicBrainz/Album Type", "MUSICBRAINZ_ALBUM_TYPE"}, {"MusicBrainz/Artist Id", "MUSICBRAINZ_ARTIST_ID"},
            {"MusicBrainz/Track Id", "MUSICBRAINZ_ID"}, {"MusicBrainz/TRM Id", "MUSICBRAINZ_TRM_ID"},
    };

    private WmaFormat() {
    }

    /** A WM/Picture (Perl: _parse_picture) — the image, or its size when the artwork is not read */
    private record AsfPicture(int type, String mimeType, long length, Optional<byte[]> data) {
    }

    /** What the header objects tell (Perl: the info hash of Audio::Scan) */
    private static final class Info {
        long songLengthMs = -1, maxBitrate;
        boolean lossless, professional;
        /** Perl: asf->valid_profiles, kept across the audio streams, and the dlna_profile stored last */
        int validProfiles;
        String dlnaProfile;
        /** the streams by number, in the order they were first named */
        final Map<Integer, Map<String, Long>> streams = new LinkedHashMap<>();
        final Map<String, Object> tags = new LinkedHashMap<>();

        Map<String, Long> stream(int number) {
            return streams.computeIfAbsent(number, n -> new LinkedHashMap<>());
        }
    }

    /** Perl: WMA getTag — empty without a length */
    public static Optional<FileMetadata> read(Path file, boolean withCover) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            if (fileSize < 30) return Optional.empty();
            ByteBuffer head = read(in, 0, 30);
            if (!guid(head).equals(HEADER)) return Optional.empty();
            long headerSize = head.getLong();
            long objects = head.getInt() & 0xFFFFFFFFL;
            head.get();
            if (head.get() != 0x02) return Optional.empty();

            Info info = new Info();
            long offset = 30;
            for (long n = 0; n < objects; n++) {
                if (offset + 24 > fileSize) break;
                ByteBuffer obj = read(in, offset, 24);
                String id = guid(obj);
                long size = obj.getLong();
                if (size < 24 || offset + size > fileSize) break;
                ByteBuffer b = read(in, offset + 24, size - 24);
                try {
                    switch (id) {
                        case CONTENT_DESCRIPTION -> contentDescription(b, info);
                        case FILE_PROPERTIES -> fileProperties(b, info);
                        case STREAM_PROPERTIES -> streamProperties(b, info);
                        case EXTENDED_CONTENT_DESCRIPTION -> extendedContentDescription(b, info, withCover);
                        case CODEC_LIST -> codecList(b, info);
                        case STREAM_BITRATE_PROPERTIES -> streamBitrates(b, info);
                        case HEADER_EXTENSION -> {
                            if (!headerExtension(b, size, info, withCover)) n = objects;
                        }
                        default -> {
                            // skipped
                        }
                    }
                } catch (RuntimeException e) {
                    // Perl: a broken object ends the parse; what was read stays
                    break;
                }
                offset += size;
            }
            if (info.songLengthMs <= 0) return Optional.empty();
            // the Data object follows the header
            long audioOffset = headerSize + 50;

            Map<String, Object> tags = info.tags;
            Object pictures = tags.remove("WM/Picture");
            for (String[] map : TAG_MAPPING) {
                if (tags.containsKey(map[0])) tags.put(map[1], tags.remove(map[0]));
            }
            // Perl: Formats::WMA — "Sometimes the BPM is not an integer": $tags->{BPM} = int($tags->{BPM})
            if (tags.get("BPM") instanceof String bpm) tags.put("BPM", String.valueOf(leadingInteger(bpm)));
            TrackTags.Builder builder = new TrackTags.Builder();
            boolean vbr = truthy(tags.remove("IsVBR"));
            Id3Tags.addTo(tags, builder);
            if (info.professional) builder.set("CONTENT_TYPE", List.of("wmap"));
            else if (info.lossless) builder.set("CONTENT_TYPE", List.of("wmal"));
            if (info.lossless) builder.set("LOSSLESS", List.of("1"));

            Map<String, Long> stream = info.streams.isEmpty() ? Map.of() : info.streams.values().iterator().next();
            Optional<FileMetadata.Picture> cover = pictures(pictures).stream()
                    .min(Comparator.comparingInt(AsfPicture::type))
                    .map(p -> new FileMetadata.Picture(p.type(), p.mimeType(), p.length(), p.data()));
            FileMetadata.Audio audio = new FileMetadata.Audio(info.songLengthMs, info.maxBitrate,
                    vbr ? Optional.of(1) : Optional.empty(), stream.getOrDefault("samplerate", 0L).intValue(),
                    Optional.ofNullable(stream.get("bits_per_sample")).map(Long::intValue),
                    Optional.ofNullable(stream.get("channels")).map(Long::intValue), audioOffset, fileSize,
                    Optional.empty(), Optional.ofNullable(info.dlnaProfile));   // Perl: DLNA_PROFILE
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    /** Perl: _parse_content_description — five lengths, then the texts */
    private static void contentDescription(ByteBuffer b, Info info) {
        String[] fields = {"Title", "Author", "Copyright", "Description", "Rating"};
        int[] len = new int[5];
        for (int i = 0; i < 5; i++) len[i] = b.getShort() & 0xffff;
        for (int i = 0; i < 5; i++) {
            if (len[i] > 0) put(info.tags, fields[i], utf16(b, len[i]));
        }
    }

    /** Perl: _parse_file_properties — the length less the preroll, the maximum bitrate */
    private static void fileProperties(ByteBuffer b, Info info) {
        b.position(b.position() + 16 + 8 + 8 + 8);
        long playDuration = b.getLong();
        b.getLong(); // send duration
        long preroll = b.getLong();
        int flags = b.getInt();
        b.getInt();
        b.getInt();
        info.maxBitrate = b.getInt() & 0xFFFFFFFFL;
        boolean broadcast = (flags & 0x01) != 0;
        if (!broadcast) info.songLengthMs = Long.divideUnsigned(playDuration, 10000) - preroll;
    }

    private static final int WMA_BASE = 1, WMA_FULL = 2, WMA_PRO = 4, WMA_LSL = 8, WMA_LSL_MULT5 = 16;

    /**
     * Audio::Scan 1.02 asf.c _parse_stream_properties — the DLNA profiles the codec allows, narrowed by channels,
     * samplerate and the maximum bitrate of the file; the first left wins (WMABASE, WMAFULL, WMAPRO, WMALSL,
     * WMALSL_MULT5)
     */
    static void dlnaProfile(Info info, int codecId, int channels, long samplerate) {
        info.validProfiles = validProfiles(info.validProfiles, codecId, channels, samplerate, info.maxBitrate);
        String profile = profile(info.validProfiles);
        // Perl stores a profile only if one is left; an earlier one stays otherwise
        if (profile != null) info.dlnaProfile = profile;
    }

    /** The profiles still valid after an audio stream (Perl: asf->valid_profiles) */
    static int validProfiles(int valid, int codecId, int channels, long samplerate, long maxBitrate) {
        switch (codecId) {
            case 0x0161 -> valid |= WMA_BASE | WMA_FULL;
            case 0x0162 -> valid |= WMA_PRO;
            case 0x0163 -> valid |= WMA_LSL;
            default -> { }
        }
        if (channels > 2) {
            valid &= ~(WMA_BASE | WMA_FULL);
            if (codecId == 0x0163) {
                valid &= ~WMA_LSL;
                valid |= WMA_LSL_MULT5;
            }
        }
        if (samplerate > 48000) {
            valid &= ~(WMA_BASE | WMA_FULL);
            if (samplerate > 96000) valid &= ~(WMA_PRO | WMA_LSL | WMA_LSL_MULT5);
        }
        if (maxBitrate > 192999) {
            valid &= ~WMA_BASE;
            if (maxBitrate > 384999) {
                valid &= ~WMA_FULL;
                if (maxBitrate > 1499999) valid &= ~(WMA_PRO | WMA_LSL | WMA_LSL_MULT5);
            }
        }
        return valid;
    }

    /** The first valid profile, null for none */
    static String profile(int valid) {
        if ((valid & WMA_BASE) != 0) return "WMABASE";
        if ((valid & WMA_FULL) != 0) return "WMAFULL";
        if ((valid & WMA_PRO) != 0) return "WMAPRO";
        if ((valid & WMA_LSL) != 0) return "WMALSL";
        if ((valid & WMA_LSL_MULT5) != 0) return "WMALSL_MULT5";
        return null;
    }

    /** Perl: _parse_stream_properties — WAVEFORMATEX of an audio stream */
    private static void streamProperties(ByteBuffer b, Info info) {
        String type = guid(b);
        guid(b); // error correction
        b.getLong(); // time offset
        int typeDataLen = b.getInt();
        int ecDataLen = b.getInt();
        int flags = b.getShort() & 0xffff;
        int number = flags & 0x7f;
        b.getInt();
        ByteBuffer data = b.slice(b.position(), typeDataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.position(b.position() + typeDataLen + ecDataLen);
        Map<String, Long> stream = info.stream(number);
        if (type.equals(AUDIO_MEDIA)) {
            int codecId = data.getShort() & 0xffff;
            int channels = data.getShort() & 0xffff;
            long samplerate = data.getInt() & 0xFFFFFFFFL;
            stream.put("channels", (long) channels);
            stream.put("samplerate", samplerate);
            dlnaProfile(info, codecId, channels, samplerate);
            data.getInt(); // avg bytes per sec
            data.getShort(); // block alignment
            stream.put("bits_per_sample", (long) (data.getShort() & 0xffff));
        }
    }

    /** Perl: _parse_extended_content_description — named values; WM/Picture as a picture */
    private static void extendedContentDescription(ByteBuffer b, Info info, boolean withCover) {
        int count = b.getShort() & 0xffff;
        while (count-- > 0) {
            int nameLen = b.getShort() & 0xffff;
            String key = utf16(b, nameLen);
            int type = b.getShort() & 0xffff;
            int valueLen = b.getShort() & 0xffff;
            Object value = switch (type) {
                case TYPE_UNICODE -> utf16(b, valueLen);
                case TYPE_BYTE -> key.equals("WM/Picture") ? picture(b, withCover) : bytes(b, valueLen);
                case TYPE_BOOL, TYPE_DWORD -> String.valueOf(b.getInt());
                case TYPE_QWORD -> String.valueOf(b.getLong());
                case TYPE_WORD -> String.valueOf(b.getShort());
                default -> {
                    b.position(b.position() + valueLen);
                    yield null;
                }
            };
            if (value != null) put(info.tags, key, value);
        }
    }

    /** Perl: _parse_codec_list — "Lossless" or "Professional" in a codec's name */
    private static void codecList(ByteBuffer b, Info info) {
        b.position(b.position() + 16);
        long count = b.getInt() & 0xFFFFFFFFL;
        while (count-- > 0) {
            b.getShort(); // type
            String name = utf16(b, (b.getShort() & 0xffff) * 2);
            if (name.contains("Lossless")) info.lossless = true;
            if (name.contains("Professional")) info.professional = true;
            utf16(b, (b.getShort() & 0xffff) * 2);
            int infoLen = b.getShort() & 0xffff;
            b.position(b.position() + infoLen);
        }
    }

    /** Perl: _parse_stream_bitrate_properties — names the streams (their order decides the first) */
    private static void streamBitrates(ByteBuffer b, Info info) {
        int count = b.getShort() & 0xffff;
        while (count-- > 0) {
            int number = b.getShort() & 0x7f;
            info.stream(number).put("avg_bitrate", b.getInt() & 0xFFFFFFFFL);
        }
    }

    /** Perl: _parse_header_extension — false for a broken one (the parse ends) */
    private static boolean headerExtension(ByteBuffer b, long len, Info info, boolean withCover) {
        b.position(b.position() + 18);
        long extSize = b.getInt();
        if (extSize > 0 && (extSize < 24 || extSize != len - 46)) return false;
        while (extSize > 0) {
            int start = b.position();
            String id = guid(b);
            long size = b.getLong();
            extSize -= size;
            ByteBuffer o = b.slice(b.position(), (int) (size - 24)).order(ByteOrder.LITTLE_ENDIAN);
            switch (id) {
                case METADATA -> metadata(o, info, false, withCover);
                case METADATA_LIBRARY -> metadata(o, info, true, withCover);
                case EXTENDED_STREAM_PROPERTIES -> extendedStreamProperties(o, size, info);
                default -> {
                    // skipped
                }
            }
            b.position(start + (int) size);
        }
        return true;
    }

    /**
     * Perl: _parse_metadata and _parse_metadata_library — values of a stream go to the stream; the others of the
     * library are tags (those of the metadata object are info, not tags)
     */
    private static void metadata(ByteBuffer b, Info info, boolean library, boolean withCover) {
        int count = b.getShort() & 0xffff;
        while (count-- > 0) {
            b.getShort();
            int number = b.getShort() & 0xffff;
            int nameLen = b.getShort() & 0xffff;
            int type = b.getShort() & 0xffff;
            long dataLen = b.getInt() & 0xFFFFFFFFL;
            String key = utf16(b, nameLen);
            Object value = switch (type) {
                case TYPE_UNICODE -> utf16(b, (int) dataLen);
                case TYPE_BYTE -> library && key.equals("WM/Picture") ? picture(b, withCover) : bytes(b, (int) dataLen);
                case TYPE_BOOL, TYPE_WORD -> String.valueOf(b.getShort());
                case TYPE_DWORD -> String.valueOf(b.getInt());
                case TYPE_QWORD -> String.valueOf(b.getLong());
                case TYPE_GUID -> library ? guid(b) : skip(b, dataLen);
                default -> skip(b, dataLen);
            };
            if (value == null) continue;
            if (number > 0) {
                Long n = value instanceof String s ? parseLong(s) : null;
                if (n != null) info.stream(number).put(key, n);
                else info.stream(number);
            } else if (library) {
                put(info.tags, key, value);
            }
        }
    }

    /** Perl: _parse_extended_stream_properties — names the stream; an embedded stream properties object */
    private static void extendedStreamProperties(ByteBuffer b, long len, Info info) {
        b.position(b.position() + 8 + 8);
        long bitrate = b.getInt() & 0xFFFFFFFFL;
        b.position(b.position() + 4 * 6 + 4);
        int number = b.getShort() & 0xffff;
        b.getShort();
        b.getLong();
        int nameCount = b.getShort() & 0xffff;
        int payloadCount = b.getShort() & 0xffff;
        info.stream(number).put("bitrate", bitrate);
        len -= 88;
        while (nameCount-- > 0) {
            b.getShort();
            int nameLen = b.getShort() & 0xffff;
            b.position(b.position() + nameLen);
            len -= 4 + nameLen;
        }
        while (payloadCount-- > 0) {
            b.position(b.position() + 18);
            long payloadLen = b.getInt() & 0xFFFFFFFFL;
            b.position(b.position() + (int) payloadLen);
            len -= 22 + payloadLen;
        }
        if (len > 0) {
            b.position(b.position() + 24);
            streamProperties(b, info);
        }
    }

    /** Perl: _parse_picture — type, length, MIME type, description, the image */
    private static AsfPicture picture(ByteBuffer b, boolean withCover) {
        int type = b.get() & 0xff;
        long length = b.getInt() & 0xFFFFFFFFL;
        String mime = utf16z(b);
        utf16z(b);
        Optional<byte[]> data = Optional.empty();
        if (withCover) {
            byte[] image = new byte[(int) length];
            b.get(image);
            data = Optional.of(image);
        } else {
            b.position(b.position() + (int) length);
        }
        return new AsfPicture(type, mime, length, data);
    }

    private static List<AsfPicture> pictures(Object value) {
        List<AsfPicture> all = new ArrayList<>();
        if (value instanceof AsfPicture p) all.add(p);
        if (value instanceof List<?> list) for (Object item : list) if (item instanceof AsfPicture p) all.add(p);
        return all;
    }

    /** Perl: _store_tag — a second value of the same name makes a list */
    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> tags, String key, Object value) {
        Object existing = tags.get(key);
        if (existing == null) {
            tags.put(key, value);
        } else if (existing instanceof List<?> list) {
            ((List<Object>) list).add(value);
        } else {
            List<Object> both = new ArrayList<>();
            both.add(existing);
            both.add(value);
            tags.put(key, both);
        }
    }

    /**
     * Perl: buffer_get_utf16_as_utf8 — UTF-16LE of the given length; it stops after the first NUL (the bytes after it
     * are not consumed, as in Audio::Scan)
     */
    private static String utf16(ByteBuffer b, int len) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < len; i += 2) {
            if (len - i < 2) {
                b.get();
                break;
            }
            char c = b.getChar();
            if (c == 0) break;
            s.append(c);
        }
        return s.toString();
    }

    /** A double-NUL-terminated UTF-16LE string (Perl: the strings of _parse_picture) */
    private static String utf16z(ByteBuffer b) {
        StringBuilder s = new StringBuilder();
        while (b.remaining() >= 2) {
            char c = b.getChar();
            if (c == 0) break;
            s.append(c);
        }
        return s.toString();
    }

    private static String bytes(ByteBuffer b, int len) {
        byte[] data = new byte[len];
        b.get(data);
        return new String(data, StandardCharsets.ISO_8859_1);
    }

    private static Object skip(ByteBuffer b, long len) {
        b.position(b.position() + (int) len);
        return null;
    }

    /** A GUID as Audio::Scan prints it (the first three parts little endian) */
    private static String guid(ByteBuffer b) {
        long d1 = b.getInt() & 0xFFFFFFFFL;
        int d2 = b.getShort() & 0xffff;
        int d3 = b.getShort() & 0xffff;
        byte[] d4 = new byte[8];
        b.get(d4);
        return String.format("%08x-%04x-%04x-%02x%02x-%02x%02x%02x%02x%02x%02x", d1, d2, d3, d4[0], d4[1], d4[2],
                d4[3], d4[4], d4[5], d4[6], d4[7]);
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length) throws IOException {
        byte[] data = new byte[(int) length];
        in.seek(offset);
        in.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static Long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The whole number a text begins with ("120.5" → 120), 0 if none (Perl: int() of a string) */
    private static long leadingInteger(String s) {
        Matcher m = Pattern.compile("^\\s*([+-]?\\d+)").matcher(s);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    /**
     * Perl's truth of an attribute value: a text unless "" or "0"; anything else (the bytes of a binary attribute,
     * a reference in Perl) is true
     */
    private static boolean truthy(Object value) {
        if (value == null) return false;
        if (value instanceof String s) return !s.isEmpty() && !s.equals("0");
        return true;
    }
}
