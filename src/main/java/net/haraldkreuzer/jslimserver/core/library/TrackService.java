package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;

import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.library.entity.Folder;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.FolderRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Track parts of Perl's Slim::Schema (objectForUrl, find, updateOrCreate, _newTrack) and
 * Slim::Utils::Misc::findAndScanDirectoryTree, which needs the database.
 * <p>
 * Folders have a table of their own (Folder, made when they are browsed); Perl keeps them as tracks with content_type
 * 'dir'. findItem gives a Folder for the URL of a local directory, findTrack only tracks.
 */
@Service
public class TrackService {

    private static final Logger log = LoggerFactory.getLogger(TrackService.class);

    private final TrackRepository trackRepository;
    private final FolderRepository folderRepository;
    private final FolderFiles folderFiles;
    private final ProtocolHandlers protocols;
    private final RemoteTracks remoteTracks;
    private final SortText sortText;
    private final MediaUrls mediaUrls;

    public TrackService(TrackRepository trackRepository, FolderRepository folderRepository, FolderFiles folderFiles,
                        ProtocolHandlers protocols, RemoteTracks remoteTracks, SortText sortText, MediaUrls mediaUrls) {
        this.protocols = protocols;
        this.sortText = sortText;
        this.mediaUrls = mediaUrls;
        this.remoteTracks = remoteTracks;
        this.trackRepository = trackRepository;
        this.folderRepository = folderRepository;
        this.folderFiles = folderFiles;
    }

    /** Perl: the result of findAndScanDirectoryTree — ($topLevelObj, $items, $count) */
    public record DirectoryTree(LibraryItem topLevelObj, List<String> items, int count) {}

    /**
     * What a URL becomes when it is not in the library yet (Perl: the arguments create and playlist of objectForUrl;
     * readTags has no counterpart, a new track always gets the few tags {@link #newTrack} reads, as Perl's default)
     */
    private enum Create {
        /** Perl: create => 0 — nothing */
        NOTHING,
        /** Perl: create => 1 — a track, YEAR 0 */
        TRACK,
        /** Perl: create => 1, playlist => isPlaylist — a playlist file as a playlist, without a year */
        BY_TYPE
    }

    /**
     * Perl: Slim::Schema->objectForUrl({url}) — the Track, RemoteTrack or Folder of a URL in the library; null if none
     */
    @Transactional
    public LibraryItem findItem(String url) {
        return item(url, Create.NOTHING);
    }

    /** Perl: Slim::Schema->objectForUrl({url, create => 1, readTags => 1}) — made if it is not in the library */
    @Transactional
    public LibraryItem findOrCreateItem(String url) {
        return item(url, Create.TRACK);
    }

    /**
     * Perl: Slim::Schema->objectForUrl({url, create => 1, readTags => 1, playlist => isPlaylist}) — an entry of a
     * folder or of a playlist, made if it is not in the library; a playlist file is made as a playlist
     */
    @Transactional
    public LibraryItem findOrCreateEntry(String url) {
        return item(url, Create.BY_TYPE);
    }

    /** Perl: Slim::Schema->objectForUrl({url}) for what plays — the Track or RemoteTrack; null if none or a folder */
    @Transactional
    public TrackItem findTrack(String url) {
        return track(url, Create.NOTHING);
    }

    /**
     * Perl: Slim::Schema->objectForUrl({url, create => 1, readTags => 1}) for what plays — the Track or RemoteTrack,
     * made if it is not in the library; null for the URL of a local folder
     */
    @Transactional
    public TrackItem findOrCreateTrack(String url) {
        return track(url, Create.TRACK);
    }

    private LibraryItem item(String url, Create create) {
        if (url == null || url.isEmpty()) {
            log.warn("Null track request! Returning undef.");
            return null;
        }
        if (isLocalFolder(url)) return folderForUrl(url, create != Create.NOTHING);
        return track(url, create);
    }

