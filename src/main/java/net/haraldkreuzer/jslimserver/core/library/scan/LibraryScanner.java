package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import net.haraldkreuzer.jslimserver.core.library.FolderFiles;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.event.ServerEvent;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import net.haraldkreuzer.jslimserver.core.library.entity.MetaInformation;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.MetaInformationRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Scans the music folders into the library (Perl: Slim::Music::Import, Slim::Utils::Scanner::Local rescan; the
 * commands rescan, wipecache, abortscan): one scan after the other on a thread of its own; what is asked while one
 * runs waits in a queue. "Changes" in Perl's three steps per folder — the files that are gone, those that changed,
 * the new ones — then the playlist folder, what no track has any more, the artwork.
 * <p>
 * The files are read by the formats of core.format and stored by TrackImport and CueImport; the playlist folder by
 * PlaylistImport.
 */
@Component
public class LibraryScanner implements LibraryScan {

    private static final Logger LOGGER = LoggerFactory.getLogger(LibraryScanner.class);

    /**
     * Perl: Slim::Music::Info::validTypeExtensions('audio') — the audio files of types.conf and cue sheets (a Windows
     * shortcut .lnk, which Perl follows, is left out)
     */
    private static final Pattern SCANNED = ContentTypes.validTypeExtensions("audio");
    private static final Pattern CUE = Pattern.compile("(?i)\\.cue$");
    private static final Pattern SHORTCUT = Pattern.compile("(?i)\\.lnk$");

    /** Perl: Slim::Music::Import lastScanTime — the name of the metainformation row */
    private static final String LAST_SCAN_TIME = "lastRescanTime";

    private final TrackImport files;
    private final PlaylistImport playlistFolder;
    private final AlbumCovers covers;
    private final LibraryCleanup cleanup;
    private final AlbumSummary albums;
    private final ContributorService contributors;
    private final SettingsStore settings;
    private final MetaInformationRepository metaInformation;
    private final GenreRepository genres;
    private final LibraryFolders libraryFolders;
    private final FolderFiles folderFiles;
    private final ApplicationEventPublisher events;
    private final boolean autoStart;

    /** What waits to be scanned, and whether the scanner thread runs; guarded by this */
    private final Deque<ScanRequest> queue = new ArrayDeque<>();
    private boolean running;
    /**
     * The running scan, or the last one (Perl: Slim::Utils::Progress, cleared when a scan starts); replaced under this
     * lock when the next request is taken
     */
    private volatile ScanRun current = ScanRun.none();

    public LibraryScanner(TrackImport files, PlaylistImport playlistFolder, AlbumCovers covers,
                          LibraryCleanup cleanup, AlbumSummary albums, ContributorService contributors,
                          SettingsStore settings, MetaInformationRepository metaInformation, GenreRepository genres,
                          LibraryFolders libraryFolders, FolderFiles folderFiles, ApplicationEventPublisher events,
                          @Value("${application.autoStart:false}") boolean autoStart) {
        this.contributors = contributors;
        this.files = files;
        this.playlistFolder = playlistFolder;
        this.covers = covers;
        this.cleanup = cleanup;
        this.albums = albums;
        this.settings = settings;
        this.metaInformation = metaInformation;
        this.genres = genres;
        this.libraryFolders = libraryFolders;
        this.folderFiles = folderFiles;
        this.events = events;
        this.autoStart = autoStart;
    }

    // =================================================================================================================
    // Asking
    // =================================================================================================================

    /**
     * Perl: checkDataSource — at the start a library without genres is built: wipecache. Otherwise the server does not
     * scan by itself (rescan, AutoRescan or the scheduled rescan do).
     */
    @EventListener(ApplicationReadyEvent.class)
    public void started() {
        if (!autoStart) return;
        if (genres.count() == 0) {
            LOGGER.warn("No media found in the database, initiating scan.");
            scan(new ScanRequest.Everything());
        }
    }

    /**
     * Perl: rescanCommand, wipecacheCommand — starts the scan, or queues it while one runs (Perl: queueScanTask); a
     * request that waits already is not queued twice
     */
    public synchronized void scan(ScanRequest request) {
        if (!queue.contains(request)) queue.add(request);
        if (running) {
            LOGGER.info("A scan runs, {} waits", request);
            return;
        }
        running = true;
        ScanRequest first = queue.poll();
        // Perl: Slim::Utils::Progress->clear() when a scan is asked for
        ScanRun run = new ScanRun(contributors.variousArtistsName());
        current = run;
        Thread.ofVirtual().name("scanner").start(() -> work(first, run));
    }

