package net.haraldkreuzer.jslimserver.core.format;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * ID3 tags, v1 and v2.2 to v2.4 (Perl: Audio::Scan 1.02 src/id3.c parse_id3, _id3_parse_v1, _id3_parse_v2,
 * _id3_parse_v2_frame, _id3_parse_v2_frame_data, _id3_set_array_tag, _id3_convert_tdrc, the frame ID table
 * id3_compat.gperf and the genres of id3_genre.dat; Slim::Formats::MP3 doTagMapping — as bundled with LMS 8.3.0).
 * <p>
 * The frames are read as Audio::Scan stores them in its tags hash: a text frame its string (several strings: a list),
 * TXXX/WXXX under their description in upper case, TCON its genre names, the frames of several fields (COMM, USLT,
 * APIC, UFID) the list of their fields, a frame given twice a list of those. Then doTagMapping gives them Perl's names.
 * Read like the LMS scanner reads (AUDIO_SCAN_NO_ARTWORK): APIC by the length of its picture, unless it is asked for.
 * <p>
 * The APE tag of an MP3 file is read by Mp3Format (Audio::Scan get_ape_metadata).
 * <p>
 * TODO Perl: RVA2/RVAD/RGAD and the iTunNORM comment (replay gain — not stored by the scan yet), SYLT, ETCO.
 */
final class Id3Tags {

    /** The frames of several fields (Perl: an array ref) */
    record Fields(List<Object> values) {
    }

    private static final int UNSYNCHRONISATION = 0x80, EXTENDED_HEADER = 0x40, FOOTER_PRESENT = 0x10;
    private static final int ISO_8859_1 = 0, UTF_16 = 1, UTF_16BE = 2, UTF_8 = 3;

    /** Perl: id3_compat.gperf — the v2.2 and v2.3 frame IDs with a v2.4 equivalent; null: obsolete (kept as it is) */
    private static final Map<String, String> COMPAT = new LinkedHashMap<>();

    static {
        String[] table = {
                "BUF", "RBUF", "CNT", "PCNT", "COM", "COMM", "CRA", "AENC", "CRM", null, "EQU", null, "EQUA", null,
                "ETC", "ETCO", "GEO", "GEOB", "IPL", "TIPL", "IPLS", "TIPL", "LNK", "LINK", "MCI", "MCDI", "MLL", "MLLT",
                "PIC", "APIC", "POP", "POPM", "REV", "RVRB", "RVA", "RVAD", "RVAD", null, "SLT", "SYLT", "STC", "SYTC",
                "TAL", "TALB", "TBP", "TBPM", "TCM", "TCOM", "TCO", "TCON", "TCON", "TCON", "TCR", "TCOP", "TDA", "TDAT",
                "TDAT", null, "TDY", "TDLY", "TEN", "TENC", "TFT", "TFLT", "TIM", "TIME", "TIME", null, "TKE", "TKEY",
                "TLA", "TLAN", "TLE", "TLEN", "TMT", "TMED", "TOA", "TOPE", "TOF", "TOFN", "TOL", "TOLY", "TOR", "TDOR",
                "TORY", "TDOR", "TOT", "TOAL", "TP1", "TPE1", "TP2", "TPE2", "TP3", "TPE3", "TP4", "TPE4", "TPA", "TPOS",
                "TPB", "TPUB", "TRC", "TSRC", "TRD", null, "TRDA", null, "TRK", "TRCK", "TSI", null, "TSIZ", null,
                "TSS", "TSSE", "TT1", "TIT1", "TT2", "TIT2", "TT3", "TIT3", "TXT", "TEXT", "TXX", "TXXX", "TYE", "TYER",
                "TYER", null, "UFI", "UFID", "ULT", "USLT", "WAF", "WOAF", "WAR", "WOAR", "WAS", "WOAS", "WCM", "WCOM",
                "WCP", "WCOP", "WPB", "WPUB", "WXX", "WXXX", "TCP", "TCMP", "TST", "TSOT", "TSA", "TSOA", "TSP", "TSOP",
                "TS2", "TSO2", "TSC", "TSOC",
        };
        for (int i = 0; i < table.length; i += 2) COMPAT.put(table[i], table[i + 1]);
    }