    private TrackItem track(String url, Create create) {
        if (url == null || url.isEmpty()) {
            log.warn("Null track request! Returning undef.");
            return null;
        }

        // Perl: URI->new($url)->canonical for file/http URLs — the file URLs here are canonical already

        // Short-circuit for remote tracks
        // TODO Perl: remote playlists are Slim::Schema::RemotePlaylist objects
        if (protocols.isRemoteURL(url)) {
            RemoteTrack remote = remoteTracks.fetch(url);
            return remote == null && create != Create.NOTHING ? remoteTracks.updateOrCreate(url) : remote;
        }
        if (isLocalFolder(url)) return null;

        // Pull the track object for the DB
        // Perl: playlists come from the Playlist result source, the same tracks table
        Track track = trackRepository.findByUrl(url).orElse(null);

        // TODO Perl: _checkValidity (file still on disk, mtime) is not ported

        if (track != null || create == Create.NOTHING) return track;
        return newTrack(url, create == Create.BY_TYPE && ContentTypes.isPlaylist(mediaUrls.typeFromPath(url)) != null);
    }

    /** Perl: _retrieveTrack and _newTrack for a directory — the folder, made with create */
    private Folder folderForUrl(String url, boolean create) {
        Folder folder = folderRepository.findByUrl(url).orElse(null);
        return folder == null && create ? newFolder(url) : folder;
    }

    /** A local URL of a directory (Perl: the content type 'dir' of _retrieveTrack and _newTrack) */
    private boolean isLocalFolder(String url) {
        return !protocols.isRemoteURL(url) && ContentTypes.isDir(mediaUrls.typeFromPath(url));
    }

    /**
     * Perl: Slim::Schema->_newTrack — only the simple case of a track without audio (Windows shortcuts, playlist
     * files): Slim::Formats->readTags gives TITLE (plainTitle), FILESIZE, TIMESTAMP and CONTENT_TYPE.
     * TODO Perl: audio files that are not in the database yet (scanned by readTags) are not ported
     */
    private Track newTrack(String url, boolean playlist) {
        String type = mediaUrls.typeFromPath(url);

        if (ContentTypes.isSong(type) != null) {
            log.warn("objectForUrl: creating audio tracks outside the scanner is not ported: {}", url);
            return null;
        }

        Path path = FileUrls.pathFromFileURL(url);
        if (!Files.exists(path)) {
            // Perl: readTags returned nothing, meaning the file is probably bad/missing
            log.info("objectForUrl: file missing {}", url);
            return null;
        }

        Track track = new Track();
        track.setUrl(url);
        String title = mediaUrls.plainTitle(url, type);
        track.setTitle(title);
        track.setTitlesort(sortText.ignoreCaseArticles(title));
        track.setTitlesearch(SortText.ignoreCase(title, true));
        track.setContent_type(type);
        try {
            // Perl: ($tags->{'FILESIZE'}, $tags->{'TIMESTAMP'}) = (stat(_))[7,9]
            track.setFilesize(Files.isDirectory(path) ? 0L : Files.size(path));
            track.setTimestamp(Files.getLastModifiedTime(path).toMillis() / 1000);
        } catch (IOException e) {
            log.warn("objectForUrl: stat failed for {}: {}", path, e.getMessage());
        }
        // Perl: _preCheckAttributes — YEAR defaults to 0; Playlists don't have years.
        if (!playlist) track.setYear(0);
        track.setRemote(false);
        long now = System.currentTimeMillis() / 1000;
        track.setAddedTime(now);
        track.setUpdatedTime(now);

        return trackRepository.save(track);
    }

    /** Perl: _newTrack for a directory — the folder with its name (plainTitle) and modification time */
    private Folder newFolder(String url) {
        Folder folder = new Folder();
        folder.setUrl(url);
        folder.setTitle(mediaUrls.plainTitle(url, Folder.CONTENT_TYPE));
        try {
            folder.setTimestamp(Files.getLastModifiedTime(FileUrls.pathFromFileURL(url)).toMillis() / 1000);
        } catch (IOException e) {
            log.warn("objectForUrl: stat failed for {}: {}", url, e.getMessage());
        }
        return folderRepository.save(folder);
    }