    /** Perl: abortScan — the running scan ends after the file it reads, the waiting ones are dropped */
    public synchronized boolean abort() {
        queue.clear();
        if (!running) return false;
        LOGGER.info("Aborting the scan");
        current.abort();
        return true;
    }

    /** Perl: Slim::Music::Import->stillScanning */
    @Override
    public synchronized boolean scanning() {
        return running;
    }

    /** Perl: Slim::Utils::Progress — the steps of the running or the last scan */
    public ScanProgress progress() {
        boolean scanning = scanning();
        return current.progress(scanning);
    }

    /** Perl: Slim::Music::Import->lastScanTime — epoch seconds, 0 if the library was never scanned */
    public long lastScanTime() {
        return metaInformation.findById(LAST_SCAN_TIME).map(MetaInformation::getValue)
                .filter(v -> v != null && v.matches("\\d+")).map(Long::parseLong).orElse(0L);
    }

    // =================================================================================================================
    // Scanning
    // =================================================================================================================

    /**
     * Perl: variousArtistsObject — "update it's name if the user has changed it": a new name of the contributor of the
     * compilations renames it at once, or, while a scan runs, when it ends. A scan files the compilations under the
     * name it started with (as the LMS's scanner process does): renamed in between, the next file whose tags name it
     * would make a second one. The name is the library's, else in the server's language: a change of either renames.
     */
    @EventListener
    public synchronized void onLibrarySettings(SettingsChanged.Global<LibrarySettings> change) {
        if (running) return;
        ServerSettings server = settings.get(ServerSettings.AREA);
        contributors.renameVariousArtists(contributors.variousArtistsName(change.before(), server),
                contributors.variousArtistsName(change.after(), server));
    }

    /** The language of the server changed: the name of the compilations in it (see {@link #onLibrarySettings}) */
    @EventListener
    public synchronized void onServerSettings(SettingsChanged.Global<ServerSettings> change) {
        if (running) return;
        LibrarySettings library = settings.get(LibrarySettings.AREA);
        contributors.renameVariousArtists(contributors.variousArtistsName(library, change.before()),
                contributors.variousArtistsName(library, change.after()));
    }

    /** The scanner thread: the request it was started with, then the waiting ones, each a run of its own */
    private void work(ScanRequest request, ScanRun run) {
        while (true) {
            LibraryEvent.ScanDone done = execute(request, run);
            boolean more;
            synchronized (this) {
                // under the lock that tells a change of the settings whether a scan runs
                renameVariousArtists(run);
                request = queue.poll();
                more = request != null;
                if (more) {
                    run = new ScanRun(contributors.variousArtistsName());
                    current = run;
                } else {
                    running = false;
                }
            }
            events.publishEvent(done);
            // Perl: notifyFromArray(undef, ['rescan', 'done'])
            events.publishEvent(new ServerEvent.ScanFinished());
            if (!more) return;
        }
    }

    /** The name of the contributor of the compilations, if it changed while the scan ran */
    private void renameVariousArtists(ScanRun run) {
        try {
            contributors.renameVariousArtists(run.variousArtistsName(), contributors.variousArtistsName());
        } catch (RuntimeException e) {
            LOGGER.error("Could not rename the artist of the compilations", e);
        }
    }

    private LibraryEvent.ScanDone execute(ScanRequest request, ScanRun run) {
        LOGGER.info("Scan started: {}", request);
        events.publishEvent(new ServerEvent.ScanStarted());
        int changes = 0;
        LibraryEvent.ScanDone.End end;
        try {
            if (request instanceof ScanRequest.Everything || genres.count() == 0) run.buildLibrary();
            changes = switch (request) {
                case ScanRequest.Everything _ -> {
                    // TODO Perl: wipecacheCommand makes the players' playlists volatile before the wipe
                    cleanup.wipe();
                    yield changes(Optional.empty(), run) + 1;
                }
                case ScanRequest.Changes c -> changes(c.folder(), run);
                case ScanRequest.Playlists _ -> playlists(run);
            };
            if (!run.aborting()) changes += otherCovers(request, run);
            // also when it was stopped: what it read stays, and nothing is left of what it deleted
            makeAlbums(run);
            // Perl: Album/Contributor/Genre/Year rescan of what changed
            cleanup.removeOrphans();
            if (run.aborting()) {
                end = run.aborted();
            } else {
                // Perl: markDone — update the last rescan time if any changes were made
                if (changes > 0) setLastScanTime();
                end = run.completed();
            }
        } catch (RuntimeException e) {
            LOGGER.error("Scan failed", e);
            end = run.failed();
        }
        LOGGER.info("Scan finished: {}, {} changes, {}", request, changes, end);
        return new LibraryEvent.ScanDone(changes, end);
    }

