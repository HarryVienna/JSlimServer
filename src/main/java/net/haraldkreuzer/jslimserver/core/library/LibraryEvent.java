package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;

/**
 * A change of the music library: by a scan (Perl: the hooks of Slim::Utils::Scanner::API — onNewTrackHandler,
 * onChangedTrackHandler, onDeletedTrackHandler, onFinishedHandler; plugins listen to these), or of a saved playlist
 * (the players that have it loaded follow).
 */
public sealed interface LibraryEvent {

    /** A saved playlist was deleted (Perl: playlistsDeleteCommand, also for the playlist a rename replaces) */
    record SavedPlaylistDeleted(long playlistId) implements LibraryEvent {}

    /** A saved playlist was renamed (Perl: playlistsRenameCommand) — the playlist with its new name and URL */
    record SavedPlaylistRenamed(Track playlist) implements LibraryEvent {}

    /** The entries of a saved playlist were deleted or moved: the positions of a play queue made from it are others */
    record SavedPlaylistReordered(long playlistId) implements LibraryEvent {}

    /** A file of the music folders is in the library now (Perl: onNewTrackHandler) */
    record TrackAdded(long trackId, String url) implements LibraryEvent {}

    /** A file was read again (Perl: onChangedTrackHandler) */
    record TrackChanged(long trackId, String url) implements LibraryEvent {}

    /** A file is no longer there, its track is removed (Perl: onDeletedTrackHandler — before the removal) */
    record TrackDeleted(long trackId, String url) implements LibraryEvent {}

    /**
     * A scan is over (Perl: onFinishedHandler): how it ended and the number of changes it made. This is the place to
     * react to a scan; nothing hooks into the scan itself. Listeners run on the scanner's thread after the library is
     * written: long work belongs on a thread of its own.
     */
    record ScanDone(int changes, End end) implements LibraryEvent {

        /** How a scan ended */
        public sealed interface End {}

        /** All it was asked to scan is in the library */
        public record Completed() implements End {}

        /** Stopped by abortscan: the library holds what was scanned up to then */
        public record Aborted() implements End {}

        /** A step failed as a whole (not a single file, those are skipped) */
        public record Failed(String step) implements End {}
    }
}
