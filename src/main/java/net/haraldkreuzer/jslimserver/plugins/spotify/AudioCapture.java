package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;

import java.io.IOException;

/**
 * Abstraction over the audio sink and live raw PCM capture for a single Spotify Connect session.
 * The default Linux implementation uses a PipeWire null-sink via {@code pactl} + {@code pw-record} without any C code.
 */
public interface AudioCapture extends AutoCloseable {

    /** Output audio device/node name passed to {@code soloist --audio-device}. */
    String sinkName();

    /** Ensures the virtual audio sink exists before Soloist is started. */
    void prepareSink() throws IOException;

    /** Opens a fresh raw PCM {@link RemoteStream} reading from the virtual sink's monitor output. */
    RemoteStream openPcmStream(String url, String deviceName) throws IOException;

    /** Stops any running capture stream and removes the virtual audio sink. */
    @Override
    void close();
}
