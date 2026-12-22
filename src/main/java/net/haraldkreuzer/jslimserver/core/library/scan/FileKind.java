package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.format.TrackTags;

import java.util.Optional;

/**
 * The content type of an audio file and whether it is lossless, for a track of its own and for the tracks of a cue
 * sheet.
 */
record FileKind(String contentType, boolean lossless) {

    /**
     * Perl: Slim::Formats->readTags — the type by the suffix, unless the format knows it better (CONTENT_TYPE: alc,
     * mp4x, alcx, wmal); LOSSLESS by the type (only Slim::Formats::FLAC, DSD, Movie (ALAC) and WMA set it, not WAV,
     * AIFF, APE or WavPack) or as the format says.
     *
     * @param suffixType the content type of the file's suffix
     * @param tags       the file's tags; empty if they cannot be read
     */
    static FileKind of(String suffixType, Optional<TrackTags> tags) {
        String type = tags.flatMap(t -> t.first("CONTENT_TYPE")).orElse(suffixType);
        boolean lossless = switch (type) {
            case "flc", "dff", "dsf", "alc", "alcx" -> true;
            default -> tags.flatMap(t -> t.first("LOSSLESS")).filter("1"::equals).isPresent();
        };
        return new FileKind(type, lossless);
    }
}
