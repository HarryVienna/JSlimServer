package net.haraldkreuzer.jslimserver.core.format;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * Seeking in local files by format (Perl: Slim::Player::Protocols::File canSeek and open with seekdata,
 * Slim::Formats->classForFormat): FLAC (frame headers), WAV (PCM data), MP3 (Xing TOC or bitrate). The other formats
 * follow with their classes.
 */
public final class AudioFormats {

    private static final Logger LOGGER = LoggerFactory.getLogger(AudioFormats.class);

    private AudioFormats() {
    }

    /** Perl: canSeek — can a time be found in this file */
    public static boolean canSeek(Path file) {
        return canSeek(file.getFileName().toString());
    }

    /** Perl: canSeek — by the name or URL of the file (only its extension counts) */
    public static boolean canSeek(String nameOrUrl) {
        return switch (extension(nameOrUrl)) {
            case "flac", "wav", "wave", "mp3" -> true;
            default -> false;
        };
    }

    /**
     * The bytes for the time range startMs..endMs (null: from the start / to the end) — CUE tracks and seeking.
     * Formats that cannot seek get the whole file.
     */
    public static StreamRange streamRange(Path file, Long startMs, Long endMs) {
        try {
            return switch (extension(file)) {
                case "flac" -> pcmLike(file, startMs, endMs, true);
                case "wav", "wave" -> pcmLike(file, startMs, endMs, false);
                case "mp3" -> mp3(file, startMs, endMs);
                default -> StreamRange.whole();
            };
        } catch (IOException e) {
            LOGGER.warn("Could not find the stream range in {}: {}", file.getFileName(), e.getMessage());
            return StreamRange.whole();
        }
    }

    /**
     * Perl: Song stripHeader with Protocols::File open — a WAV or AIFF the player gets as pcm: only the samples
     * (audio_offset up to audio_offset + audio_size) of the range; the header and the chunks after the samples never
     * reach the player. The range as it is if the file has no samples to find.
     */
    public static StreamRange withoutHeader(Path file, StreamRange range) {
        try {
            Optional<WavFormat.Samples> samples = WavFormat.samples(file);
            if (samples.isEmpty()) {
                LOGGER.warn("No samples found in {}, streaming it with its header", file.getFileName());
                return range;
            }
            long start = Math.max(range.start(), samples.get().offset());
            long end = range.end() < 0 ? samples.get().end() : Math.min(range.end(), samples.get().end());
            return new StreamRange(0, 0, start, Math.max(start, end));
        } catch (IOException e) {
            LOGGER.warn("Could not find the samples in {}: {}", file.getFileName(), e.getMessage());
            return range;
        }
    }

    /** FLAC and WAV (AudioByteSeeker); a FLAC from the middle gets the header up to the first frame */
    private static StreamRange pcmLike(Path file, Long startMs, Long endMs, boolean flac) {
        long start = startMs != null ? AudioByteSeeker.findStartByte(file, startMs) : 0;
        long end = AudioByteSeeker.findEndByte(file, endMs);
        long headerEnd = flac && start > 0 ? AudioByteSeeker.findFlacFirstFramePos(file) : 0;
        return new StreamRange(0, headerEnd, start, end);
    }

    /**
     * MP3 — Perl: findFrameBoundaries for start and end; from the middle the first frame (the Xing/Info frame)
     * goes first (Slim::Formats::MP3::getInitialAudioBlock).
     */
    private static StreamRange mp3(Path file, Long startMs, Long endMs) throws IOException {
        long start = 0;
        long headerStart = 0;
        long headerEnd = 0;
        if (startMs != null && startMs > 0) {
            start = Math.max(Mp3Format.findFrame(file, startMs), 0);
            Mp3Format.Info info = Mp3Format.parse(file);
            if (start > 0 && info != null) {
                long secondFrame = Mp3Format.findFrameAfter(file, info.audioOffset() + 1);
                if (secondFrame > info.audioOffset()) {
                    headerStart = info.audioOffset();
                    headerEnd = secondFrame;
                }
            }
        }
        long end = endMs != null ? Mp3Format.findFrame(file, endMs) : -1;
        return new StreamRange(headerStart, headerEnd, start, end);
    }

    private static String extension(Path file) {
        return extension(file.getFileName().toString());
    }

    private static String extension(String name) {
        // a URL may carry a CUE anchor (#2, #start-end) or a query
        int cut = name.length();
        for (char c : new char[]{'#', '?'}) {
            int at = name.indexOf(c);
            if (at >= 0 && at < cut) cut = at;
        }
        String lower = name.substring(0, cut).toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        int slash = Math.max(lower.lastIndexOf('/'), lower.lastIndexOf('\\'));
        return dot > slash ? lower.substring(dot + 1) : "";
    }
}
