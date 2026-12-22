package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;

import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;

import net.haraldkreuzer.jslimserver.core.playlist.M3uFormat;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.util.AtomicFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Playlist files read into the library's track objects and written from them (Perl: Slim::Formats::Playlists parseList,
 * writeList and Slim::Formats::Playlists::Base _updateMetaData, playlistEntryIsValid, _pathForItem,
 * _filehandleFromNameOrString). The format itself is {@link M3uFormat}.
 * <p>
 * The only writer of playlist files: the whole list, the #CURTRACK number and deleting go through here, one at a time
 * per file (reading too), and a file is always replaced as a whole ({@link AtomicFiles}).
 * <p>
 * TODO Perl: the formats other than M3U (pls, asx, wpl, xspf) and guessing an unknown type; registerParser.
 */
@Component
public class PlaylistFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaylistFiles.class);
    /** UTF-8 byte order mark (Perl: $File::BOM::enc2bom{'utf8'}) */
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*([+-]?(?:\\d+\\.?\\d*|\\.\\d+))");

    private final TrackService trackService;
    private final LibraryFolders libraryFolders;
    private final ProtocolHandlers protocols;
    private final MediaUrls mediaUrls;
    /** The lock of each playlist file in use (by absolute, normalised path); empty while no file is used */
    private final Map<Path, FileLock> locks = new ConcurrentHashMap<>();

    public PlaylistFiles(TrackService trackService, LibraryFolders libraryFolders, ProtocolHandlers protocols,
                         MediaUrls mediaUrls) {
        this.trackService = trackService;
        this.libraryFolders = libraryFolders;
        this.protocols = protocols;
        this.mediaUrls = mediaUrls;
    }

    /**
     * Perl: parseList($url, $fh, $base, $type) — the objects (Track, RemoteTrack, Folder) of a playlist file, null for
     * an entry without one; the file of a local URL is read if no content is given. Unlike Perl: without a type Perl
     * takes Slim::Music::Info::contentType($url) (database/cache); Java the type of the path.
     */
    public List<LibraryItem> read(String url, byte[] content, String baseDir, String type) {
        if (type == null || type.isEmpty()) type = mediaUrls.typeFromPath(url);
        // We want the real type from an internal playlist
        if ("ssp".equals(type)) type = ContentTypes.typeFromSuffix(url);
        // Bug 9970: a FLAC file with an embedded and an external cue sheet is not read as a cue sheet
        if ("fec".equals(type)) return List.of();
        LOGGER.info("Type: {} for: {}", type, url);
        if (!"m3u".equals(type)) {
            LOGGER.warn("Unknown content type {}, trying to guess", type);
            return List.of();
        }
        byte[] bytes = content;
        if (bytes == null) {
            Path path;
            try {
                path = url != null && FileUrls.isFileURL(url) ? FileUrls.pathFromFileURL(url) : null;
            } catch (RuntimeException e) {
                path = null;
            }
            if (path == null) {
                LOGGER.warn("Cannot get filepath from {}", url);
                return List.of();
            }
            Path file = path;
            bytes = exclusive(file, () -> {
                try {
                    return Files.readAllBytes(file);
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Cannot open {}: {}", url, e.getMessage());
                    return null;
                }
            });
            if (bytes == null) return List.of();
        }
        LOGGER.info("Parsing M3U: {}", url);
        List<LibraryItem> items = new ArrayList<>();
        List<String> mediaDirs = null;
        // Perl: a byte string used as a file name — the file name charset of the system
        for (M3uFormat.Entry entry : M3uFormat.read(bytes, FileUrls.fileNameCharset())) {
            String trackUrl = entry.url().orElseGet(() -> protocols.isRemoteURL(entry.location())
                    ? entry.location() : libraryFolders.fixPath(entry.location(), baseDir));
            if (valid(trackUrl, url)) {
                items.add(track(trackUrl, entry, url));
                continue;
            }
            // Check if the playlist entry is relative to audiodir
            if (mediaDirs == null) mediaDirs = libraryFolders.mediaDirs();
            for (String audioDir : mediaDirs) {
                trackUrl = libraryFolders.fixPath(entry.location(), audioDir);
                if (valid(trackUrl, url)) {
                    items.add(track(trackUrl, entry, url));
                    break;
                }
            }
        }
        LOGGER.info("Parsed {} items in playlist", items.size());
        return items;
    }

    /**
     * Perl: writeList($listRef, $playlistName, $fullDir) — the list into the file of the URL in its format, with
     * #CURTRACK; the written text ("" for a file), or empty if it was not written
     */
    public Optional<String> writeList(List<? extends LibraryItem> items, String fileUrl, int curTrack) {
        if ("m3u".equals(ContentTypes.typeFromSuffix(fileUrl))) {
            return writeM3u(items, FileUrls.pathFromFileURL(fileUrl).toString(), Optional.of(curTrack));
        }
        // Unlike Perl: Perl loads the format class of the type; Java only has M3U
        LOGGER.warn("writeList: no writer for type {} ({})", ContentTypes.typeFromSuffix(fileUrl), fileUrl);
        return Optional.empty();
    }

    /**
     * Perl: M3U write($listref, undef, $filename, 1, $resumetrack) — the entries of a playlist (Track, RemoteTrack,
     * Folder) as M3U with titles into the file, UTF-8 with a BOM; "" if it was written, empty if not
     */
    public Optional<String> writeM3u(List<? extends LibraryItem> items, String filename, Optional<Integer> curTrack) {
        LOGGER.info("Writing out: {}", filename);
        List<M3uFormat.Item> lines = new ArrayList<>();
        for (LibraryItem item : items) {
            String url = item.url();
            // Perl: $track->secs — a folder ('dir' track) has none
            Double secs = item instanceof TrackItem track ? track.secs() : null;
            lines.add(new M3uFormat.Item(url, pathForItem(url), item.title(), secs));
        }
        byte[] text = M3uFormat.write(lines, true, curTrack).getBytes(StandardCharsets.UTF_8);
        // Always write out in UTF-8 with a BOM.
        byte[] bytes = new byte[UTF8_BOM.length + text.length];
        System.arraycopy(UTF8_BOM, 0, bytes, 0, UTF8_BOM.length);
        System.arraycopy(text, 0, bytes, UTF8_BOM.length, text.length);
        Path file = Path.of(filename);
        return exclusive(file, () -> {
            try {
                // Perl: open(">$filename") fails for a file that cannot be written; a move would replace it
                if (isReadOnly(file)) throw new IOException("not writable");
                AtomicFiles.replace(file, bytes);
                return Optional.of("");
            } catch (IOException | RuntimeException e) {
                LOGGER.error("couldn't open {} for writing: {}", filename, e.toString());
                return Optional.empty();
            }
        });
    }

    /**
     * Perl: M3U readCurTrackForM3U($path) — the number of the "#CURTRACK n" comment in the first line, 0 if there is
     * none or the file cannot be opened
     */
    public int readCurTrack(Path file) {
        String line = exclusive(file, () -> {
            // do nothing to the index if we can't open the list
            try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.ISO_8859_1)) {
                // retrieve comment with track number in it
                return in.readLine();
            } catch (IOException | RuntimeException e) {
                return null;
            }
        });
        int track = line == null ? 0 : M3uFormat.curTrack(line);
        if (track > 0) LOGGER.info("Found track: {}", track);
        return track;
    }

    /**
     * Perl: M3U writeCurTrackForM3U($path, $track) — replaces the number of the #CURTRACK comment; nothing happens if
     * the file cannot be read or written. Unlike Perl: ISO-8859-1 keeps the bytes of the file unchanged like Perl's
     * byte strings.
     */
    public void writeCurTrack(Path file, int track) {
        LOGGER.info("Writing out: {}", file);
        exclusive(file, () -> {
            try {
                // do nothing to the index if we can't open the list
                String content = Files.readString(file, StandardCharsets.ISO_8859_1);
                // Perl: the new file is only renamed over a writable list
                if (!isReadOnly(file)) {
                    AtomicFiles.replace(file, M3uFormat.withCurTrack(content, track).getBytes(StandardCharsets.ISO_8859_1));
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("writeCurTrackForM3U {}: {}", file, e.getMessage());
            }
            return null;
        });
    }

    /** Perl: removePlaylistFromDisk (unlink) — deletes the file; whether there was one to delete */
    public boolean delete(Path file) {
        return exclusive(file, () -> {
            try {
                return Files.deleteIfExists(file);
            } catch (IOException | RuntimeException e) {
                // Perl: unlink fails silently
                LOGGER.debug("removePlaylistFromDisk {}: {}", file, e.getMessage());
                return false;
            }
        });
    }

    /**
     * Runs the work on the file while no other access of the same file through here runs. Since every player has its
     * own mailbox thread, two players with the same saved playlist (or a save next to a new song) write it at the same
     * time. Reads take the lock too: on Windows a file that is open cannot be replaced. The lock guards the file, a
     * resource outside the players, not a player's state.
     */
    private <T> T exclusive(Path file, Supplier<T> work) {
        Path key = file.toAbsolutePath().normalize();
        FileLock guard = locks.compute(key, (k, held) -> (held != null ? held : new FileLock()).use());
        guard.lock.lock();
        try {
            return work.get();
        } finally {
            guard.lock.unlock();
            locks.computeIfPresent(key, (k, held) -> held.release() ? null : held);
        }
    }

    /** The lock of one file and how many writers use it; changed only inside the map's compute */
    private static final class FileLock {
        final ReentrantLock lock = new ReentrantLock();
        int users;

        FileLock use() {
            users++;
            return this;
        }

        /** Whether it was the last user */
        boolean release() {
            return --users == 0;
        }
    }

    /**
     * Perl: Base _updateMetaData — the track object of an entry, made if it is not in the library yet; a remote entry
     * takes the title and length of the playlist. TODO Perl: ALBUM/ARTIST of remote entries; volatile playlists
     */
    private LibraryItem track(String trackUrl, M3uFormat.Entry entry, String playlistUrl) {
        boolean remote = protocols.isRemoteURL(trackUrl);
        // Bug 6294, only updateOrCreate the track if it doesn't already exist in the database
        LibraryItem track = remote ? null : trackService.findItem(trackUrl);
        if (track == null) {
            track = trackService.findOrCreateEntry(trackUrl);
            if (remote && track instanceof RemoteTrack rt) {
                entry.title().ifPresent(rt::setTitle);
                // Perl: SECS => ( defined $secs && $secs > 0 ) ? $secs : undef
                entry.secs().map(PlaylistFiles::number).filter(s -> s > 0).ifPresent(rt::setSecs);
            }
        }
        return track;
    }

    /** Perl: Base playlistEntryIsValid($entry, $url) */
    private boolean valid(String entry, String url) {
        if (protocols.isRemoteURL(entry) || protocols.isRemoteURL(url)) return true;
        // Be verbose to the user - this will let them fix their files / playlists.
        if (entry.equals(url)) {
            LOGGER.warn("Found self-referencing playlist in:\n\t{} == {}\n\t - skipping!", entry, url);
            return false;
        }
        if (!mediaUrls.isFile(entry)) {
            LOGGER.warn("{} found in playlist:\n\t{} doesn't exist on disk - skipping!", entry, url);
            return false;
        }
        return true;
    }

    /** Perl: Base _pathForItem — the file path of a local file URL (not of a CUE fragment), else the item */
    private String pathForItem(String item) {
        if (FileUrls.isFileURL(item) && !mediaUrls.isFragment(item)) return FileUrls.pathFromFileURL(item).toString();
        return item;
    }

    /**
     * Whether an existing file is marked read-only. On Windows {@link Files#isWritable} evaluates ACLs via AccessCheck,
     * which can fail spuriously in restricted tokens or under concurrent reads; checking the DOS read-only attribute
     * directly avoids false negatives while a genuine NTFS denial still fails in {@link AtomicFiles#replace}.
     */
    private static boolean isReadOnly(Path file) {
        if (!Files.exists(file)) return false;
        if (Files.getFileAttributeView(file, PosixFileAttributeView.class) != null) {
            return !Files.isWritable(file);
        }
        DosFileAttributeView dos = Files.getFileAttributeView(file, DosFileAttributeView.class);
        if (dos != null) {
            try {
                return dos.readAttributes().isReadOnly();
            } catch (IOException ignored) {
                // fall through
            }
        }
        return !Files.isWritable(file);
    }

    /** Perl: a string used as a number — its leading number, else 0 */
    private static double number(String s) {
        Matcher m = LEADING_NUMBER.matcher(s);
        return m.find() ? Double.parseDouble(m.group(1)) : 0;
    }
}
