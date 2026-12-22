package net.haraldkreuzer.jslimserver.core.library.entity;

/**
 * A track: one of the library ({@link Track}) or one that is only in memory
 * ({@link net.haraldkreuzer.jslimserver.core.library.RemoteTrack}: a stream, a volatile tmp:// file). What plays or
 * goes into a playlist; a folder does not.
 */
public interface TrackItem extends LibraryItem {

    /** Perl: $track->secs — null if not known */
    Double secs();

    /** Perl: $track->coverid */
    String coverid();

    /** Perl: $track->duration — "m:ss", the empty string without secs */
    String duration();
}
