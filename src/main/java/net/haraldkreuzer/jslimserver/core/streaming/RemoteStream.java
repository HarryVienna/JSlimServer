package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.format.ContentTypes;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.Locale;

/**
 * An open remote audio stream for the proxy: the audio without ICY metadata and what the station tells about itself
 * (Perl: Slim::Player::Protocols::HTTP parseHeaders — icy-name, icy-br, Content-Type).
 *
 * @param bitrateKbps 0 if unknown
 * @param stationName icy-name, null if none
 */
public record RemoteStream(String url, String contentType, int bitrateKbps, String stationName, InputStream audio)
        implements Closeable {

    /** Perl: Squeezebox2::canLoop — 3 MB */
    static final int MAX_LOOP_BYTES = 3 * 1024 * 1024;

    /**
     * The format of the audio (Perl: Slim::Music::Info::mimeToType): mp3, aac, ogg, flc, mp4, or raw PCM
     * ({@code s16le}, {@code s24le}); mp3 if unknown.
     */
    public String format() {
        String type = contentType != null ? contentType.toLowerCase(Locale.ROOT) : "";
        if (type.contains("aac")) return ContentTypes.AAC;
        if (type.contains("ogg")) return ContentTypes.OGG;
        if (type.contains("flac")) return ContentTypes.FLC;
        if (type.contains("mp4") || type.contains("m4a")) return ContentTypes.MP4;
        if (type.contains(ContentTypes.S24LE)) return ContentTypes.S24LE;
        if (type.contains(ContentTypes.S16LE) || type.contains("audio/l16")) return ContentTypes.S16LE;
        return ContentTypes.MP3;
    }

    /** True when this stream delivers headerless raw PCM samples rather than a containerized/compressed stream. */
    public boolean isRawPcm() {
        return ContentTypes.isRawPcm(format());
    }

    /** Sample rate parameter from a raw PCM content type (e.g. {@code rate=44100}), or null if unspecified */
    public Integer inputSampleRate() {
        return mimeIntParam("rate");
    }

    /** Channel count parameter from a raw PCM content type (e.g. {@code channels=2}), or null if unspecified */
    public Integer inputChannels() {
        return mimeIntParam("channels");
    }

    private Integer mimeIntParam(String key) {
        if (contentType == null) return null;
        String lower = contentType.toLowerCase(Locale.ROOT);
        for (String part : lower.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith(key + "=")) {
                try {
                    int value = Integer.parseInt(trimmed.substring(key.length() + 1).trim());
                    return value > 0 ? value : null;
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * The stream repeating endlessly, if it is small enough to hold (Perl: Squeezebox2::canLoop — under 3 MB, else
     * it plays once). Reads the stream to its end.
     */
    public RemoteStream looped() throws IOException {
        byte[] data;
        try {
            data = audio.readNBytes(MAX_LOOP_BYTES + 1);
        } catch (IOException e) {
            audio.close();
            throw e;
        }
        if (data.length > MAX_LOOP_BYTES) {
            return new RemoteStream(url, contentType, bitrateKbps, stationName,
                    new SequenceInputStream(new ByteArrayInputStream(data), audio));
        }
        audio.close();
        if (data.length == 0) throw new IOException("empty sound " + url);
        return new RemoteStream(url, contentType, bitrateKbps, stationName, new LoopingInputStream(data));
    }

    @Override
    public void close() throws IOException {
        audio.close();
    }
}