    /**
     * Perl: rescanCommand — all music folders and then the playlist folder; or only the folder asked for, if it lies
     * in a music folder, without the playlist folder, as the LMS's scanner process does with a single folder (Perl:
     * PlaylistFolderScan startScan, "scanner was called with a single folder to scan"). Per folder Local::rescan.
     */
    private int changes(Optional<Path> only, ScanRun run) {
        List<Path> folders = new ArrayList<>();
        Set<Path> musicFolders = new HashSet<>();
        for (String dir : libraryFolders.mediaDirs()) {
            if (dir.isEmpty()) continue;
            Path audio = Path.of(dir).toAbsolutePath().normalize();
            musicFolders.add(audio);
            if (only.isEmpty()) {
                folders.add(audio);
            } else {
                Path folder = only.get().toAbsolutePath().normalize();
                if (folder.startsWith(audio) && !folders.contains(folder)) folders.add(folder);
            }
        }
        if (only.isPresent() && folders.isEmpty()) {
            LOGGER.info("Ignore scan request for folder, it is no music folder: {}", only.get());
        }
        int changes = 0;
        // a music folder that is no longer one: its files go (a rescan of all folders only)
        if (only.isEmpty()) changes += removedFolders(musicFolders, run);
        for (Path folder : folders) {
            if (run.aborting()) break;
            changes += rescanFolder(folder, musicFolders.contains(folder), run);
        }
        if (only.isEmpty() && !run.aborting()) changes += playlists(run);
        return changes;
    }

    /**
     * The files of the library under none of the music folders — a folder removed from the settings — are deleted
     * like files that are gone, and so are its folders. A music folder that is set but not there (a drive not
     * mounted) keeps its files: it is one of the music folders. Not Perl: the LMS keeps them until a full rescan.
     */
    private int removedFolders(Set<Path> musicFolders, ScanRun run) {
        Set<String> prefixes = new HashSet<>();
        for (Path folder : musicFolders) {
            prefixes.add(folderUrl(folder));
        }
        List<LibraryCleanup.Entry> outside = cleanup.files("file:").stream()
                .filter(entry -> prefixes.stream().noneMatch(prefix -> entry.url().startsWith(prefix))).toList();
        int changes = 0;
        if (!outside.isEmpty()) {
            ScanRun.Step deleted = run.step("directory_deleted", "removed music folders", outside.size());
            changes = eachFile(outside, LibraryScanner::path, this::deleteFile, deleted, run);
            if (run.aborting()) return changes;
            deleted.finish();
            LOGGER.info("{} files of removed music folders deleted", outside.size());
        }
        cleanup.deleteFoldersOutside(prefixes);
        return changes;
    }