    /** Perl: genre_table of id3_genre.dat (libid3tag) */
    private static final String[] GENRES = {
            "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop", "Jazz", "Metal",
            "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock", "Techno", "Industrial",
            "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack", "Euro-Techno", "Ambient", "Trip-Hop",
            "Vocal", "Jazz+Funk", "Fusion", "Trance", "Classical", "Instrumental", "Acid", "House", "Game",
            "Sound Clip", "Gospel", "Noise", "AlternRock", "Bass", "Soul", "Punk", "Space", "Meditative",
            "Instrumental Pop", "Instrumental Rock", "Ethnic", "Gothic", "Darkwave", "Techno-Industrial",
            "Electronic", "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta", "Top 40",
            "Christian Rap", "Pop/Funk", "Jungle", "Native American", "Cabaret", "New Wave", "Psychedelic", "Rave",
            "Showtunes", "Trailer", "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical",
            "Rock & Roll", "Hard Rock", "Folk", "Folk/Rock", "National Folk", "Swing", "Fast-Fusion", "Bebob",
            "Latin", "Revival", "Celtic", "Bluegrass", "Avantgarde", "Gothic Rock", "Progressive Rock",
            "Psychedelic Rock", "Symphonic Rock", "Slow Rock", "Big Band", "Chorus", "Easy Listening", "Acoustic",
            "Humour", "Speech", "Chanson", "Opera", "Chamber Music", "Sonata", "Symphony", "Booty Bass", "Primus",
            "Porn Groove", "Satire", "Slow Jam", "Club", "Tango", "Samba", "Folklore", "Ballad", "Power Ballad",
            "Rhythmic Soul", "Freestyle", "Duet", "Punk Rock", "Drum Solo", "A Capella", "Euro-House", "Dance Hall",
            "Goa", "Drum & Bass", "Club-House", "Hardcore", "Terror", "Indie", "BritPop", "Negerpunk", "Polsk Punk",
            "Beat", "Christian Gangsta Rap", "Heavy Metal", "Black Metal", "Crossover", "Contemporary Christian",
            "Christian Rock", "Merengue", "Salsa", "Thrash Metal", "Anime", "JPop", "Synthpop"
    };

    /** Perl: Slim::Formats::MP3 %tagMapping — TPE2 is set by the pref (bug 8001) */
    private static final String[][] TAG_MAPPING = {
            {"MUSICBRAINZ ALBUM ARTIST", "ALBUMARTIST"}, {"MUSICBRAINZ ALBUM ARTIST ID", "MUSICBRAINZ_ALBUMARTIST_ID"},
            {"MUSICBRAINZ ALBUM ID", "MUSICBRAINZ_ALBUM_ID"}, {"MUSICBRAINZ ALBUM STATUS", "MUSICBRAINZ_ALBUM_STATUS"},
            {"MUSICBRAINZ ALBUM TYPE", "MUSICBRAINZ_ALBUM_TYPE"}, {"MUSICBRAINZ ARTIST ID", "MUSICBRAINZ_ARTIST_ID"},
            {"MUSICBRAINZ TRM ID", "MUSICBRAINZ_TRM_ID"}, {"MEDIA JUKEBOX: REPLAY GAIN", "REPLAYGAIN_TRACK_GAIN"},
            {"MEDIA JUKEBOX: ALBUM GAIN", "REPLAYGAIN_ALBUM_GAIN"}, {"MEDIA JUKEBOX: PEAK LEVEL", "REPLAYGAIN_TRACK_PEAK"},
            {"MEDIA JUKEBOX: ALBUM ARTIST", "ALBUMARTIST"}, {"ALBUM ARTIST", "ALBUMARTIST"},
            {"COMM", "COMMENT"}, {"TALB", "ALBUM"}, {"TBPM", "BPM"}, {"TCOM", "COMPOSER"}, {"TCMP", "COMPILATION"},
            {"YTCP", "COMPILATION"}, {"TCON", "GENRE"}, {"TIT2", "TITLE"}, {"TPE1", "ARTIST"}, {"TPE2", null},
            {"TPE3", "CONDUCTOR"}, {"TPOS", "SET"}, {"TRCK", "TRACKNUM"}, {"TSOA", "ALBUMSORT"}, {"YTSA", "ALBUMSORT"},
            {"TSOP", "ARTISTSORT"}, {"YTSP", "ARTISTSORT"}, {"TSOT", "TITLESORT"}, {"YTST", "TITLESORT"},
            {"TST ", "TITLESORT"}, {"TSO2", "ALBUMARTISTSORT"}, {"YTS2", "ALBUMARTISTSORT"},
            {"TSOC", "COMPOSERSORT"}, {"YTSC", "COMPOSERSORT"}, {"YRVA", "RVAD"}, {"UFID", "MUSICBRAINZ_ID"},
            {"USLT", "LYRICS"}, {"XSOP", "ARTISTSORT"},
    };

    private static final Pattern FOUR_DIGITS = Pattern.compile("(\\d\\d\\d\\d)");

    private Id3Tags() {
    }

    // =================================================================================================================
    // Reading — Perl: Audio::Scan parse_id3
    // =================================================================================================================

