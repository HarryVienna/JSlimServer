package net.haraldkreuzer.jslimserver.core.format;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The content types of the server (Perl: types.conf and the type helpers of Slim::Music::Info): the suffixes of each
 * type and whether it is audio, a playlist or a list.
 */
public final class ContentTypes {

    // Audio content types (canonical LMS/JSlimServer codes)
    public static final String AAC = "aac";
    public static final String AIF = "aif";
    public static final String ALC = "alc";
    public static final String ALCX = "alcx";
    public static final String APE = "ape";
    public static final String DFF = "dff";
    public static final String DSF = "dsf";
    public static final String FLC = "flc";
    public static final String MP3 = "mp3";
    public static final String MP4 = "mp4";
    public static final String MP4X = "mp4x";
    public static final String MPC = "mpc";
    public static final String OGF = "ogf";
    public static final String OGG = "ogg";
    public static final String OPS = "ops";
    public static final String PCM = "pcm";
    public static final String S16LE = "s16le";
    public static final String S24LE = "s24le";
    public static final String SLS = "sls";
    public static final String SPDR = "spdr";
    public static final String SRC = "src";
    public static final String WAV = "wav";
    public static final String WMA = "wma";
    public static final String WMAL = "wmal";
    public static final String WMAP = "wmap";
    public static final String WVP = "wvp";
    public static final String WVPX = "wvpx";

    // Playlist & list content types
    public static final String ASX = "asx";
    public static final String CPL = "cpl";
    public static final String CUE = "cue";
    public static final String DIR = "dir";
    public static final String FEC = "fec";
    public static final String ITU = "itu";
    public static final String LNK = "lnk";
    public static final String M3U = "m3u";
    public static final String MMP = "mmp";
    public static final String MOOD = "mood";
    public static final String PLS = "pls";
    public static final String RND = "rnd";
    public static final String SSP = "ssp";
    public static final String WPL = "wpl";
    public static final String XPF = "xpf";
    public static final String UNK = "unk";

    /**
     * Perl: types.conf — content type, its suffixes and its slim type (audio, playlist, list).
     * Rows with "-" as suffix have no suffix; "playlist:" style suffixes are protocol prefixes.
     */
    private static final String[][] TYPES = {
            {AIF, "aif,aiff", "audio"}, {ALC, "-", "audio"}, {ALCX, "-", "audio"}, {APE, "ape", "audio"},
            {ASX, "asx,wax", "playlist"}, {CUE, "cue", "playlist"}, {DFF, "dff", "audio"}, {DIR, "-", "list"},
            {DSF, "dsf", "audio"}, {FLC, "flac,flc,fla", "audio"}, {FEC, "-", "playlist"}, {LNK, "lnk", "list"},
            {M3U, "m3u,m3u8", "playlist"}, {AAC, "aac", "audio"}, {MP4, "m4a,mp4,m4b", "audio"},
            {MP4X, "-", "audio"}, {MP3, "mp2,mp3", "audio"}, {MPC, "mpc,mp+", "audio"}, {OGG, "ogg,oga", "audio"},
            {OGF, "-", "audio"}, {OPS, "opus", "audio"}, {PCM, "pcm", "audio"}, {PLS, "pls", "playlist"},
            {S16LE, "-", "audio"}, {S24LE, "-", "audio"},
            {SLS, "-", "audio"}, {WAV, "wav,wave", "audio"}, {WMA, "wma", "audio"}, {WMAL, "-", "audio"},
            {WMAP, "-", "audio"}, {WPL, "wpl", "playlist"}, {WVP, "wv", "audio"}, {WVPX, "-", "audio"},
            {XPF, "xspf", "playlist"}, {SRC, "-", "audio"}, {SPDR, "-", "audio"},
            {ITU, "itunesplaylist:", "playlist"}, {MMP, "musicipplaylist:", "playlist"}, {MOOD, "-", "playlist"},
            {SSP, "playlist:", "playlist"}, {CPL, "clientplaylist:", "playlist"}, {RND, "-", "playlist"},
    };

    /** Perl: %slimTypes — content type → audio | playlist | list */
    private static final Map<String, String> SLIM_TYPES = new HashMap<>();
    /** Perl: %suffixes — suffix → content type */
    private static final Map<String, String> SUFFIXES = new LinkedHashMap<>();
    static {
        for (String[] t : TYPES) {
            SLIM_TYPES.put(t[0], t[2]);
            if (!"-".equals(t[1])) for (String suffix : t[1].split(",")) SUFFIXES.put(suffix, t[0]);
        }
    }