    /**
     * Perl: Local::rescan for one folder — discover, then deleted, changed, new. A folder asked for that is gone has
     * no files: its tracks are deleted (Perl: find finds nothing). Unlike Perl, a music folder itself that is not
     * there (a drive not mounted) is left alone — Perl would empty the library of it.
     */
    private int rescanFolder(Path folder, boolean musicFolder, ScanRun run) {
        if (!Files.isDirectory(folder) && musicFolder) {
            LOGGER.warn("Music directory not found: {}", folder);
            return 0;
        }
        String name = folder.toString();
        ScanRun.Step discovering = run.step("discovering_directory", name, 0);
        Map<Path, BasicFileAttributes> found = Files.isDirectory(folder)
                ? discover(folder, discovering, run) : Map.of();
        discovering.finish();
        if (run.aborting()) return 0;

        Set<String> onDisk = new HashSet<>();
        Map<Path, BasicFileAttributes> cues = new LinkedHashMap<>();
        Map<Path, BasicFileAttributes> audio = new LinkedHashMap<>();
        for (var entry : found.entrySet()) {
            onDisk.add(FileUrls.fileURLFromPath(entry.getKey()));
            if (CUE.matcher(entry.getKey().getFileName().toString()).find()) cues.put(entry.getKey(), entry.getValue());
            else audio.put(entry.getKey(), entry.getValue());
        }
        int changes = 0;

        // 1. Files that no longer exist on disk
        String folderUrl = folderUrl(folder);
        List<LibraryCleanup.Entry> gone = cleanup.files(folderUrl).stream()
                .filter(entry -> !onDisk.contains(entry.url())).toList();
        ScanRun.Step deleted = run.step("directory_deleted", name, gone.size());
        changes += eachFile(gone, LibraryScanner::path, this::deleteFile, deleted, run);
        if (run.aborting()) return changes;
        cleanup.deleteGoneFolders(folderUrl);
        deleted.finish();

        // 2. Files that have changed mtime or size — the cue sheets first: those that changed, and those whose audio
        // file changed (their tracks take its length and values). Unlike Perl, which counts such a file as changed
        // at every scan and leaves the sheet as it was.
        Set<Path> changedCues = new LinkedHashSet<>();
        for (var cue : cues.entrySet()) {
            if (!files.unchanged(cue.getKey(), cue.getValue())) changedCues.add(cue.getKey());
        }
        for (var file : audio.entrySet()) {
            if (files.unchanged(file.getKey(), file.getValue()) || !files.playedByCueSheet(file.getKey())) continue;
            files.cueSheetsPlaying(file.getKey()).stream().filter(cues::containsKey).forEach(changedCues::add);
        }
        ScanRun.Step changed = run.step("directory_changed", name, changedCues.size());
        changes += eachFile(changedCues, cue -> cue, cue -> importCueFile(cue, cues.get(cue), run), changed, run);
        if (run.aborting()) return changes;

        // then the audio files, after the sheets: a file a sheet plays is no track of its own (its row is cur)
        List<Path> changedFiles = new ArrayList<>();
        List<Path> newFiles = new ArrayList<>();
        for (var file : audio.entrySet()) {
            if (files.unchanged(file.getKey(), file.getValue()) || files.playedByCueSheet(file.getKey())) continue;
            if (cleanup.isTrack(FileUrls.fileURLFromPath(file.getKey()))) changedFiles.add(file.getKey());
            else newFiles.add(file.getKey());
        }
        changed.more(changedFiles.size());
        changes += eachFile(changedFiles, file -> file,
                file -> importFile(file, audio.get(file), LibraryEvent.TrackChanged::new, run), changed, run);
        if (run.aborting()) return changes;
        changed.finish();

        ScanRun.Step added = run.step("directory_new", name, newFiles.size());
        changes += eachFile(newFiles, file -> file,
                file -> importFile(file, audio.get(file), LibraryEvent.TrackAdded::new, run), added, run);
        if (run.aborting()) return changes;
        added.finish();
        LOGGER.info("{}: {} deleted, {} changed, {} new", folder, gone.size(), changedCues.size() + changedFiles.size(),
                newFiles.size());
        return changes;
    }

    // =================================================================================================================
    // One file — the error boundary: a file that fails is rolled back whole (its own transaction), logged and
    // skipped; the scan goes on. Not in scanned_files, it is read again by the next scan.
    // =================================================================================================================

    /** Each of them one after the other, until the scan is to stop; the number of those that changed the library */
    private <T> int eachFile(Collection<T> items, Function<T, Path> path, Predicate<T> scan, ScanRun.Step step,
                             ScanRun run) {
        int changes = 0;
        for (T item : items) {
            if (run.aborting()) return changes;
            step.at(path.apply(item).toString());
            if (scan.test(item)) changes++;
            step.done();
            if (run.albumsDue()) makeAlbums(run);
        }
        return changes;
    }

    private static Path path(LibraryCleanup.Entry entry) {
        return FileUrls.pathFromFileURL(entry.url());
    }

    /** A file read into the library; false if it was as before or failed */
    private boolean importFile(Path file, BasicFileAttributes attrs, BiFunction<Long, String, LibraryEvent> event,
                               ScanRun run) {
        Optional<Track> track;
        try {
            track = files.importFile(file, attrs, run);
        } catch (RuntimeException e) {
            skipped(file, e);
            return false;
        }
        track.ifPresent(t -> events.publishEvent(event.apply(t.getId(), t.getUrl())));
        return track.isPresent();
    }

    /** A cue sheet read into the library; false if it failed */
    private boolean importCueFile(Path cue, BasicFileAttributes attrs, ScanRun run) {
        try {
            files.importCueFile(cue, attrs, run);
            return true;
        } catch (RuntimeException e) {
            skipped(cue, e);
            return false;
        }
    }

