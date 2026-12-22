package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The APE tag at the end of a file — WavPack, Monkey's Audio, Musepack and MP3 (Perl: Audio::Scan 1.02 src/ape.c
 * _ape_get_tag_info, _ape_parse_fields, _ape_parse_field, _ape_check_validity; Slim::Formats::APE doTagMapping —
 * as bundled with LMS 8.3.0). The keys in upper case; several values separated by NUL a list.
 */
public final class ApeTags {

    private static final int MINIMUM_TAG_SIZE = 64;
    private static final int MAXIMUM_TAG_SIZE = 100 * 1024;
    private static final int MAXIMUM_ITEM_COUNT = 64;
    private static final int ID3_SIZE = 128;
    private static final int ITEM_MINIMUM_SIZE = 11;
    private static final int HEADER_LEN = 32;
    private static final int FOOTER_LEN = 32;
    private static final int CONTAINS_HEADER = 0x80000000;
    private static final int TYPE_BINARY = 2;
    static final String COVER = "COVER ART (FRONT)";

    /** Perl: Slim::Formats::APE %tagMapping */
    private static final String[][] TAG_MAPPING = {
            {"TRACK", "TRACKNUM"}, {"DATE", "YEAR"}, {"BPM", "BPM"}, {"DISCNUMBER", "DISC"},
            {"ALBUM ARTIST", "ALBUMARTIST"},
    };

    private ApeTags() {
    }

    /** The cover's data: its size, or the image when it was asked for */
    record Cover(long length, Optional<byte[]> data) {
    }

    /** Perl: get_ape_metadata — the tags (a String, a list of them, or the cover); empty without a valid tag */
    static Map<String, Object> read(RandomAccessFile in, boolean withCover) throws IOException {
        Map<String, Object> tags = new LinkedHashMap<>();
        long fileSize = in.length();
        if (fileSize < MINIMUM_TAG_SIZE) return tags;
        int id3Length = 0;
        if (fileSize >= ID3_SIZE) {
            byte[] id3 = new byte[3];
            in.seek(fileSize - ID3_SIZE);
            in.readFully(id3);
            if (id3[0] == 'T' && id3[1] == 'A' && id3[2] == 'G') id3Length = ID3_SIZE;
            if (fileSize < MINIMUM_TAG_SIZE + id3Length) return tags;
        }
        ByteBuffer footer = read(in, fileSize - FOOTER_LEN - id3Length, FOOTER_LEN);
        long lyricsSize = 0;
        if (!preamble(footer, 0)) {
            // Check for Lyricsv2 tag between APE and ID3
            if (new String(footer.array(), 23, 9, StandardCharsets.ISO_8859_1).equals("LYRICS200")) {
                lyricsSize = atoi(footer.array(), 17);
                footer = read(in, fileSize - (160 + lyricsSize + 15), FOOTER_LEN);
                if (!preamble(footer, 0)) return tags;
            } else {
                return tags;
            }
        }
        footer.position(8);
        int version = footer.getInt() / 1000;
        long size = (footer.getInt() & 0xFFFFFFFFL) + FOOTER_LEN;
        long itemCount = footer.getInt() & 0xFFFFFFFFL;
        int footerFlags = footer.getInt();
        long dataSize = size - HEADER_LEN - FOOTER_LEN;
        if (size < MINIMUM_TAG_SIZE || size > MAXIMUM_TAG_SIZE || size + id3Length > fileSize
                || itemCount > MAXIMUM_ITEM_COUNT || itemCount > (size - MINIMUM_TAG_SIZE) / ITEM_MINIMUM_SIZE) {
            return tags;
        }
        long offset = fileSize - size - id3Length - (lyricsSize > 0 ? lyricsSize + 15 : 0);
        if ((footerFlags & CONTAINS_HEADER) != 0) {
            // Bug 15324, Header may or may not be present, only read if footer flag says it is
            ByteBuffer header = read(in, offset, HEADER_LEN);
            byte flag = header.get(20);
            if (!preamble(header, 0) || (flag != 0 && flag != 1)) return tags;
            if (size != (header.getInt(12) & 0xFFFFFFFFL) + HEADER_LEN) return tags;
            if (itemCount != (header.getInt(16) & 0xFFFFFFFFL)) return tags;
        }
        ByteBuffer data = read(in, offset + HEADER_LEN, dataSize);
        fields(data, itemCount, version, size, tags, withCover);
        return tags;
    }