    /**
     * Perl: Slim::Schema->updateOrCreate({ url => $url, playlist => 1, attributes => { TITLE => $title,
     * CT => $ct } }) for a local playlist file (saved playlists): updates the existing row or creates one.
     */
    @Transactional
    public Track updateOrCreatePlaylist(String url, String title, String ct) {
        Track track = trackRepository.findByUrl(url).orElse(null);
        long now = System.currentTimeMillis() / 1000;

        if (track != null) {
            // Perl: _preCheckAttributes — TITLESEARCH, TITLESORT, REMOTE, YEAR ||= 0; then updated_time
            if (title != null && !title.isEmpty()) {
                track.setTitle(title);
                track.setTitlesearch(SortText.ignoreCase(title, true));
                track.setTitlesort(sortText.ignoreCaseArticles(title));
            }
            track.setContent_type(ct);
            track.setRemote(protocols.isRemoteURL(url));
            track.setYear(0);
            track.setUpdatedTime(now);
            return trackRepository.save(track);
        }

        // Perl: _newTrack without readTags (updateOrCreateBase passes readTags => 0)
        track = new Track();
        track.setUrl(url);
        if (title != null && !title.isEmpty()) {
            track.setTitle(title);
            track.setTitlesearch(SortText.ignoreCase(title, true));
            track.setTitlesort(sortText.ignoreCaseArticles(title));
        }
        track.setContent_type(ct);
        track.setRemote(protocols.isRemoteURL(url));
        // Perl: Playlists don't have years.
        track.setAddedTime(now);
        track.setUpdatedTime(now);
        return trackRepository.save(track);
    }

    /**
     * Perl: Slim::Schema->updateOrCreate({ url => $url, readTags => 1, commit => 1 }) for a track of a
     * playlist (playlists edit add).
     * TODO Perl: an existing audio track re-reads its tags (Slim::Formats->readTags) — Java only updates updated_time
     */
    @Transactional
    public LibraryItem updateOrCreate(String url) {
        LibraryItem item = findItem(url);
        if (item instanceof Track t) {
            t.setUpdatedTime(System.currentTimeMillis() / 1000);
            return trackRepository.save(t);
        }
        if (item != null) {
            return item;
        }
        return findOrCreateItem(url);
    }

    /**
     * Perl: $track->title($title); $track->titlesort(ignoreCaseArticles($title));
     * $track->titlesearch(ignoreCase($title, 1)); $track->update — playlists edit add with title: a track of the
     * library is saved, a RemoteTrack keeps it in memory, a folder keeps its name
     */
    @Transactional
    public void setTitle(LibraryItem item, String title) {
        switch (item) {
            case Track t -> {
                t.setTitle(title);
                t.setTitlesort(sortText.ignoreCaseArticles(title));
                t.setTitlesearch(SortText.ignoreCase(title, true));
                trackRepository.save(t);
            }
            case RemoteTrack rt -> {
                rt.setTitle(title);
                rt.setTitlesort(sortText.ignoreCaseArticles(title));
                rt.setTitlesearch(SortText.ignoreCase(title, true));
            }
            default -> {
            }
        }
    }

    /**
     * Perl: playlistsRenameCommand — set_column url, title, titlesort, titlesearch, updated_time (and urlmd5, a
     * column Java does not have); $playlistObj->update
     */
    @Transactional
    public Track renamePlaylist(Track playlist, String newUrl, String newName) {
        playlist.setUrl(newUrl);
        playlist.setTitle(newName);
        playlist.setTitlesort(sortText.ignoreCaseArticles(newName));
        playlist.setTitlesearch(SortText.ignoreCase(newName, true));
        playlist.setUpdatedTime(System.currentTimeMillis() / 1000);
        return trackRepository.save(playlist);
    }

