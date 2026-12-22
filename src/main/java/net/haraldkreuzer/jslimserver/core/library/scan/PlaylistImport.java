package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.library.FolderFiles;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.PlaylistFiles;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The playlist files of the playlist folder (Perl: Slim::Music::PlaylistFolderScan, Slim::Utils::Scanner::Local rescan
 * with types 'list': deleted, changed, new; scanPlaylistFileHandle). A playlist is a track row of content type ssp
 * with its entries in playlist_track.
 * <p>
 * Unlike Perl, which writes the files found on disk into scanned_files and compares them with SQL (temporary tables
 * diskonly/changed), the found files are compared with the track rows in memory, with the same conditions. Perl
 * registers the folder scan as an importer (Slim::Music::Import, weight 10); here LibraryScanner calls it after the
 * music folders and for "rescan playlists", one file after the other with the same error boundary as the music files.
 * <p>
 * TODO Perl: cue sheets in the playlist folder ("Read cue sheets from anywhere"); a single file passed in; the DST
 * fix of bug 18078; shortcuts to other folders.
 */
@Component
public class PlaylistImport {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaylistImport.class);

    private final TrackRepository tracks;
    private final TrackService trackService;
    private final PlaylistService playlistService;
    private final PlaylistFiles playlistFiles;
    private final FolderFiles folderFiles;
    private final LibraryFolders libraryFolders;
    private final ProtocolHandlers protocols;
    private final SortText sortText;
    private final MediaUrls mediaUrls;

    public PlaylistImport(TrackRepository tracks, TrackService trackService, PlaylistService playlistService,
                          PlaylistFiles playlistFiles, FolderFiles folderFiles, LibraryFolders libraryFolders,
                          ProtocolHandlers protocols, SortText sortText, MediaUrls mediaUrls) {
        this.sortText = sortText;
        this.mediaUrls = mediaUrls;
        this.tracks = tracks;
        this.trackService = trackService;
        this.playlistService = playlistService;
        this.playlistFiles = playlistFiles;
        this.folderFiles = folderFiles;
        this.libraryFolders = libraryFolders;
        this.protocols = protocols;
    }

    /** A file found on disk (Perl: a scanned_files row) */
    private record Found(long timestamp, long filesize) {
    }

    /** What happened to one playlist file since the last scan */
    public sealed interface Change {
        String url();
    }

    /** It is gone (Perl: Local deleted) */
    public record Deleted(String url) implements Change {}

    /** Its time or size changed (Perl: Local changed — deleted, then read anew) */
    public record Changed(String url) implements Change {}

    /** It is new (Perl: Local new) */
    public record Added(String url) implements Change {}

    /**
     * Perl: PlaylistFolderScan startScan($dir) — what changed in the playlist folder: the files that are gone, those
     * that changed, the new ones, in this order. Nothing is written; each change is applied on its own (apply).
     */
    @Transactional(readOnly = true)
    public List<Change> changes(String dir) {
        if (dir == null || !Files.isDirectory(Path.of(dir))) {
            LOGGER.info("Skipping playlist folder scan - playlistdir is undefined.");
            return List.of();
        }
        LOGGER.info("Starting playlist folder scan");
        // Strip trailing slashes
        String folder = dir.replaceAll("[/\\\\]$", "");
        if (folder.isEmpty()) return List.of();

        Map<String, Found> onDisk = find(folder);
        String basedir = FileUrls.fileURLFromPath(Path.of(folder));

        // 1. Files that no longer exist on disk, 3. files that have changed mtime or size (Perl: $ctFilter = 'ssp')
        List<String> inDbOnly = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        for (Track t : tracks.findByUrlStartingWith(basedir)) {
            if (!"ssp".equals(t.getContent_type())) continue;
            Found f = onDisk.get(t.getUrl());
            if (f == null || f.filesize() == 0) {
                inDbOnly.add(t.getUrl());
            } else if (t.getTimestamp() != null && f.timestamp() != t.getTimestamp()
                    || t.getFilesize() != null && f.filesize() != t.getFilesize()) {
                // Perl: scanned_files.timestamp != tracks.timestamp OR … — NULL columns compare as not changed
                changed.add(t.getUrl());
            }
        }
        // 2. Files that are new and not in the database
        List<String> onDiskOnly = new ArrayList<>();
        onDisk.forEach((url, f) -> {
            if (f.filesize() != 0 && tracks.findByUrl(url).isEmpty()) onDiskOnly.add(url);
        });

        LOGGER.info("Playlist folder {}: {} deleted, {} changed, {} new", folder, inDbOnly.size(), changed.size(),
                onDiskOnly.size());
        List<Change> changes = new ArrayList<>();
        inDbOnly.forEach(url -> changes.add(new Deleted(url)));
        changed.forEach(url -> changes.add(new Changed(url)));
        onDiskOnly.forEach(url -> changes.add(new Added(url)));
        return changes;
    }

    /**
     * One playlist file into the library, in a transaction of its own: a failure rolls back only this file, which the
     * next scan finds again (its row is as before, or there is none)
     */
    @Transactional
    public void apply(Change change) {
        switch (change) {
            case Deleted d -> deleted(d.url());
            case Changed c -> {
                // Perl: changed — for a changed playlist, just delete it and then re-scan it
                LOGGER.info("Handling changed playlist {}", c.url());
                deleted(c.url());
                added(c.url());
            }
            case Added a -> added(a.url());
        }
    }

    /**
     * Perl: Local find — the files below the folder that match the types 'list', with mtime and size
     */
    private Map<String, Found> find(String folder) {
        Map<String, Found> found = new LinkedHashMap<>();
        for (String file : folderFiles.matching(folder, ContentTypes.validTypeExtensions("list"))) {
            try {
                BasicFileAttributes a = Files.readAttributes(Path.of(file), BasicFileAttributes.class);
                found.put(FileUrls.fileURLFromPath(Path.of(file)),
                        new Found(a.lastModifiedTime().toMillis() / 1000, a.size()));
            } catch (IOException e) {
                LOGGER.warn("{}: {}", file, e.getMessage());
            }
        }
        return found;
    }

    /** Perl: Local deleted — a playlist with its entries; Bug 17452, anything else by just deleting the record */
    private void deleted(String url) {
        tracks.findByUrl(url).ifPresent(playlist -> {
            if (ContentTypes.isList(playlist.getContent_type()) != null) {
                LOGGER.warn("Handling deleted playlist {}", url);
                playlistService.setTracks(playlist, List.of());
            } else {
                LOGGER.warn("Handling deleted file {}", url);
            }
            trackService.delete(playlist);
        });
    }

    /** Perl: Local new — only playlist files in the playlist folder are read */
    private void added(String url) {
        if (mediaUrls.isCUE(url)) {
            LOGGER.info("Skipping cue sheet in the playlist folder (not ported): {}", url);
            return;
        }
        if (ContentTypes.isPlaylist(mediaUrls.typeFromPath(url)) == null || !libraryFolders.inPlaylistFolder(url)) return;
        LOGGER.info("Handling new playlist {}", url);
        // a playlist file of the playlist folder is a track of the library, never a RemoteTrack
        if (!(trackService.findOrCreateEntry(url) instanceof Track playlist)) {
            LOGGER.error("ERROR SCANNING playlist {}", url);
            return;
        }
        byte[] content;
        try {
            content = Files.readAllBytes(FileUrls.pathFromFileURL(url));
        } catch (IOException e) {
            return;
        }
        read(playlist, content);
    }

    /** Perl: Local scanPlaylistFileHandle — the entries of the playlist, its title and type */
    private void read(Track playlist, byte[] content) {
        String url = playlist.getUrl();
        // relative entries of a playlist file are relative to its folder
        // Perl: Scanner::Local scanPlaylistFileHandle
        String parentDir = FileUrls.isFileURL(url)
                ? FileUrls.fileURLFromPath(Path.of(playlist.path()).getParent()) : null;
        List<LibraryItem> entries = playlistFiles.read(url, content, parentDir, playlist.getContent_type());
        if (!entries.isEmpty()) playlistService.setTracks(playlist, entries);

        // Create a playlist container
        if (playlist.getTitle() == null || playlist.getTitle().isEmpty()) {
            // Perl: unescape(basename($url))
            String title = FileUrls.unescape(url.substring(url.lastIndexOf('/') + 1)).replaceAll("\\.\\w{3}$", "");
            playlist.setTitle(title);
            playlist.setTitlesort(sortText.ignoreCaseArticles(title));
            playlist.setTitlesearch(SortText.ignoreCase(title, true));
        }
        // With the special url if the playlist is in the designated playlist folder: shown under Browse Playlists
        if (FileUrls.isFileURL(url) && libraryFolders.inPlaylistFolder(url)) playlist.setContent_type("ssp");
        tracks.save(playlist);

        // Copy playlist title to all items if they are remote URLs and do not already have a title
        for (LibraryItem entry : entries) {
            if (entry instanceof RemoteTrack rt) {
                String title = rt.getTitle();
                if (title == null || title.isEmpty() || protocols.isURL(title)) rt.setTitle(playlist.getTitle());
            }
        }
        LOGGER.debug("Found {} items in playlist", entries.size());
    }
}
