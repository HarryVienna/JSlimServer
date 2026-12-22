package net.haraldkreuzer.jslimserver.core.transcode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

import static net.haraldkreuzer.jslimserver.core.format.ContentTypes.*;
import static net.haraldkreuzer.jslimserver.core.transcode.Capability.*;

/**
 * The conversion table: the lines of the LMS convert.conf as typed rules, every
 * conversion done by ffmpeg instead of faad/flac/lame/sox, and the choice of Perl's
 * Slim::Player::TranscodingHelper::getConvertCommand2.
 */
public final class TranscodeTable {

    private static final Logger LOGGER = LoggerFactory.getLogger(TranscodeTable.class);

    /** Perl convert.conf "-" lines: the player gets the audio as it is */
    private static final String[][] PASSTHROUGH = {
            {AAC, AAC}, {MP4, AAC}, {ALC, ALC}, {AIF, AIF}, {AIF, PCM}, {WAV, WAV},
            {WAV, PCM}, {FLC, FLC}, {MP3, MP3}, {OGG, OGG}, {OGF, OGF}, {OPS, OPS},
            {WMA, WMA}, {WMAL, WMAL}, {WMAP, WMAP},
            // DSD as it is for a player that decodes it (Squeezelite reports dsf and dff)
            {DSF, DSF}, {DFF, DFF},
    };

    /** Perl convert.conf lines with a command: source → targets */
    private static final Map<String, List<String>> CONVERSIONS = new LinkedHashMap<>();