    /**
     * Perl: Audio::Scan's id3_version — kept with the tags under this key as a {@link Version}, which no tag mapping
     * and {@link #addTo} take; {@link #version} reads it
     */
    private static final String VERSION = "id3_version";

    /** The ID3 versions of a file, e.g. "ID3v2.3.0, ID3v1.1" */
    record Version(String text) {
    }

    /** Perl: $info->{id3_version} — the ID3 versions the tags were read from, empty without an ID3 tag */
    static Optional<String> version(Map<String, Object> tags) {
        return tags.get(VERSION) instanceof Version v ? Optional.of(v.text()) : Optional.empty();
    }

    /** The tag of a file as Audio::Scan stores it: v1 at its end first, then v2 at the start (it wins) */
    static Map<String, Object> read(RandomAccessFile in, long fileSize, boolean withCover) throws IOException {
        Map<String, Object> tags = new LinkedHashMap<>();
        if (fileSize >= 128) {
            byte[] v1 = new byte[128];
            in.seek(fileSize - 128);
            in.readFully(v1);
            if (v1[0] == 'T' && v1[1] == 'A' && v1[2] == 'G') parseV1(v1, tags);
        }
        readV2(in, 0, fileSize, tags, withCover);
        return tags;
    }

    /**
     * Perl: parse_id3 with a seek offset — only a v2 tag at that place (the ID3 chunk of a WAV or AIFF file)
     */
    static Map<String, Object> readAt(RandomAccessFile in, long offset, boolean withCover) throws IOException {
        Map<String, Object> tags = new LinkedHashMap<>();
        readV2(in, offset, in.length(), tags, withCover);
        return tags;
    }

    /**
     * The length of an ID3v2 tag from its 10 header bytes, header and footer included; 0 if they are no valid header.
     * Audio::Scan checks the header this way before it skips or reads a tag in aac.c, flac.c, mp3.c, ogg.c, opus.c,
     * wav.c, dsf.c, dsdiff.c and id3.c _id3_parse_v2: "ID3", both version bytes below 0xff, the size syncsafe (no byte
     * with the high bit), 10 more with the footer flag. Monkey's Audio and Musepack check differently: {@link #skipV2}.
     */
    static long v2Size(byte[] head) {
        if (head.length < 10 || head[0] != 'I' || head[1] != 'D' || head[2] != '3'
                || (head[3] & 0xff) == 0xff || (head[4] & 0xff) == 0xff
                || ((head[6] | head[7] | head[8] | head[9]) & 0x80) != 0) {
            return 0;
        }
        long size = 10L + syncsafe(head, 6);
        return (head[5] & FOOTER_PRESENT) != 0 ? size + 10 : size;
    }

    /**
     * Perl: skip_id3v2 (Audio::Scan common.c, used by mac.c and mpc.c) — where the data after an ID3v2 tag at the start
     * of the file begins, 0 without a tag. Unlike {@link #v2Size} it does not look at the version bytes, but a tag with
     * any of the four lowest flag bits set or a size byte with the high bit is one it cannot read: -1.
     */
    static long skipV2(RandomAccessFile in) throws IOException {
        byte[] head = new byte[10];
        in.seek(0);
        if (in.read(head) < 10 || head[0] != 'I' || head[1] != 'D' || head[2] != '3') return 0;
        if ((head[5] & 0x0F) != 0) return -1;
        if (((head[6] | head[7] | head[8] | head[9]) & 0x80) != 0) return -1;
        long size = 10L + syncsafe(head, 6);
        return (head[5] & FOOTER_PRESENT) != 0 ? size + 10 : size;
    }

    private static void readV2(RandomAccessFile in, long offset, long fileSize, Map<String, Object> tags,
                               boolean withCover) throws IOException {
        if (fileSize - offset < 10) return;
        in.seek(offset);
        byte[] head = new byte[10];
        if (in.read(head) == 10 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
            parseV2(in, offset, head, tags, withCover);
        }
    }

    /** Perl: _id3_parse_v1 */
    static void parseV1(byte[] tag, Map<String, Object> tags) {
        putV1(tags, "TIT2", tag, 3, 30);
        putV1(tags, "TPE1", tag, 33, 30);
        putV1(tags, "TALB", tag, 63, 30);
        putV1(tags, "TDRC", tag, 93, 4);
        int commentLength = 30;
        if (tag[97 + 28] == 0 && tag[97 + 29] != 0) {
            // ID3v1.1 track number is present
            commentLength = 28;
            tags.put("TRCK", String.valueOf(tag[97 + 29] & 0xff));
            tags.put(VERSION, new Version("ID3v1.1"));
        } else {
            tags.put(VERSION, new Version("ID3v1"));
        }
        String comment = v1String(tag, 97, commentLength);
        if (!comment.isEmpty()) tags.put("COMM", new Fields(List.of("XXX", "", comment)));
        int genre = tag[127] & 0xff;
        if (genre < GENRES.length) tags.put("TCON", GENRES[genre]);
        else if (genre < 255) tags.put("TCON", "Unknown/" + genre);
    }

