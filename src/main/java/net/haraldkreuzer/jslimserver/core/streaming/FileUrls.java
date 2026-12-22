package net.haraldkreuzer.jslimserver.core.streaming;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * File paths and URLs (Perl: the URL helpers of Slim::Utils::Misc and Slim::Music::Info): file:// URLs as URI::file
 * writes them, the file of a URL, the last element of a path, the sort order of file names. Only what needs no
 * protocol table; what asks it is MediaUrls of core.library.
 */
public final class FileUrls {

    /**
     * Perl works with the raw bytes of a file name: the ANSI code page on Windows (e.g. cp1252),
     * UTF-8 on Linux. sun.jnu.encoding is the charset the JVM uses for file names on this system.
     */
    private static final Charset FILENAME_CHARSET =
            Charset.forName(System.getProperty("sun.jnu.encoding", Charset.defaultCharset().name()));

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private FileUrls() {
    }

    /** Perl: Slim::Music::Info::isFileURL($url) */
    public static boolean isFileURL(String url) {
        return url != null && url.regionMatches(true, 0, "file://", 0, 7);
    }

    /** Perl: Slim::Music::Info::isVolatileURL($url) */
    public static boolean isVolatileURL(String url) {
        return url != null && url.startsWith("tmp:");
    }

    /**
     * Perl: Slim::Utils::Misc::fileURLFromPath — URI::file->new($path) with an empty host:
     * "file:///C:/Users/..." with %, ;, ?, # and every byte outside URI's $uric escaped
     * (unescaped: A-Za-z0-9 -_.!~*() and the reserved ;/?:@&=+$,[] apart from ; and ?).
     */
    public static String fileURLFromPath(Path file) {
        String path = file.toAbsolutePath().normalize().toString().replace(File.separatorChar, '/');
        if (!path.startsWith("/")) path = "/" + path;

        // Unlike Perl: a name the file name charset cannot encode is unreadable for Perl; Java uses UTF-8 then
        Charset charset = FILENAME_CHARSET.newEncoder().canEncode(path) ? FILENAME_CHARSET : StandardCharsets.UTF_8;

        StringBuilder url = new StringBuilder("file://");
        for (byte b : path.getBytes(charset)) {
            int c = b & 0xff;
            if (isUnescaped(c)) {
                url.append((char) c);
            } else {
                url.append('%').append(HEX[c >> 4]).append(HEX[c & 0xf]);
            }
        }
        return url.toString();
    }

    /** Perl: URI.pm $uric (reserved + unreserved) without the characters URI::file escapes in paths */
    private static boolean isUnescaped(int c) {
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) return true;
        return "-_.!~*()/:@&=+$,[]".indexOf(c) >= 0;
    }

    /**
     * Perl: Slim::Utils::Misc::pathFromFileURL — the file of a file:// URL, decoded with the file name
     * charset. A fragment (CUE track "#start-end") is ignored. Anything else is a path already and stays as it is
     * ("Path isn't a file URL").
     */
    public static Path pathFromFileURL(String url) {
        if (!url.regionMatches(true, 0, "file://", 0, "file://".length())) return Path.of(url);
        String s = url.substring("file://".length());
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        // drop the (empty) host, keep "/C:/..." → "C:/..." on Windows
        int slash = s.indexOf('/');
        if (slash > 0) s = s.substring(slash);
        if (s.length() > 2 && s.charAt(0) == '/' && s.charAt(2) == ':') s = s.substring(1);

        byte[] bytes = percentDecode(s);
        Path path = Path.of(new String(bytes, FILENAME_CHARSET));
        if (!Files.exists(path) && FILENAME_CHARSET != StandardCharsets.UTF_8) {
            // see fileURLFromPath: names the file name charset cannot encode are stored as UTF-8
            Path utf8 = Path.of(new String(bytes, StandardCharsets.UTF_8));
            if (Files.exists(utf8)) return utf8;
        }
        return path;
    }

    private static byte[] percentDecode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()
                    && Character.digit(s.charAt(i + 1), 16) >= 0 && Character.digit(s.charAt(i + 2), 16) >= 0) {
                out.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                i += 2;
            } else {
                byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.write(b, 0, b.length);
            }
        }
        return out.toByteArray();
    }

    /** Perl: Slim::Utils::Misc::unescape($in) — %XX decoded, read as UTF-8 */
    public static String unescape(String in) {
        if (in == null) return null;
        return new String(percentDecode(in), StandardCharsets.UTF_8);
    }

    /** Perl: Slim::Utils::Misc::anchorFromURL($url) — the part after '#', or undef */
    public static String anchorFromURL(String url) {
        if (url == null) return null;
        int hash = url.indexOf('#');
        return hash >= 0 ? url.substring(hash + 1) : null;
    }

    /** Perl: Slim::Utils::Misc::stripAnchorFromURL — "file.flac#12.5-20" → "file.flac" */
    public static String stripAnchorFromURL(String url) {
        return url.replaceFirst("#[\\d.]+-.*$", "");
    }

    /**
     * Perl: the local part of Slim::Music::Info::fileName($j) — the last path element of a file path or file URL,
     * (splitdir($j))[-1] || $j. A remote URL is MediaUrls.fileName's.
     */
    public static String lastPathElement(String j) {
        if (j == null) return null;
        if (isFileURL(j)) {
            j = pathFromFileURL(j).toString();
        }
        String[] parts = j.split("[\\\\/]");
        String last = parts.length > 0 ? parts[parts.length - 1] : "";
        return !last.isEmpty() ? last : j;
    }

    /**
     * Perl: Slim::Music::Info::sortFilename(@files) — sorted by lc(utf8encode_locale(fileName($_))) with
     * cmp under "use locale". LMS runs with the C collation, so this is a byte compare of the file name in
     * the locale charset, with only A-Z folded to lower case (as compared against LMS 8.3.0 on Windows).
     * The items of a folder are local, so fileName is its local part.
     */
    public static List<String> sortFilename(List<String> files) {
        List<String> sorted = new ArrayList<>(files);
        sorted.sort(Comparator.comparing((String f) -> lcBytes(encodeLocale(lastPathElement(f))),
                Arrays::compareUnsigned));
        return sorted;
    }

    private static byte[] lcBytes(byte[] b) {
        byte[] lc = b.clone();
        for (int i = 0; i < lc.length; i++) {
            if (lc[i] >= 'A' && lc[i] <= 'Z') lc[i] += 32;
        }
        return lc;
    }

    /** The file name charset of the system: how Perl's byte strings name files (cp1252 on Windows, UTF-8 on Linux) */
    public static Charset fileNameCharset() {
        return FILENAME_CHARSET;
    }

    /**
     * Perl: Slim::Utils::Unicode::encode_locale($string) — the bytes of a string in the file name
     * charset of the system (cp1252 on Windows).
     */
    public static byte[] encodeLocale(String s) {
        return s.getBytes(FILENAME_CHARSET);
    }

    /**
     * Perl: a byte string used as a file name — Perl passes the raw bytes to the file system, which reads
     * them in the file name charset (cp1252 on Windows); Java decodes them with that charset.
     */
    public static String decodeLocale(byte[] bytes) {
        return new String(bytes, FILENAME_CHARSET);
    }
}
