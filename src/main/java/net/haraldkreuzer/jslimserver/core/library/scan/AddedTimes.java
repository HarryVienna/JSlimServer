package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackAdded;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackAddedRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * When the tracks came into the library: decided once per URL and kept from then on, also when the library is built
 * anew (Perl: Slim::Schema _newTrack, tracks_persistent). The time of the track is a copy of it.
 */
@Component
class AddedTimes {

    private static final Logger LOGGER = LoggerFactory.getLogger(AddedTimes.class);

    private final TrackAddedRepository known;

    AddedTimes(TrackAddedRepository known) {
        this.known = known;
    }

    /**
     * The time the track was added; one not seen before is added now. When the library is built its files were not
     * added just now: they are as old as they look (as in the LMS 9.0.1, #1259). Part of the transaction that stores
     * the track.
     *
     * @param track with its URL and the modification time of its file
     * @param file  the file it is in
     */
    long of(Track track, Path file, ScanRun run) {
        return known.findById(track.getUrl())
                .orElseGet(() -> known.save(new TrackAdded(track.getUrl(), firstTime(track, file, run))))
                .getAddedTime();
    }

    private static long firstTime(Track track, Path file, ScanRun run) {
        if (run.buildsLibrary()) return age(file, track.getTimestamp());
        // in the library since before its time was kept
        if (track.getAddedTime() != null) return track.getAddedTime();
        return System.currentTimeMillis() / 1000;
    }

    /**
     * The older of the times the file was modified and created. Unlike the LMS, which takes the modification: editing
     * the tags changes that one, copying the file the other. Not every file system knows the creation.
     */
    private static long age(Path file, long modified) {
        try {
            long created = Files.readAttributes(file, BasicFileAttributes.class).creationTime().toMillis() / 1000;
            return created > 0 ? Math.min(created, modified) : modified;
        } catch (IOException e) {
            LOGGER.debug("No creation time of {}: {}", file, e.toString());
            return modified;
        }
    }
}
