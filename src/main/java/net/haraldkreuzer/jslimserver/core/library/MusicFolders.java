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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The media folders as lists: the folders and files of a folder as the scanner sees them (Perl: Slim::Control::Queries
 * mediafolderQuery). Folders are Folder objects (Perl: tracks with content_type 'dir'), made when they are browsed;
 * every folder while a scan runs, and a tmp:// URL asked for, are volatile objects.
 */
@Service
public class MusicFolders {

    private static final Logger LOGGER = LoggerFactory.getLogger(MusicFolders.class);

    /**
     * Which folder: by url (it wins), else by id, else the media folders (several) or the first one.
     *
     * @param type      the kind of files: audio (default, also ""), video, image
     * @param recursive also the files of the sub folders
     * @param top       the folder itself instead of its content (Perl: return_top)
     */
    public record Query(Long folderId, String url, String type, boolean recursive, boolean top) {

        /** The content of a folder, the media folders for null */
        public static Query of(Long folderId) {
            return new Query(folderId, null, "", false, false);
        }
    }

    /** What an entry of a folder is */
    public enum Kind { FOLDER, PLAYLIST, MEDIA, TRACK, UNKNOWN }

    /**
     * An entry of a folder.
     *
     * @param id          the track or folder object; negative for a volatile one
     * @param name        the file name; "[name]" for a volatile folder of the media folders
     * @param kind        MEDIA: a file of the asked type (video, image)
     * @param coverId     the cover of a track (Perl: coverid), null for a folder
     * @param duration    the duration of a track, m:ss
     * @param contentType the content type of the object
     * @param textKey     the letter it sorts under
     */
    public record Entry(long id, String name, Kind kind, String url, String coverId, String duration,
                        String contentType, String textKey) {
    }

    private final TrackService trackService;
    private final TrackRepository trackRepository;
    private final FolderRepository folderRepository;
    private final LibraryFolders libraryFolders;
    private final LibraryScan scan;
    private final ProtocolHandlers protocols;
    private final MediaUrls mediaUrls;

    public MusicFolders(TrackService trackService, TrackRepository trackRepository, FolderRepository folderRepository,
                        LibraryFolders libraryFolders, LibraryScan scan, ProtocolHandlers protocols,
                        MediaUrls mediaUrls) {
        this.folderRepository = folderRepository;
        this.protocols = protocols;
        this.mediaUrls = mediaUrls;
        this.trackService = trackService;
        this.trackRepository = trackRepository;
        this.libraryFolders = libraryFolders;
        this.scan = scan;
    }

