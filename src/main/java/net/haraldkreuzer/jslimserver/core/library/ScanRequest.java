package net.haraldkreuzer.jslimserver.core.library;

import java.nio.file.Path;
import java.util.Optional;

/**
 * What to scan (Perl: rescanCommand with its modes and singledir, wipecacheCommand). Equal requests are one: a request
 * that waits in the queue is not queued twice.
 */
public sealed interface ScanRequest {

    /**
     * Perl: rescan (mode 'full', the default) — the files that are new, changed or gone; all music folders and the
     * playlist folder, or one folder within them
     */
    record Changes(Optional<Path> folder) implements ScanRequest {

        public static Changes all() {
            return new Changes(Optional.empty());
        }
    }

    /** Perl: wipecache — the library emptied and built anew */
    record Everything() implements ScanRequest {}

    /** Perl: rescan playlists — the playlist folder only */
    record Playlists() implements ScanRequest {}
}
