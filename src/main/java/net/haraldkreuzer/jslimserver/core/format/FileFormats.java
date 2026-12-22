package net.haraldkreuzer.jslimserver.core.format;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reading an audio file by its content type (Perl: Slim::Formats->readTags with the class of the type,
 * Slim::Formats::*::getTag and getCoverArt): one class per format, each after Audio::Scan 1.02 and the Perl format
 * module.
 */
public final class FileFormats {

    private static final Logger LOGGER = LoggerFactory.getLogger(FileFormats.class);

    /** What the reading depends on besides the file (Perl: the prefs the format modules read) */
    public record Options(boolean tpe2AsAlbumArtist) {
    }

    private FileFormats() {
    }

    /** Perl: Slim::Formats->readTags — the tags, audio values and cover size; empty if the file cannot be read */
    public static Optional<FileMetadata> read(Path file, String contentType, Options options) {
        return read(file, contentType, options, false);
    }

    /** Perl: getCoverArt — the embedded picture with its data */
    public static Optional<FileMetadata.Picture> cover(Path file, String contentType) {
        return read(file, contentType, new Options(false), true).flatMap(FileMetadata::cover)
                .filter(picture -> picture.data().isPresent());
    }

    /**
     * Perl: the part of Slim::Formats->readTags for every format — SET as DISC and DISCC, the first of several DISC,
     * BOMs and a trailing NUL stripped, MusicBrainz IDs only as UUIDs (lower case)
     */
    static FileMetadata readTags(FileMetadata metadata) {
        TrackTags.Builder tags = new TrackTags.Builder();
        metadata.tags().values().forEach((key, values) -> {
            for (String value : values) {
                String clean = BOM.matcher(value).replaceFirst("");
                if (clean.endsWith("\u0000")) clean = clean.substring(0, clean.length() - 1);
                tags.add(key, clean);
            }
        });
        // Turn the tag SET into DISC and DISCC if it looks like # or #/#
        tags.get("SET").stream().findFirst().map(SET::matcher).filter(Matcher::find).ifPresent(m -> {
            // Strip leading 0s so that numeric compare at the db level works.
            tags.set("DISC", List.of(String.valueOf(Long.parseLong(m.group(1)))));
            if (m.group(2) != null) tags.set("DISCC", List.of(String.valueOf(Long.parseLong(m.group(2)))));
        });
        // Bug 2996 - check for multiple DISC tags.
        if (tags.get("DISC").size() > 1) tags.set("DISC", List.of(tags.get("DISC").getFirst()));
        // Bug 14587, sanity check all MusicBrainz ID tags to ensure it is a UUID and nothing more
        for (String key : List.copyOf(metadata.tags().values().keySet())) {
            if (!key.startsWith("MUSICBRAINZ") || !key.endsWith("ID")) continue;
            String value = tags.get(key).isEmpty() ? "" : tags.get(key).getFirst();
            Matcher uuid = UUID.matcher(value);
            if (key.equals("MUSICBRAINZ_DISCID") && value.matches("(?i)^[0-9a-z_.-]{28}$")) {
                tags.set(key, List.of(value.toLowerCase(Locale.ROOT)));
            } else if (uuid.find()) {
                tags.set(key, List.of(uuid.group(1).toLowerCase(Locale.ROOT)));
            } else {
                tags.remove(key);
            }
        }
        return new FileMetadata(tags.build(), metadata.audio(), metadata.cover());
    }

    /** Perl: Slim::Utils::Unicode::bomRE — a byte order mark at the start of a value */
    private static final Pattern BOM = Pattern.compile("^[\uFEFF\uFFFE]");
    private static final Pattern SET = Pattern.compile("(\\d+)(?:/(\\d+))?");
    private static final Pattern UUID = Pattern.compile(
            "(?i)([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})");

    private static Optional<FileMetadata> read(Path file, String contentType, Options options, boolean withCover) {
        try {
            Optional<FileMetadata> metadata = switch (contentType) {
                case "flc" -> FlacFormat.read(file, options, withCover);
                case "mp3" -> Mp3Format.read(file, options, withCover);
                case "wav", "aif" -> WavFormat.read(file, options, withCover);
                case "ogg" -> OggFormat.read(file, false, withCover);
                case "ops" -> OggFormat.read(file, true, withCover);
                case "mp4", "mp4x", "alc", "alcx", "sls" -> Mp4Format.read(file, withCover);
                case "aac" -> AacFormat.read(file, options, withCover);
                case "wma", "wmap", "wmal" -> WmaFormat.read(file, withCover);
                case "wvp", "wvpx" -> WavPackFormat.read(file, withCover);
                case "ape" -> MonkeysAudioFormat.read(file, withCover);
                case "mpc" -> MusepackFormat.read(file, withCover);
                case "dsf" -> DsdFormat.read(file, false, options, withCover);
                case "dff" -> DsdFormat.read(file, true, options, withCover);
                // Perl: no format class for the type (pcm, a digital input) — nothing read
                default -> Optional.<FileMetadata>empty();
            };
            return metadata.map(FileFormats::readTags);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read {}: {}", file, e.toString());
            return Optional.empty();
        }
    }
}