    private static void putV1(Map<String, Object> tags, String id, byte[] tag, int offset, int length) {
        String value = v1String(tag, offset, length);
        if (!value.isEmpty()) tags.put(id, value);
    }

    /** Perl: _id3_get_v1_utf8_string — up to a NUL, spaces trimmed at the end */
    private static String v1String(byte[] tag, int offset, int length) {
        int end = offset;
        while (end < offset + length && tag[end] != 0) end++;
        String s = latin1OrUtf8(tag, offset, end - offset);
        int trim = s.length();
        while (trim > 0 && s.charAt(trim - 1) == ' ') trim--;
        return s.substring(0, trim);
    }

    /** Perl: _id3_parse_v2 */
    private static void parseV2(RandomAccessFile in, long offset, byte[] head, Map<String, Object> tags,
                                boolean withCover) throws IOException {
        // Verify we have a valid tag
        if (v2Size(head) == 0) return;
        int major = head[3] & 0xff;
        int minor = head[4] & 0xff;
        int flags = head[5] & 0xff;
        int size = syncsafe(head, 6);
        byte[] body = new byte[(int) Math.max(0, Math.min(size, in.length() - offset - 10))];
        in.seek(offset + 10);
        in.readFully(body);
        if ((flags & UNSYNCHRONISATION) != 0 && major < 4) {
            // v2.2/v2.3: unsync the entire tag
            body = deunsync(body, body.length);
        }
        ByteBuffer buf = ByteBuffer.wrap(body);
        if ((flags & EXTENDED_HEADER) != 0) {
            // If the tag is v2.2, this bit is actually the compression bit and the tag should be ignored
            if (major == 2 || buf.remaining() < 4) return;
            int extended = buf.getInt();
            if (extended < 0 || extended > buf.remaining()) return;
            buf.position(buf.position() + extended);
        }
        while (buf.hasRemaining()) {
            if (!parseV2Frame(buf, major, tags, withCover)) break;
        }
        // map old year/date/time (TYER/TDAT/TIME) frames to TDRC
        if (major < 4) convertTdrc(tags);
        // Perl: id3_version "ID3v2.<major>.<minor>", a v1 version (read before) appended with ", "
        String version = "ID3v2." + major + "." + minor;
        if (tags.get(VERSION) instanceof Version v1) version += ", " + v1.text();
        tags.put(VERSION, new Version(version));
    }

    /** Perl: _id3_parse_v2_frame — false at the padding or an invalid frame */
    private static boolean parseV2Frame(ByteBuffer buf, int major, Map<String, Object> tags, boolean withCover) {
        String id;
        int size;
        int flags = 0;
        boolean compressed = false, unsync = false;
        if (major == 2) {
            if (buf.remaining() < 6) return false;
            byte[] raw = new byte[3];
            buf.get(raw);
            if (raw[0] == 0) return false; // padding
            size = int24(buf);
            id = new String(raw, StandardCharsets.ISO_8859_1);
            String equivalent = COMPAT.get(id);
            // no compat mapping (obsolete): prepend 'Y' to id
            id = equivalent != null ? equivalent : "Y" + id;
        } else {
            if (buf.remaining() < 10) return false;
            byte[] raw = new byte[4];
            buf.get(raw);
            if (raw[0] == 0) return false; // padding
            id = new String(raw, StandardCharsets.ISO_8859_1);
            if (major == 3) {
                size = buf.getInt();
                flags = buf.getShort() & 0xffff;
                // map to v2.4 id; iTunes writes bad frame IDs such as 'TSA ', run through compat as 3-char frames
                String equivalent = COMPAT.get(id.charAt(3) == ' ' ? id.substring(0, 3) : id);
                if (equivalent != null) id = equivalent;
                if ((flags & 0x0080) != 0) {
                    compressed = true;
                    if (buf.remaining() < 4) return false;
                    buf.getInt(); // decompressed size
                    size -= 4;
                }
                if ((flags & 0x0040) != 0) {
                    // encrypted: skipped
                    if (size < 0 || size > buf.remaining()) return false;
                    buf.position(buf.position() + size);
                    return true;
                }
                if ((flags & 0x0020) != 0) {
                    buf.get();
                    size--;
                }
            } else {
                // iTunes writes non-syncsafe length integers, check for this here
                byte[] length = new byte[4];
                buf.get(length);
                size = (length[3] & 0x80) != 0 ? ByteBuffer.wrap(length).getInt() : syncsafe(length, 0);
                flags = buf.getShort() & 0xffff;
                if (id.charAt(3) == ' ') {
                    String equivalent = COMPAT.get(id.substring(0, 3));
                    if (equivalent != null) id = equivalent;
                }
                if ((flags & 0x0040) != 0) {
                    buf.get();
                    size--;
                }
                if ((flags & 0x0004) != 0) {
                    if (size < 0 || size > buf.remaining()) return false;
                    buf.position(buf.position() + size);
                    return true;
                }
                if ((flags & 0x0001) != 0) {
                    if (buf.remaining() < 4) return false;
                    buf.getInt(); // data length indicator
                    size -= 4;
                }
                unsync = (flags & 0x0002) != 0;
                compressed = (flags & 0x0008) != 0;
            }
        }
        if (size < 0 || size > buf.remaining()) return false;
        byte[] data = new byte[size];
        buf.get(data);
        // Special case, completely skip XHD3 frame (mp3HD) and NCON (MusicMatch)
        if (id.equals("XHD3") || id.equals("NCON")) return true;
        if (unsync) data = deunsync(data, data.length);
        if (compressed) data = inflate(data);
        if (data == null) return true;
        parseFrameData(id, data, major, tags, withCover);
        return true;
    }

