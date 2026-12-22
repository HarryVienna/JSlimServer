package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.library.entity.PlaylistTrack;
import net.haraldkreuzer.jslimserver.core.library.repository.PlaylistTrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What a path or a URL plays: a song, the songs of a playlist file, all songs below a folder, or a stream as it is
 * (Perl: Slim::Utils::Scanner scanPathOrURL, scanDirectory with the musicfolder query, recursive).
 */
@Component
public class PathContents {

    private static final Logger LOGGER = LoggerFactory.getLogger(PathContents.class);

    private final MusicFolders musicFolders;
    private final TrackRepository tracks;
    private final PlaylistTrackRepository playlistTracks;
    private final ProtocolHandlers protocols;
    private final MediaUrls mediaUrls;

    public PathContents(MusicFolders musicFolders, TrackRepository tracks, PlaylistTrackRepository playlistTracks,
                        ProtocolHandlers protocols, MediaUrls mediaUrls) {
        this.musicFolders = musicFolders;
        this.tracks = tracks;
        this.playlistTracks = playlistTracks;
        this.protocols = protocols;
        this.mediaUrls = mediaUrls;
    }

    /**
     * Perl: scanPathOrURL({url => $pathOrUrl}) — the URLs found, in order; empty if nothing is found (Perl: the error
     * PLAYLIST_EMPTY). A remote URL is not scanned now (an onJump handler does it before it plays).
     */
    @Transactional
    public List<String> urls(String pathOrUrl) {
        if (pathOrUrl == null || pathOrUrl.isEmpty()) {
            LOGGER.error("No path or URL was requested!");
            return List.of();
        }
        if (FileUrls.isVolatileURL(pathOrUrl)) {
            // TODO Perl: volatile (tmp://) items — Slim::Player::Protocols::Volatile is not ported
            LOGGER.warn("scanPathOrURL: volatile URLs are not ported ({})", pathOrUrl);
            return List.of();
        }
        if (protocols.isRemoteURL(pathOrUrl)) return List.of(pathOrUrl);

        // TODO Perl: Bug 9097, don't try to scan non-remote protocol handlers like randomplay:// — none are ported
        String path = FileUrls.isFileURL(pathOrUrl) ? FileUrls.pathFromFileURL(pathOrUrl).toString() : pathOrUrl;
        LOGGER.info("Finding valid files in: {}", path);
        return directory(path);
    }

    /**
     * Perl: scanDirectory($args, 'return') — a song, a playlist, or all songs and playlists below a folder
     */
    private List<String> directory(String path) {
        List<String> found = new ArrayList<>();
        String type = mediaUrls.typeFromPath(path);
        String url = FileUrls.fileURLFromPath(Path.of(path));
        if (ContentTypes.isSong(type) != null) {
            found.add(url);
        } else if (ContentTypes.isPlaylist(type) != null) {
            // Unlike Perl: Perl parses the playlist file again (Local::scanPlaylistFileHandle); Java uses the tracks
            // the scanner stored for it (playlist_track)
            found.addAll(playlistTracks(url));
        } else {
            // Perl: the musicfolder query — url, type list|audio, recursive
            for (MusicFolders.Entry entry : musicFolders.page(
                    new MusicFolders.Query(null, path, "list|audio", true, false), ListPage.Range.ALL).items()) {
                // Perl: a playlist below a folder adds nothing — its object is the scanned folder (content type dir),
                // parseList finds no parser (LMS 8.3.0 plays no CUE tracks from a folder)
                if (entry.kind() == MusicFolders.Kind.TRACK || entry.kind() == MusicFolders.Kind.MEDIA) {
                    found.add(entry.url());
                }
            }
        }
        return found;
    }

    /** The track URLs of a scanned playlist file (a cue sheet …) in playlist order */
    private List<String> playlistTracks(String playlistUrl) {
        return tracks.findByUrl(playlistUrl).map(playlist -> playlistTracks.findByPlaylistOrderByPosition(playlist)
                .stream().map(PlaylistTrack::getTrack).toList()).orElseGet(() -> {
                    // TODO Perl: playlists that are not in the database are parsed by scanPlaylistFileHandle
                    LOGGER.warn("scanDirectory: playlist not scanned: {}", playlistUrl);
                    return List.of();
                });
    }
}
