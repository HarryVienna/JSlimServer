package net.haraldkreuzer.jslimserver.core.transcode;

import net.haraldkreuzer.jslimserver.core.format.ContentTypes;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The ffmpeg arguments for a conversion (one program instead of faad, flac, lame, sox, wmadec …). The
 * output is what the convert.conf commands produce: FLAC at compression level 0, MP3 via LAME, raw 16-bit PCM
 * little-endian (pcm) or big-endian (aif).
 */
public final class FfmpegCommand {

    /** The ffmpeg demuxer for a stream on stdin, so ffmpeg does not have to guess from a few bytes */
    private static final Map<String, String> INPUT_FORMATS = Map.of(
            ContentTypes.AAC, "aac", ContentTypes.MP3, "mp3", ContentTypes.OGG, "ogg", ContentTypes.OPS, "ogg",
            ContentTypes.FLC, "flac", ContentTypes.WAV, "wav", ContentTypes.AIF, "aiff",
            ContentTypes.DSF, "dsf", ContentTypes.DFF, "iff");

    /** Perl: the lame default of convert.conf without a bitrate limit would be 128 kbit/s; ffmpeg gets the maximum */
    private static final int DEFAULT_MP3_KBPS = 320;

    /**
     * @param file            the local file, null if the audio comes on stdin
     * @param sourceType      the type of the audio (for stdin)
     * @param startSec        where to start (Capability START), 0 for the beginning
     * @param endSec          where to end (Capability END), null for the end
     * @param bitrateKbps     the bitrate limit for an MP3 target (Capability BITRATE), 0 for none
     * @param sampleRate      the sample rate to resample to (Capability RESAMPLE), null to keep it
     * @param maxSampleSize   the bits per sample the player takes at most (16 or 24)
     * @param inputSampleRate sample rate of a raw PCM stdin stream (null defaults to 44100)
     * @param inputChannels   channel count of a raw PCM stdin stream (null defaults to 2)
     */
    public record Options(Path file, String sourceType, double startSec, Double endSec, int bitrateKbps,
                          Integer sampleRate, int maxSampleSize, Integer inputSampleRate, Integer inputChannels) {

        public Options(Path file, String sourceType, double startSec, Double endSec, int bitrateKbps,
                       Integer sampleRate, int maxSampleSize) {
            this(file, sourceType, startSec, endSec, bitrateKbps, sampleRate, maxSampleSize, null, null);
        }

        public static Options file(Path file) {
            return new Options(file, null, 0, null, 0, null, 24);
        }

        public static Options stdin(String sourceType) {
            return new Options(null, sourceType, 0, null, 0, null, 24);
        }
    }

    private FfmpegCommand() {
    }

    /** The arguments after the program */
    public static List<String> arguments(Transcoding transcoding, Options options) {
        List<String> args = new ArrayList<>(List.of("-hide_banner", "-loglevel", "error"));

        if (options.file() != null) {
            args.add("-nostdin");
            if (options.startSec() > 0) args.addAll(List.of("-ss", seconds(options.startSec())));
            args.addAll(List.of("-i", options.file().toString()));
        } else if (ContentTypes.isRawPcm(options.sourceType())) {
            // Avoid ffmpeg's default 5.0 s analyzeduration stall on a 1x-realtime raw PCM pipe
            int inRate = options.inputSampleRate() != null ? options.inputSampleRate() : 44_100;
            int inChannels = options.inputChannels() != null ? options.inputChannels() : 2;
            args.addAll(List.of("-probesize", "32768", "-analyzeduration", "0",
                    "-f", options.sourceType(), "-ar", String.valueOf(inRate),
                    "-ac", String.valueOf(inChannels), "-i", "pipe:0"));
        } else {
            // a live stream: start after a few KB instead of probing up to 5 MB (minutes for a radio station)
            args.addAll(List.of("-probesize", "32768", "-analyzeduration", "0"));
            String demuxer = INPUT_FORMATS.get(options.sourceType());
            if (demuxer != null) args.addAll(List.of("-f", demuxer));
            args.addAll(List.of("-i", "pipe:0"));
        }

        if (options.endSec() != null) {
            args.addAll(List.of("-t", seconds(Math.max(0, options.endSec() - options.startSec()))));
        }

        // the first audio stream only: no cover art, no second stream
        args.addAll(List.of("-map", "0:a:0", "-vn"));

        if (options.sampleRate() != null && transcoding.used().contains(Capability.RESAMPLE)) {
            args.addAll(List.of("-ar", String.valueOf(options.sampleRate())));
        }

        switch (transcoding.streamFormat()) {
            case ContentTypes.FLC -> {
                args.addAll(List.of("-c:a", "flac"));
                // the source's depth if the player takes it (float from a lossy decoder becomes 24 bit), else 16
                if (options.maxSampleSize() <= 16) args.addAll(List.of("-sample_fmt", "s16"));
                args.addAll(List.of("-compression_level", "0", "-f", "flac"));
            }
            case ContentTypes.MP3 -> args.addAll(List.of("-c:a", "libmp3lame", "-b:a", mp3Kbps(transcoding, options) + "k",
                    "-f", "mp3"));
            case ContentTypes.PCM -> args.addAll(List.of("-c:a", "pcm_s16le", "-ac", "2", "-f", "s16le"));
            case ContentTypes.AIF -> args.addAll(List.of("-c:a", "pcm_s16be", "-ac", "2", "-f", "s16be"));
            default -> throw new IllegalArgumentException("ffmpeg cannot produce " + transcoding.streamFormat());
        }

        // every packet to the player at once, not when the output buffer is full
        args.addAll(List.of("-flush_packets", "1", "pipe:1"));
        return args;
    }

    /**
     * Perl: Song guessBitrateFromFormat — the bits per second of what {@link #arguments} makes: of MP3 the ones asked
     * for, of PCM 16 bit stereo at its sample rate (null: 44100), of FLAC half of a CD, as nobody knows before how far
     * it gets compressed
     */
    public static int bitrate(Transcoding transcoding, Options options, Integer sampleRate) {
        return switch (transcoding.streamFormat()) {
            case ContentTypes.MP3 -> mp3Kbps(transcoding, options) * 1000;
            case ContentTypes.FLC -> 44_100 * 16;
            default -> (sampleRate != null ? sampleRate : 44_100) * 16 * 2;
        };
    }

    private static int mp3Kbps(Transcoding transcoding, Options options) {
        return transcoding.used().contains(Capability.BITRATE) && options.bitrateKbps() > 0 ? options.bitrateKbps()
                : DEFAULT_MP3_KBPS;
    }

    private static String seconds(double s) {
        return String.format(Locale.ROOT, "%.3f", s);
    }
}
