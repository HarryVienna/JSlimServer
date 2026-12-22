package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MP4 audio: AAC and ALAC in .m4a/.mp4/.m4b (Perl: Slim::Formats::Movie getTag, _doTagMapping, Slim::Formats readTags
 * for LEADING_MDAT; Audio::Scan 1.02 src/mp4.c _mp4_parse, _mp4_read_box, the parse functions of mvhd, tkhd, mdhd,
 * mp4a, esds, alac, meta, ilst — as bundled with LMS 8.3.0).
 * <p>
 * The content type follows Perl: alc for ALAC, mp4x (alcx) when the audio comes before the movie header (a leading
 * mdat, as ffmpeg writes), sls for HD-AAC. An ADTS .aac file: AacFormat.
 */
public final class Mp4Format {

    /** Perl: Slim::Formats::Movie %tagMapping — each name also in upper case */
    private static final String[][] TAG_MAPPING = {
            {"AART", "ALBUMARTIST"}, {"ALB", "ALBUM"}, {"ART", "ARTIST"}, {"CMT", "COMMENT"}, {"COVR", "ARTWORK"},
            {"CON", "CONDUCTOR"}, {"CPIL", "COMPILATION"}, {"DAY", "YEAR"}, {"GNRE", "GENRE"}, {"GEN", "GENRE"},
            {"LYR", "LYRICS"}, {"NAM", "TITLE"}, {"SOAA", "ALBUMARTISTSORT"}, {"SOAL", "ALBUMSORT"},
            {"SOAR", "ARTISTSORT"}, {"SOCO", "COMPOSERSORT"}, {"SONM", "TITLESORT"}, {"TMPO", "BPM"},
            {"TRKN", "TRACKNUM"}, {"WRT", "COMPOSER"}, {"MusicBrainz Album Artist", "ALBUMARTIST"},
            {"MusicBrainz Track Id", "MUSICBRAINZ_ID"}, {"MusicBrainz Sortname", "ARTISTSORT"},
    };
    private static final Pattern FOUR_DIGITS = Pattern.compile("^.*(\\d\\d\\d\\d).*$", Pattern.DOTALL);
    private static final int[] SAMPLERATES = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000,
            11025, 8000, 7350, 0, 0, 0};

    private Mp4Format() {
    }

    /** What the boxes tell (Perl: the info hash of Audio::Scan) */
    private static final class Info {
        long fileSize, songLengthMs = -1, avgBitrate = -1, audioOffset = -1, position;
        long mvTimescale;
        int samplerate;
        boolean seenMoov, leadingMdat;
        /** Perl: mp4->audio_object_type, ->samplerate and ->channels as the last esds set them (0: none) */
        int dlnaObjectType, dlnaSamplerate, dlnaChannels;
        final List<Map<String, Object>> tracks = new ArrayList<>();
        Map<String, Object> current;
        final Map<String, Object> tags = new LinkedHashMap<>();
        Optional<byte[]> cover = Optional.empty();
        long coverLength = -1;
    }

    /** Perl: Movie getTag — empty without a length, or for a file with a video track */
    public static Optional<FileMetadata> read(Path file, boolean withCover) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            Info info = new Info();
            info.fileSize = in.length();
            long offset = 0;
            while (offset < info.fileSize) {
                long size = box(in, offset, info.fileSize, info, withCover);
                if (size <= 0) break;
                offset += size;
            }
            if (info.songLengthMs <= 0) return Optional.empty();
            // skip files with video tracks
            if (info.tracks.stream().anyMatch(t -> t.containsKey("width"))) return Optional.empty();
            // if no bitrate was found (i.e. ALAC), calculate based on file_size/song_length_ms
            if (info.avgBitrate < 0 && info.audioOffset >= 0) {
                long songLengthMs = info.songLengthMs & 0xFFFFFFFFL;
                info.avgBitrate = (long) ((((info.fileSize - info.audioOffset) & 0xFFFFFFFFL) * 1.0 / songLengthMs)
                        * 8000) & 0xFFFFFFFFL;
            }

            Map<String, Object> tags = info.tags;
            // map the existing tag names to the expected tag names
            for (String[] map : TAG_MAPPING) {
                for (String name : new String[]{map[0], map[0].toUpperCase(Locale.ROOT)}) {
                    if (tags.containsKey(name)) {
                        tags.put(map[1], tags.remove(name));
                        break;
                    }
                }
            }
            // Parse the date down to just the year
            if (tags.get("YEAR") instanceof String year) {
                Matcher m = FOUR_DIGITS.matcher(year);
                if (m.matches()) tags.put("YEAR", m.group(1));
            }
            // Unroll the disc info
            if (tags.remove("DISK") instanceof String disk && !disk.isEmpty()) {
                String[] parts = disk.split("/");
                tags.put("DISC", parts[0]);
                if (parts.length > 1) tags.put("DISCC", parts[1]);
            }
            Optional<FileMetadata.Picture> cover = Optional.empty();
            if (tags.remove("ARTWORK") != null && info.coverLength > 0) {
                cover = Optional.of(new FileMetadata.Picture(3, "image/jpeg", info.coverLength, info.cover));
            }

            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            Integer samplesize = null, channels = null;
            Optional<Integer> vbrScale = Optional.empty();
            String contentType = "mp4";
            if (!info.tracks.isEmpty()) {
                Map<String, Object> track = info.tracks.getFirst();
                samplesize = (Integer) track.get("bits_per_sample");
                channels = (Integer) track.get("channels");
                // If encoding is alac, the file is lossless
                if ("alac".equals(track.get("encoding"))) {
                    builder.set("LOSSLESS", List.of("1"));
                    vbrScale = Optional.of(1);
                    contentType = "alc";
                }
                // Check for HD-AAC file, if the file has 2 tracks and AOTs of 2/37
                if (track.get("audio_object_type") instanceof Integer aot && info.tracks.size() > 1
                        && aot == 2 && Integer.valueOf(37).equals(info.tracks.get(1).get("audio_object_type"))) {
                    builder.set("LOSSLESS", List.of("1"));
                    vbrScale = Optional.of(1);
                    samplesize = (Integer) info.tracks.get(1).get("bits_per_sample");
                    contentType = "sls";
                }
            }
            // Perl: readTags — a leading mdat: mp4x (alcx)
            if (info.leadingMdat && !contentType.equals("sls")) contentType = contentType.equals("alc") ? "alcx" : "mp4x";
            builder.set("CONTENT_TYPE", List.of(contentType));
            // Perl: Movie getTag — DLNA_PROFILE = dlna_profile || undef
            long bitrate = Math.max(info.avgBitrate, 0);
            String dlnaProfile = dlnaProfile(info.leadingMdat,
                    info.dlnaObjectType, info.dlnaSamplerate > 0 ? info.dlnaSamplerate : info.samplerate,
                    info.dlnaChannels > 0 ? info.dlnaChannels : channels != null ? channels : 0, bitrate);
            FileMetadata.Audio audio = new FileMetadata.Audio(info.songLengthMs, bitrate,
                    vbrScale, info.samplerate, Optional.ofNullable(samplesize), Optional.ofNullable(channels), 0,
                    info.fileSize, Optional.empty(), Optional.ofNullable(dlnaProfile));
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    /** Perl: _mp4_read_box — the size the caller moves on by (a container: its header only) */
    private static long box(RandomAccessFile in, long offset, long end, Info info, boolean withCover)
            throws IOException {
        if (end - offset < 8) return 0;
        in.seek(offset);
        byte[] head = new byte[16];
        int read = in.read(head, 0, (int) Math.min(16, end - offset));
        if (read < 8) return 0;
        long size = ByteBuffer.wrap(head, 0, 4).getInt() & 0xFFFFFFFFL;
        String type = new String(head, 4, 4, StandardCharsets.ISO_8859_1);
        int hsize = 8;
        if (size == 1 && read >= 16) {
            size = ByteBuffer.wrap(head, 8, 8).getLong();
            hsize = 16;
        } else if (size == 0) {
            size = end - offset;
        }
        long body = offset + hsize;
        long rsize = size - hsize;
        switch (type) {
            case "moov", "edts", "mdia", "minf", "dinf", "stbl", "udta" -> {
                return hsize;
            }
            case "trak" -> {
                return hsize;
            }
            case "mvhd" -> {
                info.seenMoov = true;
                ByteBuffer b = read(in, body, rsize);
                int version = b.get();
                b.position(4);
                if (version == 0) {
                    b.position(b.position() + 8);
                    info.mvTimescale = b.getInt() & 0xFFFFFFFFL;
                    info.songLengthMs = (long) (((b.getInt() & 0xFFFFFFFFL) * 1.0 / info.mvTimescale) * 1000);
                } else {
                    b.position(b.position() + 16);
                    info.mvTimescale = b.getInt() & 0xFFFFFFFFL;
                    info.songLengthMs = (long) ((b.getLong() * 1.0 / info.mvTimescale) * 1000);
                }
            }
            case "tkhd" -> {
                ByteBuffer b = read(in, body, rsize);
                int version = b.get();
                b.position(4);
                Map<String, Object> track = new LinkedHashMap<>();
                b.position(b.position() + (version == 0 ? 8 : 16));
                track.put("id", b.getInt());
                b.position(b.position() + 4 + (version == 0 ? 4 : 8) + 52);
                double width = (b.getShort() & 0xffff) + (b.getShort() & 0xffff) / 65536.0;
                if (width > 0) track.put("width", width);
                info.tracks.add(track);
                info.current = track;
            }
            case "mdhd" -> {
                ByteBuffer b = read(in, body, rsize);
                int version = b.get();
                b.position(4 + (version == 0 ? 8 : 16));
                long timescale = b.getInt() & 0xFFFFFFFFL;
                info.samplerate = (int) timescale;
                // Skip duration, if have song_length_ms from mvhd
                if (info.songLengthMs < 0) {
                    long duration = version == 0 ? b.getInt() & 0xFFFFFFFFL : b.getLong();
                    info.songLengthMs = (long) ((duration * 1.0 / timescale) * 1000);
                }
            }
            case "stsd" -> {
                return 8 + hsize;
            }
            case "mp4a", "alac" -> {
                ByteBuffer b = read(in, body, 28);
                if (info.current != null) {
                    info.current.put("encoding", type);
                    b.position(16);
                    info.current.put("channels", b.getShort() & 0xffff);
                    info.current.put("bits_per_sample", b.getShort() & 0xffff);
                }
                // mp4a is a box and a container (esds follows); alac: the rest is skipped
                if (type.equals("mp4a")) return 28 + hsize;
            }
            case "esds" -> esds(read(in, body, rsize), info);
            case "meta" -> {
                ByteBuffer b = read(in, body, 12);
                b.position(4);
                long hdlrSize = b.getInt() & 0xFFFFFFFFL;
                // meta is a box and a container: version/flags and its hdlr, then the children
                return hsize + 12 + hdlrSize - 8;
            }
            case "ilst" -> ilst(in, body, rsize, info, withCover);
            case "mdat" -> {
                // If we haven't seen moov yet: the audio comes first
                if (!info.seenMoov) info.leadingMdat = true;
                info.audioOffset = offset;
            }
            default -> {
                // skipped
            }
        }
        return size;
    }

    /** Audio::Scan: the samplerates of the esds index */
    private static final int[] ESDS_SAMPLE_RATES = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000,
            12000, 11025, 8000, 7350};

    private static final int AAC_LC = 2, AAC_LTP = 4, AAC_HE = 5, AAC_LC_ER = 17, AAC_LTP_ER = 19,
            AAC_BSAC_ER = 22, AAC_PARAM_ER = 27, AAC_PS = 29;

    /**
     * Audio::Scan 1.02 mp4.c _mp4_parse — the DLNA profile of the audio object type, samplerate, channels and
     * bitrate (bps); none if the audio came before moov, a value is missing or nothing fits
     */
    static String dlnaProfile(boolean leadingMdat, int aot, int samplerate, int channels, long bitrate) {
        if (leadingMdat || samplerate == 0 || bitrate == 0 || channels == 0) return null;
        switch (aot) {
            case AAC_LC, AAC_LC_ER -> {
                if (samplerate < 8000 || samplerate > 48000) return null;
                if (channels <= 2) {
                    if (bitrate <= 192000) return "AAC_ISO_192";
                    if (bitrate <= 320000) return "AAC_ISO_320";
                    if (bitrate <= 576000) return "AAC_ISO";
                } else if (channels <= 6 && bitrate <= 1440000) {
                    return "AAC_MULT5_ISO";
                }
            }
            case AAC_LTP, AAC_LTP_ER -> {
                if (samplerate >= 8000 && samplerate <= 48000) {
                    if (channels <= 2 && bitrate <= 576000) return "AAC_LTP_ISO";
                } else if (samplerate > 48000 && samplerate <= 96000) {
                    if (channels <= 6 && bitrate <= 2880000) return "AAC_LTP_MULT5_ISO";
                    if (channels <= 8 && bitrate <= 4032000) return "AAC_LTP_MULT7_ISO";
                }
            }
            case AAC_HE -> {
                if (samplerate >= 8000 && samplerate <= 24000) {
                    if (channels <= 2) {
                        if (bitrate <= 128000) return "HEAAC_L2_ISO_128";
                        if (bitrate <= 320000) return "HEAAC_L2_ISO_320";
                        if (bitrate <= 576000) return "HEAAC_L2_ISO";
                    }
                } else if (samplerate > 24000 && samplerate <= 48000) {
                    if (channels <= 2 && bitrate <= 576000) return "HEAAC_L3_ISO";
                    if (channels <= 6 && bitrate <= 1440000) return "HEAAC_MULT5_ISO";
                    if (channels <= 8 && bitrate <= 4032000) return "HEAAC_MULT7";
                } else if (samplerate > 48000 && samplerate <= 96000) {
                    if (channels <= 8 && bitrate <= 4032000) return "HEAAC_MULT7";
                }
            }
            case AAC_PARAM_ER, AAC_PS -> {
                if (samplerate >= 8000 && samplerate <= 24000) {
                    if (channels <= 2) {
                        if (bitrate <= 128000) return "HEAACv2_L2_128";
                        if (bitrate <= 320000) return "HEAACv2_L2_320";
                        if (bitrate <= 576000) return "HEAACv2_L2";
                    }
                } else if (samplerate > 24000 && samplerate <= 48000) {
                    if (channels <= 2 && bitrate <= 576000) return "HEAACv2_L3";
                    if (channels <= 6 && bitrate <= 1440000) return "HEAACv2_L4";
                    if (channels <= 6 && bitrate <= 2880000) return "HEAACv2_MULT5";
                    if (channels <= 8 && bitrate <= 4032000) return "HEAACv2_MULT7";
                } else if (samplerate > 48000 && samplerate <= 96000) {
                    if (channels <= 8 && bitrate <= 4032000) return "HEAACv2_MULT7";
                }
            }
            case AAC_BSAC_ER -> {
                if (samplerate >= 16000 && samplerate <= 48000 && bitrate <= 128000) {
                    if (channels <= 2) return "BSAC_ISO";
                    if (channels <= 6) return "BSAC_MULT5_ISO";
                }
            }
            default -> {
                return null;
            }
        }
        return null;
    }

    /** Perl: _mp4_parse_esds — the average bitrate and the channel configuration */
    private static void esds(ByteBuffer b, Info info) {
        try {
            b.position(4);
            if ((b.get() & 0xff) == 0x03) {
                if (descrLength(b) < 5 + 15) return;
                b.position(b.position() + 3);
            } else {
                b.position(b.position() + 2);
            }
            if ((b.get() & 0xff) != 0x04) return;
            if (descrLength(b) < 13) return;
            b.get(); // audio type
            b.position(b.position() + 4);
            b.getInt(); // max bitrate
            long avgBitrate = b.getInt() & 0xFFFFFFFFL;
            if (avgBitrate != 0) {
                // If there are multiple tracks, just add up the bitrates
                info.avgBitrate = (info.avgBitrate > 0 ? info.avgBitrate : 0) + avgBitrate;
            }
            if ((b.get() & 0xff) != 0x05) return;
            int len = descrLength(b);
            if (len > 0 && info.current != null) {
                // audio object type (5 bits, 0x1F: 6 more), samplerate (4 bits, 0xF: 24), channels (4 bits)
                byte[] config = new byte[Math.min(len, b.remaining())];
                b.get(config);
                long bits = 0;
                for (int i = 0; i < Math.min(8, config.length); i++) bits |= (config[i] & 0xffL) << (56 - 8 * i);
                int pos = 0;
                int aot = (int) (bits >>> (59 - pos)) & 0x1F;
                pos += 5;
                if (aot == 0x1F) {
                    aot = 32 + ((int) (bits >>> (58 - pos)) & 0x3F);
                    pos += 6;
                }
                int rate = (int) (bits >>> (60 - pos)) & 0xF;
                pos += 4;
                int samplerate = rate < ESDS_SAMPLE_RATES.length ? ESDS_SAMPLE_RATES[rate] : 0;
                if (rate == 0xF) {
                    samplerate = (int) (bits >>> (40 - pos)) & 0xFFFFFF;
                    pos += 24;
                }
                int channels = (int) (bits >>> (60 - pos)) & 0xF;
                info.current.put("channels", channels);
                info.current.put("audio_object_type", aot);
                info.dlnaObjectType = aot;
                if (samplerate > 0) info.dlnaSamplerate = samplerate;
                info.dlnaChannels = channels;
            }
        } catch (RuntimeException e) {
            // a broken esds: what was read stays
        }
    }

    private static int descrLength(ByteBuffer b) {
        int length = 0, bytes = 0, c;
        do {
            c = b.get() & 0xff;
            bytes++;
            length = (length << 7) | (c & 0x7f);
        } while ((c & 0x80) != 0 && bytes < 4);
        return length;
    }

    /** Perl: _mp4_parse_ilst — the items: text, numbers, track and disc pairs, the genre code, custom names */
    private static void ilst(RandomAccessFile in, long body, long rsize, Info info, boolean withCover)
            throws IOException {
        long pos = body;
        long end = body + rsize;
        while (pos + 8 <= end) {
            in.seek(pos);
            int size = in.readInt();
            byte[] keyBytes = new byte[4];
            in.readFully(keyBytes);
            if (size < 8) return;
            // upcase(key): ASCII letters only, the © (0xA9) stays
            String key = upcase(keyBytes);
            if (key.equals("----")) {
                custom(in, pos + 8, size - 8, info, withCover);
            } else if (pos + 16 <= end) {
                int bsize = in.readInt();
                byte[] data = new byte[4];
                in.readFully(data);
                if (bsize <= size - 8 && new String(data, StandardCharsets.ISO_8859_1).equals("data")) {
                    ilstData(in, pos + 16, bsize - 8, key, info, withCover);
                }
            }
            pos += size;
        }
    }

    /** Perl: _mp4_parse_ilst_custom — the "----" items: a name box, then the data */
    private static void custom(RandomAccessFile in, long start, long size, Info info, boolean withCover)
            throws IOException {
        long pos = start;
        String key = null;
        while (pos + 8 <= start + size) {
            in.seek(pos);
            int bsize = in.readInt();
            byte[] type = new byte[4];
            in.readFully(type);
            if (bsize < 8) return;
            String t = new String(type, StandardCharsets.ISO_8859_1);
            if (t.equals("name")) {
                byte[] name = new byte[bsize - 12];
                in.seek(pos + 12);
                in.readFully(name);
                key = new String(name, StandardCharsets.UTF_8).toUpperCase(Locale.ROOT);
            } else if (t.equals("data")) {
                if (key == null) return;
                ilstData(in, pos + 8, bsize - 8, key, info, withCover);
            }
            pos += bsize;
        }
    }

    /** Perl: _mp4_parse_ilst_data — a value under its key; a second one makes a list */
    private static void ilstData(RandomAccessFile in, long start, long size, String key, Info info,
                                 boolean withCover) throws IOException {
        if (size < 8) return;
        if (key.equals("COVR")) {
            // AUDIO_SCAN_NO_ARTWORK: the size of the picture
            info.coverLength = size - 8;
            if (withCover) {
                byte[] image = new byte[(int) (size - 8)];
                in.seek(start + 8);
                in.readFully(image);
                info.cover = Optional.of(image);
            }
            put(info.tags, key, String.valueOf(size - 8));
            return;
        }
        byte[] data = new byte[(int) size];
        in.seek(start);
        in.readFully(data);
        ByteBuffer b = ByteBuffer.wrap(data);
        int flags = b.getInt();
        b.getInt(); // reserved
        long dsize = size - 8;
        String value;
        String name = key;
        if (flags == 0 || flags == 21) {
            if (key.equals("TRKN") || key.equals("DISK")) {
                // pair of 16-bit ints
                b.getShort();
                int num = b.getShort() & 0xffff;
                int total = size > 12 ? b.getShort() & 0xffff : 0;
                if (total != 0) put(info.tags, key, num + "/" + total);
                else if (num != 0) put(info.tags, key, String.valueOf(num));
                return;
            } else if (key.equals("GNRE")) {
                // 16-bit int as id3 genre code
                int genre = b.getShort() & 0xffff;
                if (genre > 0 && genre < Id3Tags.genreCount() + 1) put(info.tags, key, Id3Tags.genre(genre - 1));
                return;
            } else if (dsize == 1) {
                value = String.valueOf(b.get() & 0xff);
            } else if (dsize == 2) {
                value = String.valueOf(b.getShort() & 0xffff);
            } else if (dsize == 4) {
                value = String.valueOf(b.getInt() & 0xFFFFFFFFL);
            } else if (dsize == 8) {
                value = String.valueOf(b.getLong());
            } else {
                value = new String(data, 8, (int) dsize, StandardCharsets.ISO_8859_1);
            }
        } else {
            value = new String(data, 8, (int) dsize, StandardCharsets.UTF_8);
            // strip copyright symbol 0xA9 out of key
            if (!name.isEmpty() && name.charAt(0) == '©') name = name.substring(1);
        }
        put(info.tags, name, value);
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> tags, String key, String value) {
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

    /** Perl: upcase — ASCII letters to upper case, other bytes as they are (Latin-1) */
    private static String upcase(byte[] key) {
        StringBuilder s = new StringBuilder();
        for (byte b : key) {
            char c = (char) (b & 0xff);
            s.append(c >= 'a' && c <= 'z' ? (char) (c - 32) : c);
        }
        return s.toString();
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length) throws IOException {
        byte[] data = new byte[(int) Math.max(0, Math.min(length, in.length() - offset))];
        in.seek(offset);
        in.readFully(data);
        return ByteBuffer.wrap(data);
    }
}
