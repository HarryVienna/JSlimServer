package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.transcode.TranscodedStream;

/**
 * Audio converted by ffmpeg for the player (Perl: the transcoding pipeline behind /stream.mp3).
 *
 * @param format the format the player gets (flc, mp3, pcm, aif)
 */
public record TranscodedStreamTarget(TranscodedStream stream, String format) implements StreamSource {
}
