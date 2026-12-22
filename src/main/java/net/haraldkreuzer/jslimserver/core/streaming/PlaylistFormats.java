package net.haraldkreuzer.jslimserver.core.streaming;

import java.net.URI;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The entries of a remote playlist file (Perl: Slim::Formats::Playlists::M3U read, PLS read). Relative entries are
 * resolved against the URL of the playlist.
 */
public final class PlaylistFormats {

    private static final Pattern PLS_FILE = Pattern.compile("^\\s*File(\\d+)\\s*=\\s*(.+?)\\s*$", Pattern.CASE_INSENSITIVE);

    private PlaylistFormats() {
    }

    /** Is a response with this content type and URL a playlist file (and not audio)? */
    public static boolean isPlaylist(String contentType, String url) {
        String type = contentType != null ? contentType.toLowerCase(Locale.ROOT) : "";
        if (type.contains("mpegurl") || type.contains("scpls") || type.contains("pls+xml")) return true;
        if (type.startsWith("audio/")) return false;
        String path = pathOf(url);
        return path.endsWith(".m3u") || path.endsWith(".pls");
    }

    /** The URLs of the playlist in order; M3U unless it looks like PLS */
    public static List<String> entries(String body, String playlistUrl) {
        boolean pls = body.stripLeading().regionMatches(true, 0, "[playlist]", 0, 10)
                || pathOf(playlistUrl).endsWith(".pls");
        return pls ? pls(body, playlistUrl) : m3u(body, playlistUrl);
    }

    /** Perl: M3U read — every line that is not a comment (#EXTINF …) is an entry */
    static List<String> m3u(String body, String base) {
        List<String> entries = new ArrayList<>();
        for (String line : body.split("\\R")) {
            String entry = line.strip();
            if (entry.isEmpty() || entry.startsWith("#")) continue;
            entries.add(resolve(base, entry));
        }
        return entries;
    }

    /** Perl: PLS read — FileN=url, ordered by N */
    static List<String> pls(String body, String base) {
        SortedMap<Integer, String> files = new TreeMap<>();
        for (String line : body.split("\\R")) {
            Matcher m = PLS_FILE.matcher(line);
            if (m.matches()) files.put(Integer.parseInt(m.group(1)), resolve(base, m.group(2)));
        }
        return new ArrayList<>(files.values());
    }

    private static String resolve(String base, String entry) {
        try {
            return URI.create(base).resolve(entry.replace(" ", "%20")).toString();
        } catch (IllegalArgumentException e) {
            return entry;
        }
    }

    private static String pathOf(String url) {
        try {
            String path = URI.create(url).getPath();
            return path != null ? path.toLowerCase(Locale.ROOT) : "";
        } catch (IllegalArgumentException e) {
            return url.toLowerCase(Locale.ROOT);
        }
    }
}
