package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * Where a saved playlist was left: the "#CURTRACK n" comment in the first line of its M3U file (Perl: Bug 1582,
 * M3U readCurTrackForM3U/writeCurTrackForM3U). Loading the playlist resumes there, and every new song of a player
 * that has it loaded writes its position (Perl: Playlist newSongPlaylist; the player side is SavedPlaylistTracking of
 * core.player). The file itself is read and written by {@link PlaylistFiles}, its only writer.
 * <p>
 * Unlike Perl: Perl subscribes newSongPlaylistCallback only once a saved playlist was loaded since the start; here
 * the position is always kept, also for a playlist the player has saved itself (playlist save).
 */
@Component
public class SavedPlaylistPosition {

    private final LibraryFolders libraryFolders;
    private final ProtocolHandlers protocols;
    private final PlaylistFiles playlistFiles;

    public SavedPlaylistPosition(LibraryFolders libraryFolders, ProtocolHandlers protocols,
                                 PlaylistFiles playlistFiles) {
        this.protocols = protocols;
        this.libraryFolders = libraryFolders;
        this.playlistFiles = playlistFiles;
    }

    /** The position the saved playlist was left at, 0 if it has none */
    public int read(Track playlist) {
        String path = playlist.path();
        return path == null ? 0 : playlistFiles.readCurTrack(Path.of(path));
    }

    /**
     * Perl: newSongPlaylist — the saved playlist is at the index now; not without a playlist folder, not for a remote
     * playlist
     */
    public void write(Track playlist, int index) {
        if (libraryFolders.playlistDir() == null) return;
        String path = playlist.path();
        if (path == null || protocols.isRemoteURL(path)) return;
        playlistFiles.writeCurTrack(Path.of(path), index);
    }
}
