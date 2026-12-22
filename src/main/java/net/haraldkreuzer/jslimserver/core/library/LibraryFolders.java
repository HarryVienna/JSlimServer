package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

/**
 * The folders of the library (Perl: the media folder helpers of Slim::Utils::Misc): the music folders, the playlist
 * folder and the file URL of a file name relative to them.
 */
@Component
public class LibraryFolders {

    private final SettingsStore settings;
    private final ProtocolHandlers protocols;

    public LibraryFolders(SettingsStore settings, ProtocolHandlers protocols) {
        this.settings = settings;
        this.protocols = protocols;
    }

    private LibrarySettings.Library library() {
        return settings.get(LibrarySettings.AREA).library();
    }

    /**
     * Perl: Slim::Utils::Misc::getMediaDirs(), getAudioDirs() — the music folders. Only music, no
     * folder options per media type, so Perl's getAudioDirs is the same list and getInactiveMediaDirs always empty.
     */
    public List<String> mediaDirs() {
        return library().folders().stream().map(Path::toString).toList();
    }

    /**
     * Perl: Slim::Utils::Misc::getPlaylistDir() — pref playlistdir (encode_locale, cached).
     * Unlike Perl: Java returns the String and reads the pref every time (no cache to reset).
     */
    public String playlistDir() {
        return library().playlistFolder().map(Path::toString).orElse(null);
    }

    /** Perl: Slim::Utils::Misc::inPlaylistFolder($path) — _checkInFolder: $path =~ /^\Q$checkdir\E/ */
    public boolean inPlaylistFolder(String path) {
        if (path == null || path.isEmpty()) return false;

        // Fully qualify the path - and strip out any url prefix.
        String fixed = fixPath(path, null);
        if (fixed == null) return false;
        String p = FileUrls.pathFromFileURL(fixed).toString();

        String checkdir = playlistDir();
        return checkdir != null && p.startsWith(checkdir);
    }

    /**
     * Perl: Slim::Utils::Misc::fixPath($file, $base) — the file URL of a file name, relative to $base
     * or absolute.
     */
    public String fixPath(String file, String base) {
        if (file == null) {
            return null;
        }

        String fixed;

        if (protocols.isURL(file)) {
            // Perl: URI->new($file); $uri->host('') for file URLs — Java URLs have an empty host already
            return file;
        }

        // sometimes a playlist parser would send us invalid data like html/xml code - skip it
        if (file.matches("(?s).*\\s*<.*>.*")) {
            return file;
        }

        if (FileUrls.isFileURL(base)) {
            base = FileUrls.pathFromFileURL(base).toString();
        }

        // the only kind of absolute file we like is one in
        // the music directory or the playlist directory...
        List<String> mediadirs = mediaDirs();
        String savedplaylistdir = playlistDir();

        if (mediadirs.stream().anyMatch(file::startsWith)) {

            fixed = file;

        } else if (savedplaylistdir != null && !savedplaylistdir.isEmpty() && file.startsWith(savedplaylistdir)) {

            fixed = file;

        } else if (base != null && !base.isEmpty()) {

            Path p = Path.of(file);
            if (p.isAbsolute()) {
                fixed = fixPath(file, null);
            } else {
                // rel2abs will convert ../../ paths correctly only for windows
                fixed = fixPath(Path.of(base).resolve(file).toString(), null);
            }

        } else {

            fixed = file;
        }

        // I hate Windows & HFS+.
        if (!FileUrls.isFileURL(fixed)) {
            // Perl: canonpath
            fixed = Path.of(fixed).toString();
        }

        if (FileUrls.isFileURL(fixed)) {
            return fixed;
        } else {
            return FileUrls.fileURLFromPath(Path.of(fixed));
        }
    }
}
