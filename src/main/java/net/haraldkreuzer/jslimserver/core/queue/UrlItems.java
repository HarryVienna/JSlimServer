package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.DbUrls.DbItem;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.PathContents;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a URL plays (Perl: playlist play $url — the alarm's playlist, a preset): what a db: URL names, the entries of a
 * saved playlist, a library track, else the URL as a stream. And what an item of playlist play/add/insert … stands
 * for, and one to remove: a song, the songs of a playlist file, all songs below a folder, a stream.
 */
@Component
public class UrlItems {

    private static final Logger LOGGER = LoggerFactory.getLogger(UrlItems.class);

    /**
     * An item of playlist play/add/insert …
     *
     * @param path    the item as corrected (Perl: playlistXitemCommand_done puts it back into the request)
     * @param entries what it stands for, in order
     */
    public record Item(String path, List<QueueItem> entries) {
        public Item {
            entries = List.copyOf(entries);
        }
    }

    private final LibraryCatalog catalog;
    private final TrackService trackService;
    private final PlaylistService playlists;
    private final DbUrls dbUrls;
    private final LibraryTracks libraryTracks;
    private final PathContents pathContents;
    private final LibraryFolders folders;
    private final RemoteTracks remoteTracks;
    private final SettingsStore settings;
    private final ProtocolHandlers protocols;

    public UrlItems(LibraryCatalog catalog, TrackService trackService, PlaylistService playlists, DbUrls dbUrls,
                    LibraryTracks libraryTracks, PathContents pathContents, LibraryFolders folders,
                    RemoteTracks remoteTracks, SettingsStore settings, ProtocolHandlers protocols) {
        this.catalog = catalog;
        this.trackService = trackService;
        this.protocols = protocols;
        this.playlists = playlists;
        this.dbUrls = dbUrls;
        this.libraryTracks = libraryTracks;
        this.pathContents = pathContents;
        this.folders = folders;
        this.remoteTracks = remoteTracks;
        this.settings = settings;
    }

    /** The entries of the URL; a stream gets the title, if there is one (Perl: Slim::Music::Info::setTitle) */
    public List<QueueItem> of(String url, String title) {
        return of(url, title, null);
    }

    /**
     * The entries of the URL; a stream gets the title and the image of where it was chosen, if there are (Perl:
     * Slim::Music::Info::setRemoteMetadata with title and cover)
     *
     * @param image an external URL or a path of the server's files, null: none
     */
    public List<QueueItem> of(String url, String title, String image) {
        if (DbUrls.isDbUrl(url)) return ofDbUrl(url);
        Track track = catalog.trackByUrl(url).orElse(null);
        if (track == null) return List.of(new RemoteEntry(url, title, image, 0));
        if (!PlaylistService.isPlaylist(track)) return List.of(libraryTrack(track));
        return ofPlaylist(track);
    }

    /**
     * Perl: playlistXitemCommand from setTitle on — what an item given by URL or path stands for (Perl:
     * Slim::Utils::Scanner->scanPathOrURL). The title names a stream (Perl: Slim::Music::Info::setTitle). The path is
     * corrected: whitespace stripped, a name of the playlist folder completed to its .m3u/.pls file, a remote URL that
     * was escaped again unescaped (a URL in its query stays escaped), a file URL turned into its path. A track of a cue sheet (#start-end) plays as itself
     * — the scanner would find the whole file behind it — except when it is inserted: Perl scans the path then.
     * A db: URL is no path: it stands for nothing here (what it names, {@link #ofDbUrl}).
     *
     * @param insert playlist insert|insertlist
     */
    public Item ofItem(String url, String title, boolean insert) {
        url = url.strip();
        // the entries are made from the RemoteTracks of the URLs found
        if (title != null && protocols.isRemoteURL(url)) remoteTracks.updateOrCreate(url).describe(title, null);
        if (DbUrls.isDbUrl(url)) return new Item(url, List.of());

        String path = url;
        if (!protocols.isRemoteURL(path) && !Files.exists(pathOf(path)) && !isPlaylistURL(path)) {
            path = playlistFile(url).orElse(path);
        }
        if (protocols.isRemoteURL(path) && path.split("\\?", 2)[0].contains("%3A%2F%2F")) {
            path = FileUrls.unescape(path);
        }

        String fixedPath = folders.fixPath(path, null);
        boolean referenced = false;
        if (!protocols.isRemoteURL(fixedPath) && FileUrls.isFileURL(fixedPath)) {
            path = FileUrls.pathFromFileURL(fixedPath).toString();
            // referenced tracks come with a #start-end postfix in the url
            referenced = fixedPath.matches(".*#\\d+.*\\d+$") && !path.matches(".*#\\d+.*\\d+$");
        }
        LOGGER.info("path: {}", path);

        List<String> found = referenced && !insert ? List.of(url) : pathContents.urls(path);
        List<QueueItem> entries = new ArrayList<>();
        for (String entry : found) {
            Optional<QueueItem> item = entry(trackService.findOrCreateTrack(entry));
            if (item.isEmpty()) LOGGER.warn("playlist: no track for {}", entry);
            item.ifPresent(entries::add);
        }
        return new Item(path, entries);
    }

    /** Perl: catfile(getPlaylistDir(), basename($url) . ".m3u"), else ".pls" — if there is such a file */
    private Optional<String> playlistFile(String url) {
        Optional<Path> dir = settings.get(LibrarySettings.AREA).library().playlistFolder();
        if (dir.isEmpty()) return Optional.empty();
        // Perl: basename($url) — not Path.of, which fails on a URL that is no path (a ':' on Windows)
        String base = url.substring(Math.max(url.lastIndexOf('/'), url.lastIndexOf('\\')) + 1);
        for (String extension : List.of(".m3u", ".pls")) {
            Path file = dir.get().resolve(base + extension);
            if (Files.exists(file)) return Optional.of(file.toString());
        }
        return Optional.empty();
    }

    /**
     * Perl: Slim::Music::Info::isPlaylistURL($url) — every URL of a valid non-file handler
     * TODO Perl: the protocol handler's isPlaylistURL is not ported
     */
    private boolean isPlaylistURL(String url) {
        return protocols.isURL(url) && !FileUrls.isFileURL(url);
    }

    /** A path for -e: file URLs are converted, anything else is used as it is */
    private static Path pathOf(String path) {
        try {
            return FileUrls.isFileURL(path) ? FileUrls.pathFromFileURL(path) : Path.of(path);
        } catch (InvalidPathException e) {
            return Path.of("");
        }
    }

    /**
     * Perl: playlistDeleteitemCommand — what an item to remove from the play queue stands for: the songs below a folder
     * (Perl: scanPathOrURL of the folder), else what its URL plays ({@link #of}: a song or stream, the entries of a
     * saved playlist).
     * Unlike Perl: a path is taken as the file URL of the path, so the path of a song removes it; Perl
     * compares the path with the URLs of the queue and removes nothing.
     * TODO Perl: a playlist file that is not in the library (parseList of the file)
     *
     * @param item a URL or a path
     */
    public List<QueueItem> toRemove(String item) {
        String url = item;
        try {
            if (!protocols.isURL(item)) url = FileUrls.fileURLFromPath(Path.of(item));
            Path path = FileUrls.isFileURL(url) ? FileUrls.pathFromFileURL(url) : null;
            if (path != null && Files.isDirectory(path)) {
                List<QueueItem> items = new ArrayList<>();
                for (String song : pathContents.urls(url)) {
                    items.add(catalog.trackByUrl(song).map(UrlItems::libraryTrack).orElseGet(() -> RemoteEntry.of(song)));
                }
                return items;
            }
        } catch (InvalidPathException e) {
            // not a path: the item as it is
        }
        return of(url, null);
    }

    /**
     * Perl: _playlistXtracksCommand_parseDbItem — the entries of what a db: URL names, in the order they play; empty
     * if it names nothing in the library
     */
    public List<QueueItem> ofDbUrl(String url) {
        return dbUrls.resolve(url).map(this::entries).orElse(List.of());
    }

    private List<QueueItem> entries(DbItem item) {
        return switch (item) {
            case DbItem.Tracks t -> libraryTracks.of(t.selection()).stream().map(UrlItems::libraryTrack).toList();
            case DbItem.SavedPlaylist p -> ofPlaylist(p.playlist());
            case DbItem.Song s -> belongs(s.track(), s.within()) ? List.of(libraryTrack(s.track())) : List.of();
        };
    }

    /** Perl: the track.id term with the others — the track only if it is in their choice */
    private boolean belongs(Track track, LibrarySelection within) {
        return within.equals(LibrarySelection.ALL) || !libraryTracks.of(within.withTrack(track.getId())).isEmpty();
    }

    /** The entries of a saved playlist, in its order: library tracks and streams */
    public List<QueueItem> ofPlaylist(Track playlist) {
        List<QueueItem> items = new ArrayList<>();
        for (LibraryItem entry : playlists.tracks(playlist)) entry(entry).ifPresent(items::add);
        return items;
    }

    /**
     * The queue entry of a library object (Perl: the objects of $client->playlist — Slim::Schema::Track or
     * Slim::Schema::RemoteTrack); empty for a folder or none
     */
    public static Optional<QueueItem> entry(LibraryItem libraryObject) {
        return switch (libraryObject) {
            case Track t -> Optional.of(libraryTrack(t));
            case RemoteTrack rt -> Optional.of(RemoteEntry.of(rt));
            case null, default -> Optional.empty();
        };
    }

    private static QueueItem libraryTrack(Track track) {
        return new LibraryTrack(track.getId(), track.getUrl());
    }
}
