package net.haraldkreuzer.jslimserver.core.library;

/** What a scan does (Perl: the keys of Slim::Music::Import getScanTypes and their commands) */
public enum ScanType {
    /** Perl 1rescan: look for new and changed files — rescan */
    CHANGES("SETUP_STANDARDRESCAN"),
    /** Perl 2wipedb: clear the library and scan everything — wipecache */
    EVERYTHING("SETUP_WIPEDB"),
    /** Perl 3playlist: only the playlists — rescan playlists */
    PLAYLISTS("SETUP_PLAYLISTRESCAN");

    private final String name;

    ScanType(String name) {
        this.name = name;
    }

    /** The string of its name (Perl: $scanTypes{…}{name}) */
    public String nameToken() {
        return name;
    }

    /** The scan it asks for */
    public ScanRequest request() {
        return switch (this) {
            case CHANGES -> ScanRequest.Changes.all();
            case EVERYTHING -> new ScanRequest.Everything();
            case PLAYLISTS -> new ScanRequest.Playlists();
        };
    }
}