    /**
     * Perl: Queries.pm mediafolderQuery — a part of the folder and the number of its entries.
     * <p>
     * Perl keeps the volatile mode in $volatileUrl: 1, or the real file:// URL of the tmp:// item at hand. Here the
     * mode is a flag, and each entry works out its real URL itself.
     */
    @Transactional
    public ListPage<Entry> page(Query query, ListPage.Range range) {
        String url = query.url();
        String type = query.type() != null ? query.type() : "";

        // Bug 17436, don't allow BMF if a scan is running, browse without storing tracks in database instead;
        // temporary items (tmp://) are volatile too
        boolean volatileMode = scan.scanning() || FileUrls.isVolatileURL(url);

        // url overrides any folderId
        Long paramsId = null;
        String paramsUrl = null;
        Pattern typeRegEx = null;
        // Perl: getMediaDirs($type) plus the folders not scanned as volatile tmp:// folders — every music folder is
        // scanned, whatever the type (only music: no folder options per media type)
        List<String> mediaDirs = libraryFolders.mediaDirs();

        LibraryItem topLevelObj = null;
        List<String> items;
        int count;
        String topPath;

        if (url == null && query.folderId() == null && mediaDirs.size() > 1) {

            items = mediaDirs;
            count = items.size();
            topPath = "";

        } else {

            if (volatileMode && url != null) {
                // We can't work with the URL for volatile objects. Make sure there is an object for it.
                paramsId = idOf(trackService.findOrCreateItem(url));
            } else if (url != null) {
                paramsUrl = url;
            } else if (query.folderId() != null && query.folderId() != 0) {
                paramsId = query.folderId();
                if (paramsId < 0) volatileMode = true;
            }
            // no path given and in volatile mode - we've been called for the root during a scan
            else if (volatileMode && !mediaDirs.isEmpty()) {
                String u = mediaDirs.get(0);
                if (!protocols.isURL(u)) u = FileUrls.fileURLFromPath(Path.of(u));
                u = u.replaceFirst("^file", "tmp");
                paramsId = idOf(trackService.findOrCreateItem(u));
            } else if (!mediaDirs.isEmpty()) {
                paramsUrl = mediaDirs.get(0);
            }

            if (!type.isEmpty()) {
                typeRegEx = ContentTypes.validTypeExtensions(type);
            }

            TrackService.DirectoryTree tree = trackService.findAndScanDirectoryTree(paramsId, paramsUrl, typeRegEx,
                    query.recursive());
            List<String> files = tree != null ? tree.items() : List.of();
            topLevelObj = tree != null ? tree.topLevelObj() : null;

            topPath = topLevelObj != null ? topLevelObj.path() : "";

            boolean quickCheck = type.isEmpty() || type.equals("audio");

            items = new ArrayList<>();
            for (String file : files) {
                if (listed(file, topPath, quickCheck, volatileMode)) items.add(file);
            }

            count = items.size();

            if (query.top() && topLevelObj != null) {
                items = new ArrayList<>(List.of(topLevelObj.url()));
                count = 1;
            }
        }

        List<Entry> entries = new ArrayList<>();
        if (range.valid(count)) {
            int last = range.last(count);
            for (int i = range.first(); i <= last && i < items.size(); i++) {
                String filename = items.get(i);

                LibraryItem item = item(filename, topPath, volatileMode);

                if (item == null) {
                    if (typeRegEx == null || !typeRegEx.matcher(filename).find()) {
                        LOGGER.error("Invalid item found in pre-filtered list - this should not happen! ({} -> {})", topPath, filename);
                    } else {
                        // Unlike Perl: Perl calls $item->url on the non-object and dies (file matches the type, but
                        // no track could be created — new audio files outside the scanner are not ported)
                        LOGGER.error("No track object for {} -> {}", topPath, filename);
                    }
                    count--;
                    continue;
                }

                // Perl: $id += 0
                long numId = item.id() != null ? item.id() : 0;

                String itemUrl = item.url();

                // if we're dealing with temporary items, the real URL (Perl: $volatileUrl || $item)
                String realUrl = volatileMode ? itemUrl.replaceFirst("^tmp", "file") : null;
                String realName = mediaUrls.fileName(realUrl != null ? realUrl : itemUrl);

                // volatile folder in browse root? (Perl: !$realName — also a file named 0)
                boolean isDir = false;
                if (realName == null || realName.isEmpty() || realName.equals("0")
                        || (FileUrls.isVolatileURL(realName) && numId < 0)) {
                    String url2 = itemUrl.replaceFirst("^tmp", "file");
                    realName = "[" + mediaUrls.fileName(url2) + "]";
                    isDir = ContentTypes.isDir(mediaUrls.typeFromPath(url2));
                }

                String contentType = realUrl != null ? contentTypeOfUrl(realUrl) : contentType(item);
                Kind kind;
                if (isDir || ContentTypes.isDir(contentType)) {
                    kind = Kind.FOLDER;
                } else if (ContentTypes.isPlaylist(contentType) != null) {
                    kind = Kind.PLAYLIST;
                } else if (typeRegEx != null && typeRegEx.matcher(filename).find()) {
                    kind = Kind.MEDIA;
                } else if (ContentTypes.isSong(contentType) != null && !type.equals("video")) {
                    kind = Kind.TRACK;
                } else if (Files.isDirectory(FileUrls.pathFromFileURL(realUrl != null ? realUrl : itemUrl))) {
                    kind = Kind.FOLDER;
                } else {
                    kind = Kind.UNKNOWN;
                }

                // Perl: $item->coverid, $item->duration — a folder ('dir' track) has no cover and an empty duration
                String coverId = item instanceof TrackItem track ? track.coverid() : null;
                String duration = item instanceof TrackItem track ? track.duration() : "";
                entries.add(new Entry(numId, realName, kind, itemUrl, coverId, duration, item.contentType(),
                        IndexBar.keyOf(realName).toUpperCase(Locale.ROOT)));
            }
        }

        if (!volatileMode) {
            // we might have changed - flush to the db to be in sync.
            if (topLevelObj instanceof Folder f) folderRepository.save(f);

            // TODO Perl: Slim::Music::Import->setLastScanTime
        }

        return new ListPage<>(entries, count);
    }

    /**
     * Perl: mediafolderQuery's $filter->($filename, $topPath, $sth) in the first pass — whether the file is an entry;
     * with quickCheck only a cheap test of the type of the URL, the objects of the folders are made later when paging
     * through the list
     */
    private boolean listed(String filename, String topPath, boolean quickCheck, boolean volatileMode) {
        String u = libraryFolders.fixPath(filename, topPath);
        if (quickCheck && u != null && !u.isEmpty()) {
            String ct = trackRepository.findByUrl(u).map(Track::getContent_type).orElse(null);
            if (ct != null && !ct.isEmpty()) return true;
            if ("dir".equals(mediaUrls.typeFromPath(u))) return true;
        }
        return item(filename, topPath, volatileMode) != null;
    }

    /** Perl: mediafolderQuery's $filter->($filename, $topPath) — the object of the file, made if needed */
    private LibraryItem item(String filename, String topPath, boolean volatileMode) {
        String u = libraryFolders.fixPath(filename, topPath);
        if (u == null || u.isEmpty()) return null;
        if (volatileMode) u = u.replaceFirst("^file", "tmp");
        // TODO Perl: when dealing with a volatile file, read tags (Slim::Player::Protocols::Volatile->getMetadataFor)
        return trackService.findOrCreateEntry(u);
    }

    private static Long idOf(LibraryItem item) {
        return item != null ? item.id() : null;
    }

    /**
     * Perl: Slim::Music::Info::_isContentTypeHelper($obj) — the content type of the object, else that of its URL
     */
    private String contentType(LibraryItem item) {
        String ct = item.contentType();
        return ct != null && !ct.isEmpty() ? ct : contentTypeOfUrl(item.url());
    }

    /** Perl: Slim::Schema->contentType($url) — the type from the path, else from the track in the database */
    private String contentTypeOfUrl(String url) {
        String ct = mediaUrls.typeFromPath(url);
        if ("unk".equals(ct)) {
            ct = trackRepository.findByUrl(url).map(Track::getContent_type).orElse(ct);
        }
        return ct;
    }
}