    /** Perl: $obj->set_column('titlesort', $v); $obj->set_column('titlesearch', $v); $obj->update */
    @Transactional
    public Track setSortAndSearch(Track track, String titlesort, String titlesearch) {
        if (titlesort != null) track.setTitlesort(titlesort);
        if (titlesearch != null) track.setTitlesearch(titlesearch);
        return trackRepository.save(track);
    }

    /** Perl: $playlistObj->delete */
    @Transactional
    public void delete(Track track) {
        trackRepository.delete(track);
    }

    /**
     * The folder of a folder_id (Perl: Slim::Schema->find('Track', $id) of a 'dir' track) — a negative id is a
     * volatile folder (tmp://, a RemoteTrack)
     */
    @Transactional(readOnly = true)
    public LibraryItem findFolder(long id) {
        if (id < 0) return remoteTracks.fetchById(id);
        return folderRepository.findById(id).orElse(null);
    }

    /** Perl: Slim::Schema->find('Track', $id) — negative ids are RemoteTracks */
    @Transactional(readOnly = true)
    public TrackItem find(long id) {
        if (id < 0) {
            return remoteTracks.fetchById(id);
        }
        // TODO Perl: _checkValidity is not ported
        return trackRepository.findById(id).orElse(null);
    }

    /**
     * The tracks of these ids in their order, each once where it comes first; a negative id is a RemoteTrack, an
     * unknown id is left out (Perl: playlistcontrolCommand track_id — search id in …, "sort them back!")
     */
    @Transactional(readOnly = true)
    public List<TrackItem> find(List<Long> ids) {
        Map<Long, TrackItem> found = new HashMap<>();
        trackRepository.findAllById(ids.stream().filter(id -> id >= 0).distinct().toList())
                .forEach(track -> found.put(track.getId(), track));
        for (long id : ids) {
            if (id < 0 && remoteTracks.fetchById(id) instanceof RemoteTrack remote) found.put(id, remote);
        }
        return ids.stream().distinct().map(found::get).filter(Objects::nonNull).toList();
    }

    /**
     * Perl: Slim::Utils::Misc::findAndScanDirectoryTree($params) — the top level object, the items in
     * the folder and their number. Exactly one of id or url is used (id first).
     */
    @Transactional
    public DirectoryTree findAndScanDirectoryTree(Long id, String url, Pattern typeRegEx, boolean recursive) {

        // Find the db entry that corresponds to the requested directory.
        LibraryItem topLevelObj = null;

        if (id != null) {
            topLevelObj = findFolder(id);
        } else if (url != null) {
            if (!protocols.isURL(url)) {
                url = FileUrls.fileURLFromPath(Path.of(url));
            }

            topLevelObj = findOrCreateItem(url);
        }

        if (topLevelObj == null) {
            log.error("Couldn't find a topLevelObj!");
            return null;
        }

        // Check for changes - these can be adds or deletes.
        String path = topLevelObj.path();
        long fsMTime = 0;
        try {
            fsMTime = Files.getLastModifiedTime(Path.of(path)).toMillis() / 1000;
        } catch (IOException | RuntimeException e) {
            // Perl: (stat($path))[9] || 0
        }

        if (topLevelObj instanceof Folder folder) {
            long dbMTime = folder.getTimestamp() != null ? folder.getTimestamp() : 0;
            log.debug("findAndScanDirectoryTree( {} ): fsMTime: {}, dbMTime: {}", path, fsMTime, dbMTime);

            if (fsMTime != dbMTime) {
                // Update the mtime in the db.
                folder.setTimestamp(fsMTime);
                folderRepository.save(folder);

                // TODO Perl: Slim::Utils::Scanner::Local->rescan($path, {no_async => 1, recursive => 0}) —
                // the realtime scan of the folder is not ported
            }
        }

        // Now read the raw directory and return it. This should always be really fast.
        List<String> items = folderFiles.read(path, typeRegEx, recursive);

        return new DirectoryTree(topLevelObj, items, items.size());
    }
}