    /** A file that is gone deleted from the library; false if that failed (it is tried again next time) */
    private boolean deleteFile(LibraryCleanup.Entry entry) {
        try {
            cleanup.deleteFile(entry);
        } catch (RuntimeException e) {
            skipped(path(entry), e);
            return false;
        }
        events.publishEvent(new LibraryEvent.TrackDeleted(entry.id(), entry.url()));
        return true;
    }

    private static void skipped(Path file, RuntimeException e) {
        LOGGER.error("Could not scan {}, skipped: {}", file, e.toString(), e);
    }

    /**
     * Perl: Local::find — the audio files and cue sheets under the folder: what Misc::fileFilter lets through (hidden,
     * ignoreDirRE, the items Perl always ignores), not below a folder with the skip marker file
     */
    private Map<Path, BasicFileAttributes> discover(Path folder, ScanRun.Step step, ScanRun run) {
        Map<Path, BasicFileAttributes> found = new LinkedHashMap<>();
        Optional<String> marker = settings.get(LibrarySettings.AREA).library().skipMarkerFile();
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (run.aborting()) return FileVisitResult.TERMINATE;
                    if (!dir.equals(folder)) {
                        if (marker.isPresent() && Files.isRegularFile(dir.resolve(marker.get()))) {
                            LOGGER.info("Skipping: {}", dir);
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        if (!folderFiles.accepts(dir.getParent().toString(), dir.getFileName().toString(), SCANNED)) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                    }
                    step.at(dir.toString());
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String item = file.getFileName().toString();
                    if (SCANNED.matcher(item).find() && !SHORTCUT.matcher(item).find()
                            && folderFiles.accepts(file.getParent().toString(), item, SCANNED)) {
                        found.put(file, attrs);
                        step.done();
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    LOGGER.warn("Could not access file: {}", file);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            LOGGER.error("Error scanning music directory {}", folder, e);
        }
        return found;
    }

    /**
     * Perl: Slim::Music::PlaylistFolderScan — the playlist folder, file by file; the number of changes. A file that
     * fails is skipped like a music file.
     */
    private int playlists(ScanRun run) {
        String dir = libraryFolders.playlistDir();
        if (dir == null) return 0;
        List<PlaylistImport.Change> found = playlistFolder.changes(dir);
        ScanRun.Step step = run.step("playlist", dir, found.size());
        int changes = eachFile(found, change -> FileUrls.pathFromFileURL(change.url()), this::importPlaylist, step,
                run);
        if (run.aborting()) return changes;
        step.finish();
        return changes;
    }

    /** A playlist read or deleted; false if that failed */
    private boolean importPlaylist(PlaylistImport.Change change) {
        try {
            playlistFolder.apply(change);
            return true;
        } catch (RuntimeException e) {
            skipped(FileUrls.pathFromFileURL(change.url()), e);
            return false;
        }
    }

    /** The albums whose tracks came, changed or went; one that fails stays outdated, the next scan makes it */
    private void makeAlbums(ScanRun run) {
        for (long album : albums.outdated()) {
            try {
                albums.update(album, run);
            } catch (RuntimeException e) {
                LOGGER.error("Could not make the album {} from its tracks", album, e);
            }
        }
        run.albumsMade();
    }

    /**
     * Perl: Slim::Music::Artwork updateStandaloneArtwork, precacheAllArtwork — the albums that have another cover now
     * though none of their files changed, those with a track in the folders that were scanned; their number
     */
    private int otherCovers(ScanRequest request, ScanRun run) {
        String scanned = switch (request) {
            case ScanRequest.Everything _ -> "file:";
            case ScanRequest.Changes c -> c.folder().map(LibraryScanner::folderUrl).orElse("file:");
            case ScanRequest.Playlists _ -> null;
        };
        if (scanned == null) return 0;
        ScanRun.Step step = run.step("precacheArtwork", null, 0);
        int changed = covers.outdate(scanned, run);
        step.finish();
        return changed;
    }

    /** The URL of a folder as those of its files start, with a slash at its end */
    private static String folderUrl(Path folder) {
        String url = FileUrls.fileURLFromPath(folder.toAbsolutePath().normalize());
        return url.endsWith("/") ? url : url + "/";
    }

    /** Perl: Slim::Music::Import->setLastScanTime */
    private void setLastScanTime() {
        MetaInformation last = metaInformation.findById(LAST_SCAN_TIME).orElseGet(() -> {
            MetaInformation m = new MetaInformation();
            m.setName(LAST_SCAN_TIME);
            return m;
        });
        last.setValue(String.valueOf(System.currentTimeMillis() / 1000));
        metaInformation.save(last);
    }
}
