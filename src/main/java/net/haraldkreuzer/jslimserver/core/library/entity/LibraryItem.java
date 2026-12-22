package net.haraldkreuzer.jslimserver.core.library.entity;

/**
 * What a URL of the library is (Perl: the objects of Slim::Schema->objectForUrl — Slim::Schema::Track, also for a
 * folder ('dir'), or Slim::Schema::RemoteTrack): a track ({@link TrackItem}) or a folder ({@link Folder}). A folder
 * that is not scanned, or any folder while a scan runs, is a volatile tmp:// RemoteTrack.
 */
public interface LibraryItem {

    /** Perl: $obj->id — negative for a RemoteTrack; null for a track not saved yet */
    Long id();

    /** Perl: $obj->url */
    String url();

    /** Perl: $obj->title */
    String title();

    /** Perl: $obj->path — the file path of a local URL, else the URL */
    String path();

    /** Perl: $obj->content_type — 'dir' for a folder */
    String contentType();
}