    /** Perl: _id3_parse_v2_frame_data — the frames the scan needs, by their kind */
    private static void parseFrameData(String id, byte[] data, int major, Map<String, Object> tags,
                                       boolean withCover) {
        // Bug 16703, a completely empty frame is against the rules, skip it
        if (data.length == 0) return;
        ByteBuffer buf = ByteBuffer.wrap(data);
        switch (id) {
            case "TXXX", "WXXX" -> {
                int encoding = buf.get() & 0xff;
                if (encoding > 3) return;
                String key = string(buf, encoding);
                if (key == null || key.isEmpty()) return;
                // WXXX frames have a latin1 value field regardless of encoding byte
                String value = string(buf, id.equals("WXXX") ? ISO_8859_1 : encoding);
                tags.put(key.toUpperCase(Locale.ROOT), value != null && !value.isEmpty() ? value : "");
            }
            case "TCON" -> {
                int encoding = buf.get() & 0xff;
                if (encoding > 3) return;
                List<String> genres = new ArrayList<>();
                while (buf.hasRemaining()) {
                    String value = string(buf, encoding);
                    if (value == null) continue;
                    genres.addAll(genres(value, major));
                }
                if (genres.size() > 1) tags.put(id, genres);
                else if (genres.size() == 1) tags.put(id, genres.getFirst());
            }
            case "COMM", "USLT" -> {
                int encoding = buf.get() & 0xff;
                if (encoding > 3 || buf.remaining() < 3) return;
                byte[] language = new byte[3];
                buf.get(language);
                List<Object> fields = new ArrayList<>();
                fields.add(new String(language, StandardCharsets.ISO_8859_1));
                String description = string(buf, encoding);
                fields.add(description);
                StringBuilder text = new StringBuilder();
                while (buf.hasRemaining()) {
                    String part = string(buf, encoding);
                    if (part != null) text.append(part);
                }
                fields.add(text.toString());
                setArrayTag(tags, id, new Fields(fields));
            }
            case "APIC" -> {
                int encoding = buf.get() & 0xff;
                if (encoding > 3) return;
                List<Object> fields = new ArrayList<>();
                if (major == 2) {
                    // v2.2 PIC: a 3-byte image format instead of the mime type
                    if (buf.remaining() < 3) return;
                    byte[] format = new byte[3];
                    buf.get(format);
                    fields.add(new String(format, StandardCharsets.ISO_8859_1));
                } else {
                    fields.add(string(buf, ISO_8859_1));
                }
                if (!buf.hasRemaining()) return;
                fields.add(buf.get() & 0xff);
                fields.add(string(buf, encoding));
                byte[] image = new byte[buf.remaining()];
                buf.get(image);
                // AUDIO_SCAN_NO_ARTWORK: the length of the picture; else the picture
                fields.add(withCover ? image : (Object) (long) image.length);
                setArrayTag(tags, id, new Fields(fields));
            }
            case "UFID" -> {
                List<Object> fields = new ArrayList<>();
                fields.add(string(buf, ISO_8859_1));
                if (buf.remaining() > 1) {
                    byte[] identifier = new byte[buf.remaining()];
                    buf.get(identifier);
                    fields.add(new String(identifier, StandardCharsets.ISO_8859_1));
                }
                setArrayTag(tags, id, new Fields(fields));
            }
            default -> {
                if (id.charAt(0) == 'T') {
                    // text frames: a string, several strings separated by NULs a list
                    int encoding = buf.get() & 0xff;
                    if (encoding > 3) return;
                    List<String> values = new ArrayList<>();
                    while (buf.hasRemaining()) {
                        String value = string(buf, encoding);
                        // Bug 16452, do not add a null string (after the first)
                        if (value != null && (values.isEmpty() || !value.isEmpty())) values.add(value);
                    }
                    if (values.size() > 1) tags.put(id, values);
                    else if (values.size() == 1) tags.put(id, values.getFirst());
                } else if (id.charAt(0) == 'W') {
                    String value = string(buf, ISO_8859_1);
                    if (value != null) tags.put(id, value);
                } else if (id.charAt(0) == 'X' || id.charAt(0) == 'Y' || id.charAt(0) == 'Z') {
                    // experimental and obsolete frames: the bytes as they are
                    tags.put(id, new String(data, StandardCharsets.ISO_8859_1));
                }
                // other frames (PCNT, POPM, PRIV, GEOB, RVA2 …) are not needed by the scan
            }
        }
    }

