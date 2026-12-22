package net.haraldkreuzer.jslimserver.core.library.scan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The cover image of each folder (Perl: Slim::Music::Artwork findStandaloneArtwork and its %findArtCache). One per scan,
 * used on its thread only: a folder is looked at once.
 */
final class FolderImages {

    private static final Logger LOGGER = LoggerFactory.getLogger(FolderImages.class);

    /** Perl: my @files = qw(cover folder album thumb) */
    private static final Pattern PREFERRED = Pattern.compile("^(?:cover|folder|album|thumb)\\.", Pattern.CASE_INSENSITIVE);
    /** Perl: my $types = qr/\.(?:jpe?g|png|gif)$/i */
    private static final Pattern IMAGE_TYPES = Pattern.compile("\\.(?:jpe?g|png|gif)$", Pattern.CASE_INSENSITIVE);

    /**
     * A folder as it was found
     *
     * @param readable it could be looked into; if not (a drive that is not there), nothing is known of its image
     * @param image    its cover image
     */
    record Folder(boolean readable, Optional<Cover> image) {
    }

    private final Map<Path, Folder> folders = new HashMap<>();

    Folder of(Path folder) {
        return folders.computeIfAbsent(folder, FolderImages::look);
    }

    /** The images in folder order: the first one named cover, folder, album or thumb, else the first image */
    private static Folder look(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            List<Path> images = files.filter(p -> IMAGE_TYPES.matcher(p.getFileName().toString()).find())
                    .filter(Files::isRegularFile).toList();
            Optional<Path> image = images.stream().filter(p -> PREFERRED.matcher(p.getFileName().toString()).find())
                    .findFirst().or(() -> images.stream().findFirst());
            if (image.isEmpty()) return new Folder(true, Optional.empty());
            BasicFileAttributes attrs = Files.readAttributes(image.get(), BasicFileAttributes.class);
            return new Folder(true, Optional.of(new Cover(image.get().toString(),
                    attrs.lastModifiedTime().toMillis() / 1000, attrs.size())));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not look for a cover in {}: {}", folder, e.toString());
            return new Folder(false, Optional.empty());
        }
    }
}
