package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;

/**
 * What the strm 's' frame needs to know about the audio (Perl: Squeezebox::stream_s — the format dispatch and the
 * buffer threshold), for a local track or a remote stream.
 *
 * @param contentType     the format (Perl content type: mp3, flc, aac, mp4, ogg, wav, aif …)
 * @param filesize        bytes of a local file, null if unknown (the buffer threshold is reduced for small files)
 * @param bufferThreshold KB to buffer before starting, null for the player pref (255)
 */
public record StreamFormat(String contentType, Integer samplerate, Integer samplesize, Integer channels, Long filesize,
                           Integer bufferThreshold) {

    public static StreamFormat of(Track track) {
        return new StreamFormat(track.getContent_type(), track.getSamplerate(), track.getSamplesize(),
                track.getChannels(), track.getFilesize(), null);
    }

    /**
     * A remote stream — Perl: Squeezebox::play, "Calculate the correct buffer threshold for remote URLs": the seconds
     * of bufferSecs at the stream bitrate, 20 KB if unknown, at most 255.
     */
    public static StreamFormat remote(String format, int bitrateKbps, int bufferSecs) {
        int threshold = 20;
        if (bitrateKbps > 0) {
            threshold = Math.min(255, (bitrateKbps * 1000 / 8) * bufferSecs / 1000);
        }
        return new StreamFormat(format, null, null, null, null, threshold);
    }

    /**
     * Low-latency buffer threshold (~0.8–1.2 s) for a live 1x-realtime raw PCM capture stream encoded to this target
     * format: enough headroom for the player's output ring and short Wi-Fi jitter without sluggish starts/skips.
     */
    public StreamFormat forLiveRawPcm(String sourceType) {
        int thresholdKb = switch (contentType) {
            case ContentTypes.MP3 -> 64;
            default -> ContentTypes.S24LE.equals(sourceType) ? 240 : 160;
        };
        return new StreamFormat(contentType, samplerate, samplesize, channels, filesize, thresholdKb);
    }
}