    /** Perl: the genre parsing of TCON — numbers, (26), (26)Ambient, (51)(39), RX/CR */
    private static List<String> genres(String value, int major) {
        List<String> genres = new ArrayList<>();
        if (!value.isEmpty() && value.matches("[+-]?(0[xX][0-9a-fA-F]+|0[0-7]*|[1-9][0-9]*)")) {
            // Convert raw number to genre string
            genres.add(genreName(value));
        } else if (value.startsWith("(")) {
            if (major < 4) {
                // v2.2/v2.3 handle multiple genres using parens, i.e. (51)(39) or (55)(Text)
                int ptr = 0;
                while (ptr < value.length()) {
                    if (value.charAt(ptr++) == '(') {
                        int paren = value.indexOf(')', ptr);
                        if (paren < 0) paren = value.length();
                        String inside = value.substring(ptr);
                        if (!inside.isEmpty() && (Character.isDigit(inside.charAt(0)) || inside.startsWith("RX")
                                || inside.startsWith("CR"))) {
                            genres.add(genreName(inside));
                        } else {
                            genres.add(value.substring(ptr, paren));
                        }
                        ptr = paren;
                    }
                }
            } else {
                String inside = value.substring(1);
                if (!inside.isEmpty() && (Character.isDigit(inside.charAt(0)) || inside.startsWith("RX")
                        || inside.startsWith("CR"))) {
                    genres.add(genreName(inside));
                } else {
                    genres.add(inside);
                }
            }
        } else if (value.startsWith("RX") || value.startsWith("CR")) {
            genres.add(genreName(value));
        } else {
            genres.add(value);
        }
        return genres;
    }

    /** The number of ID3v1 genres (Perl: NGENRES) */
    static int genreCount() {
        return GENRES.length;
    }

    /** The ID3v1 genre of a number (Perl: _id3_genre_index) */
    static String genre(int index) {
        return GENRES[index];
    }

    /** Perl: _id3_genre_name — RX Remix, CR Cover, a number its name (strtol: the leading number) */
    private static String genreName(String string) {
        if (string.startsWith("RX")) return "Remix";
        if (string.startsWith("CR")) return "Cover";
        Matcher m = Pattern.compile("^\\s*[+-]?\\d+").matcher(string);
        if (!m.find()) return GENRES[0];
        long number;
        try {
            number = Long.parseLong(m.group().trim());
        } catch (NumberFormatException e) {
            return string;
        }
        return number >= 0 && number < GENRES.length ? GENRES[(int) number] : string;
    }

    /** Perl: _id3_set_array_tag — a second frame of the same id makes a list of them */
    @SuppressWarnings("unchecked")
    private static void setArrayTag(Map<String, Object> tags, String id, Fields fields) {
        Object existing = tags.get(id);
        if (existing == null) {
            tags.put(id, fields);
        } else if (existing instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof Fields) {
            ((List<Object>) list).add(fields);
        } else {
            List<Object> both = new ArrayList<>();
            both.add(existing);
            both.add(fields);
            tags.put(id, both);
        }
    }

    /** Perl: _id3_convert_tdrc */
    private static void convertTdrc(Map<String, Object> tags) {
        char[] timestamp = new char[16];
        if (tags.remove("TYER") instanceof String tyer && tyer.length() == 4) tyer.getChars(0, 4, timestamp, 0);
        if (tags.remove("TDAT") instanceof String tdat && tdat.length() == 4) {
            timestamp[4] = '-';
            timestamp[5] = tdat.charAt(2);
            timestamp[6] = tdat.charAt(3);
            timestamp[7] = '-';
            timestamp[8] = tdat.charAt(0);
            timestamp[9] = tdat.charAt(1);
        }
        if (tags.remove("TIME") instanceof String time && time.length() == 4) {
            timestamp[10] = 'T';
            timestamp[11] = time.charAt(0);
            timestamp[12] = time.charAt(1);
            timestamp[13] = ':';
            timestamp[14] = time.charAt(2);
            timestamp[15] = time.charAt(3);
        }
        if (timestamp[0] != 0) {
            int end = 0;
            while (end < timestamp.length && timestamp[end] != 0) end++;
            tags.put("TDRC", new String(timestamp, 0, end));
        }
    }