    static {
        CONVERSIONS.put(AAC, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(MP4, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(MP4X, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(ALC, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(ALCX, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(AIF, List.of(FLC, MP3));
        CONVERSIONS.put(WAV, List.of(FLC, MP3));
        CONVERSIONS.put(FLC, List.of(AIF, MP3, PCM));
        CONVERSIONS.put(OGG, List.of(AIF, FLC, MP3, PCM));
        CONVERSIONS.put(OGF, List.of(FLC));
        CONVERSIONS.put(OPS, List.of(AIF, FLC, MP3, PCM));
        CONVERSIONS.put(WMA, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(WMAL, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(WMAP, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(MPC, List.of(AIF, FLC, MP3, PCM));
        CONVERSIONS.put(APE, List.of(FLC, MP3, PCM));
        CONVERSIONS.put(WVP, List.of(FLC, MP3, PCM));
        // DSD for every other player: ffmpeg decodes it (dsd_lsbf/msbf), the rate goes down to the player's
        // maximum (RESAMPLE, the 44.1 kHz family); not the LMS 8.3, which converts DSD only with its own tools
        CONVERSIONS.put(DSF, List.of(FLC, PCM));
        CONVERSIONS.put(DFF, List.of(FLC, PCM));
        // Raw PCM capture streams (e.g. PipeWire / local capture): encoded to FLAC, MP3 or PCM for the player
        CONVERSIONS.put(S16LE, List.of(FLC, MP3, PCM, AIF));
        CONVERSIONS.put(S24LE, List.of(FLC, MP3, PCM, AIF));
    }

    /** Perl convert.conf "transcode" lines: the player's own format, converted (bitrate limit, seeking) */
    private static final String[][] TRANSCODE_PROFILES = {{MP3, MP3}, {FLC, FLC}};

    private final Map<String, TranscodeRule> rules = new LinkedHashMap<>();

    private TranscodeTable() {
    }

    /** The table of the LMS 8.3.0 convert.conf, executed by ffmpeg */
    public static TranscodeTable standard() {
        TranscodeTable table = new TranscodeTable();
        for (String[] p : PASSTHROUGH) {
            table.add(new TranscodeRule(p[0], p[1], true, false, EnumSet.of(STDIN, FILE)));
        }
        CONVERSIONS.forEach((source, targets) -> {
            for (String target : targets) table.add(new TranscodeRule(source, target, false, false, ffmpegCaps(target)));
        });
        for (String[] p : TRANSCODE_PROFILES) {
            table.add(new TranscodeRule(p[0], p[1], false, true, ffmpegCaps(p[1])));
        }
        return table;
    }

    /** ffmpeg reads stdin or a file, seeks, resamples, reduces the depth; only an MP3 target can have a bitrate limit */
    private static Set<Capability> ffmpegCaps(String target) {
        EnumSet<Capability> caps = EnumSet.of(STDIN, FILE, START, END, RESAMPLE, BIT_DEPTH);
        if (MP3.equals(target)) caps.add(BITRATE);
        return caps;
    }

    private void add(TranscodeRule rule) {
        rules.put(key(rule.source(), rule.target(), rule.forceProfile()), rule);
    }

    private static String key(String source, String target, boolean forceProfile) {
        return source + "-" + target + (forceProfile ? "-transcode" : "");
    }

    /**
     * Perl: getConvertCommand2 with the server pref prioritizeNative (default on) — the player's own format of the
     * source goes first (for WAV pcm as well), further formats containing the type are dropped like Perl's grep.
     */
    public static List<String> prioritizeNative(String sourceType, List<String> playerFormats) {
        List<String> types = new ArrayList<>(List.of(sourceType));
        if (sourceType.contains(WAV)) types.addFirst(PCM);
        List<String> formats = new ArrayList<>(playerFormats);
        for (String type : types) {
            Optional<String> native_ = formats.stream().filter(f -> f.contains(type)).findFirst();
            if (native_.isEmpty()) continue;
            List<String> reordered = new ArrayList<>(List.of(native_.get()));
            formats.stream().filter(f -> !f.contains(type)).forEach(reordered::add);
            formats = reordered;
        }
        return formats;
    }

    /**
     * Perl: getConvertCommand2 — the player's formats in their order; for each the rule "type-format", and for the
     * player's own format also "type-format-transcode". A rule must offer one of the stream modes and every needed
     * feature; one that lacks wanted features is kept in reserve for a better offer.
     *
     * @param sourceType      the type of the audio
     * @param playerFormats   what the player decodes, in its order of preference (Perl: CapabilitiesHelper::supportedFormats)
     * @param streamModes     how the input can get in (a local file: FILE; a stream the server reads: STDIN)
     * @param need            features that must be there (START/END for seeking and CUE, RESAMPLE)
     * @param want            features that should be there (BITRATE for a bitrate limit)
     * @param passthroughSeek the server can seek in the source itself (AudioFormats) — passthrough then offers START/END
     */
    public Optional<Transcoding> choose(String sourceType, List<String> playerFormats, Set<Capability> streamModes,
                                       Set<Capability> need, Set<Capability> want, boolean passthroughSeek) {
        return choose(sourceType, playerFormats, streamModes, need, want, passthroughSeek, true);
    }

    /** @param converterAvailable false: only passthrough rules (Perl: checkBin finds no program) */
    public Optional<Transcoding> choose(String sourceType, List<String> playerFormats, Set<Capability> streamModes,
                                       Set<Capability> need, Set<Capability> want, boolean passthroughSeek,
                                       boolean converterAvailable) {
        List<TranscodeRule> profiles = new ArrayList<>();
        for (String format : playerFormats) {
            TranscodeRule rule = rules.get(key(sourceType, format, false));
            if (rule != null) profiles.add(rule);
            if (sourceType.equals(format)) {
                TranscodeRule force = rules.get(key(sourceType, format, true));
                if (force != null) profiles.add(force);
            }
        }

        Transcoding backup = null;
        int backupMissing = Integer.MAX_VALUE;

        for (TranscodeRule rule : profiles) {
            if (!rule.passthrough() && !converterAvailable) continue;
            Set<Capability> caps = EnumSet.copyOf(rule.capabilities());
            if (rule.passthrough() && passthroughSeek) {
                caps.add(START);
                caps.add(END);
            }

            Capability mode = null;
            for (Capability m : List.of(FILE, STDIN, REMOTE)) {
                if (streamModes.contains(m) && caps.contains(m)) {
                    mode = m;
                    break;
                }
            }
            if (mode == null) {
                LOGGER.debug("Rejecting {}->{}: no stream mode of {}", rule.source(), rule.target(), streamModes);
                continue;
            }
            if (!caps.containsAll(need)) {
                LOGGER.debug("Rejecting {}->{}: needs {}", rule.source(), rule.target(), need);
                continue;
            }

            EnumSet<Capability> used = need.isEmpty() ? EnumSet.noneOf(Capability.class) : EnumSet.copyOf(need);
            int missing = 0;
            for (Capability w : want) {
                if (caps.contains(w)) used.add(w); else missing++;
            }
            Transcoding transcoding = new Transcoding(rule, mode, used);

            if (missing == 0) {
                LOGGER.info("Matched: {}->{} via {}", sourceType, rule.target(), rule.passthrough() ? "-" : "ffmpeg");
                return Optional.of(transcoding);
            }
            // Save this - maybe we get a better offer later
            if (missing < backupMissing) {
                backup = transcoding;
                backupMissing = missing;
            }
        }

        if (backup != null) {
            LOGGER.info("Matched: {}->{} via {} (without {})", sourceType, backup.streamFormat(),
                    backup.isPassthrough() ? "-" : "ffmpeg", want);
            return Optional.of(backup);
        }
        LOGGER.info("Error: Didn't find any command matches for type: {}", sourceType);
        return Optional.empty();
    }
}