    /** Perl: _ape_parse_fields and _ape_parse_field — an item that is not valid is left out; a broken one ends it */
    private static void fields(ByteBuffer b, long itemCount, int version, long tagSize, Map<String, Object> tags,
                               boolean withCover) {
        long dataSize = tagSize - MINIMUM_TAG_SIZE;
        for (long i = 0; i < itemCount; i++) {
            if (b.remaining() < 8) return;
            long size = b.getInt() & 0xFFFFFFFFL;
            int flags = b.getInt();
            int keyStart = b.position();
            int keyLength = 0;
            while (keyStart + keyLength < b.limit() && b.get(keyStart + keyLength) != 0) keyLength++;
            byte[] keyBytes = new byte[keyLength];
            b.get(keyBytes);
            String key = new String(keyBytes, StandardCharsets.ISO_8859_1);
            if (b.hasRemaining()) b.get();
            // Bug 9942, APE tags can contain multiple items with a null separator
            int valStart = b.position();
            long valLength = 0;
            while (valStart + valLength < b.limit() && b.get((int) (valStart + valLength)) != 0 && valLength <= size) {
                valLength++;
            }
            Object value;
            if ((flags & TYPE_BINARY) != 0) {
                if (key.toUpperCase(Locale.ROOT).equals(COVER)) {
                    // the file name, NUL, then the image
                    long length = size - (valLength + 1);
                    Optional<byte[]> image = Optional.empty();
                    if (withCover && length > 0 && valStart + valLength + 1 + length <= b.limit()) {
                        byte[] bytes = new byte[(int) length];
                        b.get((int) (valStart + valLength + 1), bytes);
                        image = Optional.of(bytes);
                    }
                    value = new Cover(length, image);
                } else {
                    value = null; // other binary items are of no use to the scan
                }
                if (b.remaining() < size) return;
                b.position((int) (b.position() + size));
            } else if (valLength >= size - 1) {
                // Single item
                int length = (int) Math.min(valLength, size);
                if (b.remaining() < size) return;
                byte[] bytes = new byte[length];
                b.get(valStart, bytes);
                b.position((int) (b.position() + size));
                String text = utf8(bytes, flags, version);
                // Don't add invalid items
                if (text == null || !validKey(key, flags)) continue;
                value = text;
            } else {
                // Multiple items
                List<String> values = new ArrayList<>();
                long done = 0;
                boolean valid = true;
                while (done < size) {
                    int start = b.position();
                    int length = 0;
                    while (start + length < b.limit() && b.get(start + length) != 0 && done < size) {
                        length++;
                        done++;
                    }
                    byte[] bytes = new byte[length];
                    b.get(bytes);
                    String text = utf8(bytes, flags, version);
                    if (text == null || !validKey(key, flags)) {
                        b.position((int) Math.min(b.limit(), b.position() + (size - done)));
                        valid = false;
                        break;
                    }
                    values.add(text);
                    if (done < size) {
                        b.get();
                        done++;
                    }
                }
                if (!valid) continue;
                value = values;
            }
            if (size + b.remaining() + ITEM_MINIMUM_SIZE > dataSize) return;
            if (value != null) tags.put(key.toUpperCase(Locale.ROOT), value);
        }
    }

    /** Perl: _ape_check_validity — flags, the key (length, reserved names, ASCII) */
    private static boolean validKey(String key, int flags) {
        if (flags > 7 || flags < 0) return false;
        if (key.length() < 2 || key.length() > 255) return false;
        String lower = key.toLowerCase(Locale.ROOT);
        if (key.length() == 3 && (lower.equals("id3") || lower.equals("tag") || lower.equals("mp+"))) return false;
        if (key.length() == 4 && lower.equals("oggs")) return false;
        for (char c : key.toCharArray()) if (c < 0x20 || c > 0x7f) return false;
        return true;
    }

    /** The value as UTF-8; null if an APEv2 text value is not valid UTF-8 */
    private static String utf8(byte[] bytes, int flags, int version) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            if (version > 1 && ((flags & 6) & 2) == 0) return null;
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    /** Perl: Slim::Formats::APE doTagMapping — Perl's names, BPM a whole number, the cover */
    static Optional<FileMetadata.Picture> map(Map<String, Object> tags) {
        for (String[] map : TAG_MAPPING) {
            if (tags.containsKey(map[0])) tags.put(map[1], tags.remove(map[0]));
        }
        // Sometimes the BPM is not an integer so we try to convert.
        if (tags.get("BPM") instanceof String bpm) {
            Matcher m = Pattern.compile("^\\s*([+-]?\\d+)").matcher(bpm);
            tags.put("BPM", m.find() ? String.valueOf(Long.parseLong(m.group(1))) : "0");
        }
        // Flag if we have embedded cover art
        if (tags.remove(COVER) instanceof Cover cover) {
            return Optional.of(new FileMetadata.Picture(3, "image/jpeg", cover.length(), cover.data()));
        }
        return Optional.empty();
    }

    private static boolean preamble(ByteBuffer b, int at) {
        return new String(b.array(), at, 8, StandardCharsets.ISO_8859_1).equals("APETAGEX");
    }

    /** C atoi of the 6 digits before LYRICS200 */
    private static long atoi(byte[] b, int at) {
        long n = 0;
        for (int i = at; i < b.length && Character.isDigit(b[i]); i++) n = n * 10 + (b[i] - '0');
        return n;
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, long length) throws IOException {
        byte[] data = new byte[(int) Math.max(0, length)];
        in.seek(Math.max(0, offset));
        in.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }
}
