package net.haraldkreuzer.jslimserver.core.playlist;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The M3U playlist file format (Perl: Slim::Formats::Playlists::M3U read and write, without the library): the entries
 * with what #EXTINF and #EXTURL say about them, and the lines written for a list.
 */
public final class M3uFormat {

    private static final Pattern EXTINF_FULL = Pattern.compile("^#EXTINF:(.*?),<(.*?)> - <(.*?)> - <(.*?)>");
    private static final Pattern EXTINF_TITLE = Pattern.compile("^#EXTINF:(.*?),(.*)$");
    private static final Pattern EXTINF = Pattern.compile("^#EXTINF:(.*?)$");
    private static final Pattern EXTURL = Pattern.compile("^#EXTURL:(.*?)$");
    private static final Pattern CURTRACK = Pattern.compile("#CURTRACK (\\d+)$");
    private static final Pattern HTML = Pattern.compile("^<(?:!DOCTYPE\\s*)?html");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]+|#[xX][0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);");
    private static final Map<String, String> NAMED_ENTITIES = Map.of(
            "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ");

    private M3uFormat() {
    }

    /**
     * An entry of the file: its line, and what the #EXTINF and #EXTURL lines before it said
     *
     * @param location the line as it is (a path, relative or absolute, or a URL)
     * @param url      #EXTURL — the URL that wins over the line (Bug 16683)
     * @param secs     the length, as written (Perl: SECS if > 0)
     */
    public record Entry(String location, Optional<String> url, Optional<String> title, Optional<String> artist,
                        Optional<String> album, Optional<String> secs) {
    }

    /**
     * A track to write: its URL, the path written for it, its title and length; without a URL only the line (a remote
     * URL the library does not know)
     */
    public record Item(String url, String path, String title, Double secs) {

        public static Item line(String line) {
            return new Item(null, line, null, null);
        }
    }

    /**
     * Perl: M3U read — the entries of the file's bytes. A comment line is decoded as UTF-8 if it is valid UTF-8, else
     * Latin-1 (Bug 1876); a file line in the file name charset. An HTML page ends the list.
     *
     * @param fileNames the charset of file names (Perl: the locale)
     */
    public static List<Entry> read(byte[] content, Charset fileNames) {
        List<Entry> entries = new ArrayList<>();
        String secs = null, artist = null, album = null, title = null, url = null;
        boolean checkedBOM = false;
        for (byte[] line : lines(content)) {
            // chomp($entry); strip carriage return from dos playlists; strip whitespace from beginning and end
            byte[] bytes = trim(stripCR(line));
            // Only strip the BOM off of UTF-8 encoded bytes. Only check on first line.
            if (!checkedBOM && isUtf8(bytes) && startsWithBOM(bytes)) bytes = Arrays.copyOfRange(bytes, 3, bytes.length);
            checkedBOM = true;

            // Unlike Perl: Perl decodes the HTML entities first (on the bytes), then guesses the encoding
            String entry = bytes.length > 0 && bytes[0] == '#'
                    ? decodeEntities(isUtf8(bytes) ? new String(bytes, StandardCharsets.UTF_8)
                    : new String(bytes, StandardCharsets.ISO_8859_1))
                    : new String(bytes, fileNames);

            Matcher m;
            if ((m = EXTINF_FULL.matcher(entry)).find()) {
                secs = m.group(1);
                artist = m.group(2);
                album = m.group(3);
                title = m.group(4);
            } else if ((m = EXTINF_TITLE.matcher(entry)).find()) {
                secs = m.group(1);
                title = m.group(2);
            } else if ((m = EXTINF.matcher(entry)).find()) {
                title = m.group(1);
            } else if ((m = EXTURL.matcher(entry)).find()) {
                url = m.group(1);
            }

            if (entry.startsWith("#") || entry.contains("#CURTRACK") || entry.isEmpty()) continue;
            // if an invalid playlist is downloaded as HTML, ignore it
            if (HTML.matcher(entry).find()) break;
            if (entry.startsWith("<")) continue;

            entries.add(new Entry(entry.replace("\n", ""), present(url), present(title), present(artist),
                    present(album), present(secs)));
            // reset the title
            secs = artist = album = title = url = null;
        }
        return entries;
    }

    /**
     * Perl: M3U readCurTrackForM3U — the number of the "#CURTRACK n" comment in the first line of a file, 0 if it has
     * none
     */
    public static int curTrack(String firstLine) {
        Matcher m = CURTRACK.matcher(firstLine);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /**
     * Perl: M3U writeCurTrackForM3U — the text of a file (as Latin-1, the bytes unchanged) with the number of the
     * #CURTRACK comment replaced. Perl: open(IN, $path) / open(OUT, ">$path.tmp") are text mode — the :crlf layer on
     * Windows reads CRLF as LF and writes LF as CRLF, so the whole file gets the line ends of the OS (LMS 8.3.0 on
     * Windows: CRLF, although M3U write printed LF in :raw mode).
     */
    public static String withCurTrack(String content, int track) {
        StringBuilder out = new StringBuilder();
        for (String line : content.split("(?<=\n)")) {
            boolean newline = line.endsWith("\n");
            String body = newline ? line.substring(0, line.length() - 1) : line;
            if (newline && body.endsWith("\r")) body = body.substring(0, body.length() - 1);
            Matcher m = CURTRACK.matcher(body);
            if (m.find()) body = body.substring(0, m.start()) + "#CURTRACK " + track;
            out.append(body).append(newline ? System.lineSeparator() : "");
        }
        return out.toString();
    }

    /**
     * Perl: M3U write — #CURTRACK (if given), #EXTM3U with titles, then for each track #EXTURL, #EXTINF (with a title)
     * and its path; LF line ends
     */
    public static String write(List<Item> items, boolean addTitles, Optional<Integer> curTrack) {
        StringBuilder out = new StringBuilder();
        curTrack.ifPresent(index -> out.append("#CURTRACK ").append(index).append('\n'));
        if (addTitles) out.append("#EXTM3U\n");
        for (Item item : items) {
            if (item.url() == null) {
                out.append(item.path()).append('\n');
                continue;
            }
            // Bug 16683: put the 'file:///' URL in an extra extension
            out.append("#EXTURL:").append(item.url()).append('\n');
            if (addTitles && item.title() != null && !item.title().isEmpty() && !item.title().equals("0")) {
                // Perl: int($track->secs || -1)
                long secs = item.secs() != null && item.secs() != 0 ? (long) item.secs().doubleValue() : -1;
                out.append("#EXTINF:").append(secs).append(',').append(item.title()).append('\n');
            }
            out.append(item.path()).append('\n');
        }
        return out.toString();
    }

    /** Perl: defined and not empty */
    private static Optional<String> present(String value) {
        return value == null || value.isEmpty() ? Optional.empty() : Optional.of(value);
    }

    /** Perl: <$fh> — the lines of the file (each without its "\n", the last one maybe without) */
    private static List<byte[]> lines(byte[] content) {
        List<byte[]> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < content.length; i++) {
            if (content[i] == '\n') {
                lines.add(Arrays.copyOfRange(content, start, i));
                start = i + 1;
            }
        }
        if (start < content.length) lines.add(Arrays.copyOfRange(content, start, content.length));
        return lines;
    }

    /** Perl: $entry =~ s/\cM//g */
    private static byte[] stripCR(byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        for (byte c : b) if (c != '\r') out.write(c);
        return out.toByteArray();
    }

    /** Perl: strip whitespace from beginning and end */
    private static byte[] trim(byte[] b) {
        int s = 0, e = b.length;
        while (s < e && isSpace(b[s])) s++;
        while (e > s && isSpace(b[e - 1])) e--;
        return Arrays.copyOfRange(b, s, e);
    }

    private static boolean isSpace(byte c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == 0x0b;
    }

    private static boolean startsWithBOM(byte[] b) {
        return b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF;
    }

    /** Perl: encodingFromString eq 'utf8' — valid UTF-8. TODO Perl: UTF-16/UTF-32 (looks_like_utf16/utf32) */
    private static boolean isUtf8(byte[] b) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /**
     * Perl: HTML::Entities::decode_entities — numeric entities and the common named ones. TODO Perl: the full table
     * of named HTML entities
     */
    private static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String e = m.group(1);
            String r;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) {
                    r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                } else if (e.startsWith("#")) {
                    r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                } else {
                    r = NAMED_ENTITIES.getOrDefault(e, m.group());
                }
            } catch (RuntimeException ex) {
                r = m.group(); // an invalid number stays as it is
            }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString();
    }
}