    // =================================================================================================================
    // The mapping — Perl: Slim::Formats::MP3 doTagMapping
    // =================================================================================================================

    /**
     * Perl: doTagMapping — Perl's names, MUSICBRAINZ_ID from UFID, the year, the comments and lyrics as text, the
     * cover's length; noOverwrite: tags already there win (the ID3 tag of a FLAC file)
     */
    static void map(Map<String, Object> tags, boolean tpe2AsAlbumArtist, boolean noOverwrite) {
        for (String[] map : TAG_MAPPING) {
            String from = map[0];
            String to = map[1] != null ? map[1] : tpe2AsAlbumArtist ? "ALBUMARTIST" : "BAND";
            if (!tags.containsKey(from)) continue;
            // Caller can set noOverwrite if ID3 tags should not replace existing tags, i.e. FLAC tags
            if (noOverwrite && tags.containsKey(to)) continue;
            tags.put(to, tags.remove(from));
        }
        // Special handling for UFID, pull out ID from array: sometimes UFID might be swapped, check every element
        if (tags.get("MUSICBRAINZ_ID") instanceof Fields ufid) {
            tags.remove("MUSICBRAINZ_ID");
            for (Object id : ufid.values()) {
                if (id instanceof String s && s.length() == 36) {
                    tags.put("MUSICBRAINZ_ID", s);
                    break;
                }
            }
        }
        // prefer release date over recording time etc.
        if (!truthy(tags.get("YEAR"))) {
            Object year = null;
            for (String frame : List.of("TDOR", "XDOR", "TDRC", "TYER", "TDAT")) {
                if (!truthy(year)) year = tags.get(frame);
                tags.remove(frame);
            }
            if (truthy(year)) tags.put("YEAR", year);
        }
        // We only want a 4-digit year; of several only the first
        if (tags.containsKey("YEAR")) {
            Object year = tags.get("YEAR");
            if (year instanceof List<?> list) year = list.isEmpty() ? "" : list.getFirst();
            String text = String.valueOf(year);
            Matcher m = FOUR_DIGITS.matcher(text);
            tags.put("YEAR", m.find() ? m.group(1) : text);
        }
        // Clean up comments: "description: text", or the text
        Object comment = tags.get("COMMENT");
        // Perl: only an array of COMM frames is cleaned up; a COMMENT text (TXXX:comment) stays as it is
        if (comment != null && !fieldsOf(comment).isEmpty()) {
            List<String> fixed = new ArrayList<>();
            for (Fields c : fieldsOf(comment)) {
                List<Object> v = c.values();
                Object description = v.size() > 1 ? v.get(1) : null;
                Object text = v.size() > 2 ? v.get(2) : "";
                fixed.add(truthy(description) ? description + ": " + text : String.valueOf(text));
            }
            tags.put("COMMENT", fixed);
        }
        // Clean up lyrics
        if (tags.get("LYRICS") instanceof Fields lyrics) {
            tags.put("LYRICS", lyrics.values().size() > 2 ? lyrics.values().get(2) : "");
        } else if (tags.get("LYRICS") instanceof List<?> lyrics && !lyrics.isEmpty()
                && lyrics.getFirst() instanceof Fields first) {
            // several USLT frames: Perl takes ->[2] of the list, the third frame
            tags.put("LYRICS", lyrics.size() > 2 && lyrics.get(2) instanceof Fields third
                    && third.values().size() > 2 ? third.values().get(2) : first.values().get(2));
        }
    }

    /**
     * Perl: doTagMapping, "Flag if we have embedded cover art" — the picture of the lowest picture type
     * (COVER_LENGTH); the type, mime type and length, the data if it was read
     */
    static Optional<FileMetadata.Picture> cover(Map<String, Object> tags) {
        Object apic = tags.get("APIC");
        if (apic == null) return Optional.empty();
        return fieldsOf(apic).stream()
                .filter(f -> f.values().size() >= 4)
                .min(Comparator.comparingInt(f -> ((Number) f.values().get(1)).intValue()))
                .map(f -> {
                    Object picture = f.values().get(3);
                    String mime = f.values().getFirst() instanceof String s ? s : "image/jpeg";
                    int type = ((Number) f.values().get(1)).intValue();
                    return picture instanceof byte[] data
                            ? new FileMetadata.Picture(type, mime, data.length, Optional.of(data))
                            : new FileMetadata.Picture(type, mime, ((Number) picture).longValue(), Optional.empty());
                });
    }

