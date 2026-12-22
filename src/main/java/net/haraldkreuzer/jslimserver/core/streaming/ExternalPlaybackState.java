package net.haraldkreuzer.jslimserver.core.streaming;

/**
 * Live playback timeline and seekability reported by an external {@link ProtocolHandler} whose continuous audio stream
 * plays discrete tracks with their own elapsed time, duration and seek support.
 *
 * @param elapsedSeconds  current position within the active track in seconds ({@code >= 0})
 * @param durationSeconds total duration of the active track in seconds ({@code 0} if unknown)
 * @param canSeek         whether the external source accepts seek commands for the active track
 */
public record ExternalPlaybackState(double elapsedSeconds, double durationSeconds, boolean canSeek) {
}
