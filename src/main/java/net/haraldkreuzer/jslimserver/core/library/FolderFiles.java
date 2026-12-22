package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The files of a folder as the server reads them (Perl: Slim::Utils::Misc readDirectory, fileFilter, folderFilter
 * and Slim::Utils::Scanner findFilesMatching with File::Next): the items that pass fileFilter, sorted by their names;
 * below a folder depth first, without the folders that hold the skip marker file.
 */
@Component
public class FolderFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(FolderFiles.class);

    private static final boolean ISWINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    /** Perl: %_ignoredItems — '1' items are always ignored, '/' items only in a volume root */
    private static final Map<String, String> IGNORED_ITEMS = new HashMap<>();
    static {
        if (ISWINDOWS) {
            // Perl: Slim::Utils::OS::Win32->ignoredItems — items we should ignore on a Windows volume
            IGNORED_ITEMS.put("System Volume Information", "/");
            IGNORED_ITEMS.put("RECYCLER", "/");
            IGNORED_ITEMS.put("Recycled", "/");
            IGNORED_ITEMS.put("$Recycle.Bin", "/");
        }
        // always ignore . and ..
        IGNORED_ITEMS.put(".", "1");
        IGNORED_ITEMS.put("..", "1");
        // some items which are exposed on shares on popular platforms
        IGNORED_ITEMS.put("#recycle", "1");
        IGNORED_ITEMS.put("#snapshot", "1");
        // Don't include old Shoutcast recently played items.
        IGNORED_ITEMS.put("ShoutcastBrowser_Recently_Played", "1");
    }

    private static final Pattern OLD_HISTORY_PLAYLIST = Pattern.compile("^__\\S+\\.m3u$");

    private final SettingsStore settings;

    public FolderFiles(SettingsStore settings) {
        this.settings = settings;
    }

    private LibrarySettings.Library library() {
        return settings.get(LibrarySettings.AREA).library();
    }

    /**
     * Perl: Slim::Utils::Misc::readDirectory($dirname, $validRE, $recursive) — the names of the items in a folder
     * which pass fileFilter, sorted like sortFilename; recursive: the paths of all files below it (findFilesMatching).
     */
    public List<String> read(String dirname, Pattern validRE, boolean recursive) {
        if (validRE == null) validRE = ContentTypes.validTypeExtensions();

        List<String> diritems = new ArrayList<>();

        if (recursive) {
            diritems.addAll(matching(dirname, validRE));
            LOGGER.info("Directory contains {} items", diritems.size());
            return diritems;
        }

        Path dir = Path.of(dirname);
        try (var stream = Files.list(dir)) {
            LOGGER.info("Reading directory: {}", dirname);
            for (Path item : (Iterable<Path>) stream::iterator) {
                String name = item.getFileName().toString();
                if (!accepts(dirname, name, validRE)) continue;
                diritems.add(name);
            }
        } catch (IOException e) {
            LOGGER.debug("opendir on [{}] failed: {}", dirname, e.getMessage());
            return diritems;
        }

        diritems = FileUrls.sortFilename(diritems);

        LOGGER.info("Directory contains {} items", diritems.size());

        return diritems;
    }

    /** Perl: findFilesMatching($topDir, {types => $types}) — the paths of the files; all list and audio types by default */
    public List<String> matching(String topDir, Pattern types) {
        Pattern valid = types != null ? types : ContentTypes.validTypeExtensions();
        List<String> found = new ArrayList<>();
        // Perl: File::Next::files — a queue of [dir, file, fullpath], new folder contents are unshifted
        List<String[]> queue = new ArrayList<>();
        queue.add(new String[]{"", topDir, topDir});
        while (!queue.isEmpty()) {
            String[] entry = queue.removeFirst();
            Path fullpath = Path.of(entry[2]);
            if (Files.isRegularFile(fullpath)) {
                // the top folder itself is never a file here; the filter only applies to found files
                if (accepts(entry[0], entry[1], valid)) found.add(fullpath.toString());
            } else if (Files.isDirectory(fullpath)) {
                queue.addAll(0, candidates(entry[2], valid));
            }
        }
        return found;
    }

    /** Perl: File::Next::_candidate_files with descend_filter folderFilter and sort_files sort_standard */
    private List<String[]> candidates(String dir, Pattern valid) {
        List<String[]> files = new ArrayList<>();
        try (var stream = Files.list(Path.of(dir))) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                // Perl: next if -l $fullpath (follow_symlinks is on, so links are kept)
                if (Files.isDirectory(p) && !folderFilter(p, valid)) continue;
                files.add(new String[]{dir, p.getFileName().toString(), p.toString()});
            }
        } catch (IOException e) {
            LOGGER.warn("{}: {}", dir, e.getMessage());
            return files;
        }
        // Perl: sort_standard — $a->[1] cmp $b->[1], a byte compare of the file names
        files.sort((a, b) -> Arrays.compareUnsigned(FileUrls.encodeLocale(a[1]), FileUrls.encodeLocale(b[1])));
        return files;
    }

    /** Perl: Slim::Utils::Misc::folderFilter($folder, $hasStat, $validRE) */
    private boolean folderFilter(Path folder, Pattern valid) {
        // Skip this folder (and subfolders) if there is a sentinel file.
        Optional<String> marker = library().skipMarkerFile();
        if (marker.isPresent() && Files.isRegularFile(folder.resolve(marker.get()))) {
            LOGGER.info("Skipping: {}", folder);
            return false;
        }
        String name = folder.getFileName() != null ? folder.getFileName().toString() : folder.toString();
        String parent = folder.getParent() != null ? folder.getParent().toString() : "";
        return accepts(parent, name, valid);
    }

    /**
     * Perl: Slim::Utils::Misc::fileFilter($dirname, $item, $validRE) — verify whether we want to include
     * a file or folder in our search.
     */
    public boolean accepts(String dirname, String item, Pattern validRE) {
        if (validRE == null) validRE = ContentTypes.validTypeExtensions();

        String filter = IGNORED_ITEMS.get(item);
        if (filter != null) {
            // '1' items are always to be ignored
            if ("1".equals(filter)) return false;

            // Perl: splitpath($dirname) — only a volume root ("C:\") matches the '/' filter
            Path d = Path.of(dirname);
            if (d.getRoot() != null && d.getRoot().equals(d) && "/".equals(filter)) return false;
        }

        // Ignore special named files and directories
        // __ is a match against our old __history and __mac playlists.
        if (OLD_HISTORY_PLAYLIST.matcher(item).find()) return false;
        if (!ISWINDOWS && item.matches("^\\.[^.]+.*")) return false;

        String ignore = library().ignoredFolders();
        if (!ignore.isEmpty() && Pattern.compile(ignore).matcher(item).find()) return false;

        Path fullpath = dirname != null && !dirname.isEmpty() ? Path.of(dirname, item) : Path.of(item);

        // Don't display hidden/system folders on Windows
        if (ISWINDOWS) {
            try {
                var attributes = Files.readAttributes(fullpath, DosFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isHidden() || attributes.isSystem()) return false;
            } catch (IOException | UnsupportedOperationException e) {
                // Perl: Win32::File::GetAttributes fails silently
            }
        }

        // We only want files, directories and symlinks Bug #441
        boolean isLink = Files.isSymbolicLink(fullpath);
        boolean isDir = Files.isDirectory(fullpath, LinkOption.NOFOLLOW_LINKS);
        boolean isFile = Files.isRegularFile(fullpath, LinkOption.NOFOLLOW_LINKS);
        if (!(isLink || isDir || isFile)) return false;

        if (!Files.isReadable(fullpath)) return false;

        // Don't bother with file types we don't understand.
        if (isFile) {
            if (!validRE.matcher(item).find()) return false;
        } else if (isLink) {
            try {
                Path target = Files.readSymbolicLink(fullpath);
                // fix relative/absolute path
                if (!target.isAbsolute()) target = Path.of(dirname).resolve(target);
                if (Files.isRegularFile(target) && !validRE.matcher(target.toString()).find()) return false;
            } catch (IOException e) {
                // Perl: readlink failed — keep the item
            }
        }

        return true;
    }
}