    /** The tags as Perl strings: a text, a list of texts; the frames of several fields are left out */
    static void addTo(Map<String, Object> tags, TrackTags.Builder builder) {
        tags.forEach((key, value) -> {
            if (value instanceof String s) {
                builder.add(key, s);
            } else if (value instanceof List<?> list) {
                for (Object item : list) if (item instanceof String s) builder.add(key, s);
            }
        });
    }

    private static List<Fields> fieldsOf(Object value) {
        if (value instanceof Fields f) return List.of(f);
        List<Fields> all = new ArrayList<>();
        if (value instanceof List<?> list) for (Object item : list) if (item instanceof Fields f) all.add(f);
        return all;
    }

    /**
     * Perl's truth of a tag value, where a list stands for Perl's array: a text unless "" or "0", a list unless it is
     * empty (an array in boolean context counts its elements)
     */
    private static boolean truthy(Object value) {
        if (value == null) return false;
        if (value instanceof String s) return !s.isEmpty() && !s.equals("0");
        return !(value instanceof List<?> list) || !list.isEmpty();
    }

    // =================================================================================================================
    // Bytes
    // =================================================================================================================

    /** Perl: _id3_get_utf8_string — a NUL-terminated string in the encoding; null if nothing could be read */
    private static String string(ByteBuffer buf, int encoding) {
        if (!buf.hasRemaining()) return null;
        switch (encoding) {
            case UTF_16, UTF_16BE -> {
                boolean littleEndian = encoding == UTF_16;
                if (buf.remaining() >= 2) {
                    int bom = ((buf.get(buf.position()) & 0xff) << 8) | (buf.get(buf.position() + 1) & 0xff);
                    if (bom == 0xfeff) {
                        littleEndian = false;
                        buf.position(buf.position() + 2);
                    } else if (bom == 0xfffe) {
                        littleEndian = true;
                        buf.position(buf.position() + 2);
                    } else if (encoding == UTF_16BE) {
                        littleEndian = false;
                    }
                    // Bug 14728: if there is no BOM, assume LE
                }
                StringBuilder s = new StringBuilder();
                while (buf.remaining() >= 2) {
                    int lo = buf.get() & 0xff, hi = buf.get() & 0xff;
                    char c = littleEndian ? (char) (hi << 8 | lo) : (char) (lo << 8 | hi);
                    if (c == 0) break;
                    s.append(c);
                }
                if (buf.remaining() == 1) buf.get(); // an odd number of bytes: the final byte skipped
                return s.toString();
            }
            case UTF_8 -> {
                int start = buf.position();
                int end = start;
                while (end < buf.limit() && buf.get(end) != 0) end++;
                String s = new String(buf.array(), start, end - start, StandardCharsets.UTF_8);
                buf.position(Math.min(end + 1, buf.limit()));
                return s;
            }
            default -> {
                int start = buf.position();
                int end = start;
                while (end < buf.limit() && buf.get(end) != 0) end++;
                String s = latin1OrUtf8(buf.array(), start, end - start);
                buf.position(Math.min(end + 1, buf.limit()));
                return s;
            }
        }
    }

    /** Perl: buffer_get_latin1_as_utf8 — a valid UTF-8 string is taken as such, else ISO-8859-1 */
    private static String latin1OrUtf8(byte[] bytes, int offset, int length) {
        try {
            CharBuffer decoded = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, length));
            return decoded.toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, offset, length, StandardCharsets.ISO_8859_1);
        }
    }

    /** Perl: _id3_deunsync — FF 00 becomes FF */
    static byte[] deunsync(byte[] data, int length) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(length);
        for (int i = 0; i < length; i++) {
            out.write(data[i]);
            if ((data[i] & 0xff) == 0xff && i + 1 < length && data[i + 1] == 0) i++;
        }
        return out.toByteArray();
    }

    private static byte[] inflate(byte[] data) {
        Inflater inflater = new Inflater();
        inflater.setInput(data);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        try {
            while (!inflater.finished()) {
                int n = inflater.inflate(chunk);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break;
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static int syncsafe(byte[] b, int offset) {
        return (b[offset] & 0x7f) << 21 | (b[offset + 1] & 0x7f) << 14 | (b[offset + 2] & 0x7f) << 7
                | (b[offset + 3] & 0x7f);
    }

    private static int int24(ByteBuffer buf) {
        return (buf.get() & 0xff) << 16 | (buf.get() & 0xff) << 8 | (buf.get() & 0xff);
    }
}
