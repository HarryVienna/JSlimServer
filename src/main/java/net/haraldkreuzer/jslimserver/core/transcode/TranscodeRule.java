package net.haraldkreuzer.jslimserver.core.transcode;

import java.util.Set;

/**
 * One line of the conversion table (Perl: convert.conf "source target model player" + command + capabilities).
 *
 * @param source        the type of the audio (Perl content type: flc, mp3, aac, mp4, alc, ogg …)
 * @param target        the format the player gets
 * @param passthrough   the audio goes to the player as it is (Perl command "-")
 * @param forceProfile  a "transcode" line: used when the source has the player's format but needs converting (Perl:
 *                      "mp3 mp3 transcode *" for a bitrate limit)
 * @param capabilities  what the rule can do
 */
public record TranscodeRule(String source, String target, boolean passthrough, boolean forceProfile,
                            Set<Capability> capabilities) {
}