    private static final Pattern SUFFIX = Pattern.compile("\\.([^./]+)$");
    private static final Pattern PROTOCOL = Pattern.compile("^([a-z]+:)");

    private ContentTypes() {
    }

    /** Perl: exists $suffixes{$suffix} — the suffix (lower case, without dot) belongs to a type of types.conf */
    public static boolean knownSuffix(String suffix) {
        return SUFFIXES.containsKey(suffix);
    }

    /** Perl: Slim::Music::Info::typeFromSuffix($path) — "unk" if the suffix is unknown */
    public static String typeFromSuffix(String path) {
        if (path != null) {
            Matcher m = SUFFIX.matcher(path);
            if (m.find()) {
                String type = SUFFIXES.get(m.group(1).toLowerCase(Locale.ROOT));
                if (type != null) return type;
            }
        }
        return UNK;
    }

    /**
     * Perl: the protocol prefix part of Slim::Music::Info::typeFromPath — the type of a URL whose protocol stands in
     * types.conf ("playlist:…" → ssp), empty otherwise. The rest of typeFromPath asks the protocol table
     * (core.library.MediaUrls).
     */
    public static Optional<String> typeFromProtocol(String fullpath) {
        if (fullpath == null) return Optional.empty();
        Matcher m = PROTOCOL.matcher(fullpath);
        return m.find() ? Optional.ofNullable(SUFFIXES.get(m.group(1))) : Optional.empty();
    }

    /** Perl: Slim::Music::Info::isDir($pathOrObj) — for an already resolved content type */
    public static boolean isDir(String type) {
        return DIR.equals(type);
    }

    /** Perl: Slim::Music::Info::isSong($pathOrObj) — the type if it is an audio type (resolved content type) */
    public static String isSong(String type) {
        return type != null && "audio".equals(SLIM_TYPES.get(type)) ? type : null;
    }

    /** Perl: Slim::Music::Info::isPlaylist($pathOrObj) — the type if it is a playlist type (resolved content type) */
    public static String isPlaylist(String type) {
        return type != null && "playlist".equals(SLIM_TYPES.get(type)) ? type : null;
    }

    /** Perl: Slim::Music::Info::isList($pathOrObj, $type) — the type if its slim type matches /list/ (also "playlist") */
    public static String isList(String type) {
        String slimType = type != null ? SLIM_TYPES.get(type) : null;
        return slimType != null && slimType.contains("list") ? type : null;
    }

    /** True for headerless raw PCM capture stream types ({@link #S16LE}, {@link #S24LE}). */
    public static boolean isRawPcm(String type) {
        return S16LE.equals(type) || S24LE.equals(type);
    }

    /** Perl: Slim::Music::Info::isCUE — for an already resolved content type: cue (or fec) */
    public static boolean isCUE(String type) {
        return CUE.equals(type) || FEC.equals(type);
    }

    /**
     * Perl: Slim::Music::Info::validTypeExtensions('list|audio') — the suffixes of audio and playlist
     * types, plus lnk (Windows) and cue, as regular expression.
     */
    public static Pattern validTypeExtensions() {
        return validTypeExtensions("list|audio");
    }

    /**
     * Perl: Slim::Music::Info::validTypeExtensions($findTypes) — image and video give no suffixes
     * (main::IMAGE and main::VIDEO are 0 in LMS 8.3.0).
     */
    public static Pattern validTypeExtensions(String findTypes) {
        Pattern find = Pattern.compile(findTypes);
        List<String> extensions = new ArrayList<>();
        if (!findTypes.equals("image") && !findTypes.equals("video")) {
            // audio files, playlists
            for (Map.Entry<String, String> e : SUFFIXES.entrySet()) {
                String slimType = SLIM_TYPES.get(e.getValue());
                if (slimType != null && find.matcher(slimType).find() && !e.getKey().contains(":")) {
                    extensions.add(Pattern.quote(e.getKey()));
                }
            }
        }
        // Always look for Windows shortcuts - but only on Windows machines.
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) extensions.add("lnk");
        // Always look for cue sheets when looking for audio.
        if (find.matcher("audio").find()) extensions.add("cue");
        return Pattern.compile("\\.(?:" + String.join("|", extensions) + ")$", Pattern.CASE_INSENSITIVE);
    }
}
