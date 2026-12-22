package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a URL is (Perl: the URL helpers of Slim::Music::Info that ask the protocol table): its content type, whether it
 * is a file of the library or a CUE track, its file name and plain title. Whether a string is a URL, and a remote one,
 * the protocol table knows ({@link ProtocolHandlers}, also the protocols of plugins and tone://); the helpers that need
 * no table stay in {@link FileUrls}.
 */
@Component
public class MediaUrls {

    private static final Pattern FRAGMENT = Pattern.compile("([\\d.]+)-([\\d.]+)");

    private final ProtocolHandlers protocols;

    public MediaUrls(ProtocolHandlers protocols) {
        this.protocols = protocols;
    }

    /**
     * Perl: Slim::Music::Info::typeFromPath($fullpath) — content type of a file path or URL:
     * protocol prefix (playlist: …), suffix, and "dir" for an existing directory.
     * TODO Perl: the protocol handlers' getFormatForURL
     */
    public String typeFromPath(String fullpath) {
        if (fullpath == null || fullpath.isEmpty()) return "unk";
        String filepath = FileUrls.isFileURL(fullpath) ? FileUrls.pathFromFileURL(fullpath).toString() : fullpath;

        String type = ContentTypes.typeFromProtocol(fullpath).orElseGet(() -> {
            String anchorlessPath = FileUrls.stripAnchorFromURL(fullpath);
            // strip any parameters trailing url to allow types to be inferred from url ending
            if (protocols.isRemoteURL(anchorlessPath) && anchorlessPath.contains("?")) {
                anchorlessPath = anchorlessPath.substring(0, anchorlessPath.lastIndexOf('?'));
            }
            return ContentTypes.typeFromSuffix(anchorlessPath);
        });

        // sanity check for folders
        return isDirectory(filepath) ? "dir" : type;
    }

    private boolean isDirectory(String filepath) {
        try {
            return !protocols.isURL(filepath) && Files.isDirectory(Path.of(filepath));
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /** Perl: Slim::Music::Info::isCUE($pathOrObj) — content type cue (or fec) */
    public boolean isCUE(String pathOrUrl) {
        return pathOrUrl != null && ContentTypes.isCUE(typeFromPath(pathOrUrl));
    }

    /** Perl: Slim::Music::Info::isFragment($fullpath) — a URL with an anchor "#start-end" (CUE track) */
    public boolean isFragment(String fullpath) {
        if (!protocols.isURL(fullpath)) return false;
        String anchor = FileUrls.anchorFromURL(fullpath);
        return anchor != null && !anchor.isEmpty() && FRAGMENT.matcher(anchor).find();
    }

    /**
     * Perl: Slim::Music::Info::isFile($url) — a readable file with a suffix of types.conf.
     * Unlike Perl: Perl caches the result per URL (%isFile); Java checks every time.
     */
    public boolean isFile(String url) {
        if (url == null) return false;

        String fullpath = FileUrls.isFileURL(url) ? FileUrls.pathFromFileURL(url).toString() : url;

        if (protocols.isURL(fullpath)) return false;

        // check against types.conf
        int dot = fullpath.lastIndexOf('.');
        if (dot < 0 || !ContentTypes.knownSuffix(fullpath.substring(dot + 1).toLowerCase(Locale.ROOT))) return false;

        try {
            Path p = Path.of(fullpath);
            return Files.isRegularFile(p) && Files.isReadable(p);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /**
     * Perl: Slim::Music::Info::fileName($j) — the last path element of a file path or file URL;
     * remote URLs are only unescaped.
     */
    public String fileName(String j) {
        if (j == null) return null;
        String path = FileUrls.isFileURL(j) ? FileUrls.pathFromFileURL(j).toString() : j;
        return protocols.isRemoteURL(path) ? FileUrls.unescape(path) : FileUrls.lastPathElement(path);
    }

    /** Perl: Slim::Music::Info::plainTitle($file, $type) — the file name without suffix, _ as blank */
    public String plainTitle(String file, String type) {
        String title;

        if (protocols.isRemoteURL(file)) {
            title = FileUrls.unescape(file);
        } else {
            title = fileName(file);

            // directories don't get the suffixes
            if (title != null && !title.isEmpty() && !"dir".equals(type)) {
                title = title.replaceFirst("\\.[^. ]+$", "");
            }
        }

        if (title != null && !title.isEmpty()) {
            title = title.replace('_', ' ');
        }

        return title;
    }
}
