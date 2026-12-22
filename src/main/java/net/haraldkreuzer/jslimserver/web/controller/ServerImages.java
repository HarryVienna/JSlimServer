package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.web.ImageSpec;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The images among the server's own files (resources folder web/: html/images/…, plugins/&lt;name&gt;/html/images/…)
 * in the size a client asks (Perl: Web::Graphics artworkRequest for a path of the skin), and the generic images a
 * route answers when it has no image (Perl: html/images/cover_&lt;spec&gt;.png, radio_&lt;spec&gt;.png).
 */
@Component
class ServerImages {

    static final String ROOT = "web/";
    static final int MAX_ENTRIES = 256;
    static final int MAX_DIMENSION = 4096;

    /** The resized images, by path and spec, bounded as an LRU cache */
    private final Map<String, Optional<ImageResize.Resized>> resized = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Optional<ImageResize.Resized>> eldest) {
                    return size() > MAX_ENTRIES;
                }
            });

    /** A path of the server's files that cannot leave the web folder */
    static boolean valid(String path) {
        return !path.contains("..") && !path.contains("\\") && !path.endsWith("/");
    }

    /**
     * The image file at a path resized by a spec
     *
     * @param path e.g. html/images/radio.png, a leading slash is allowed
     * @return empty if there is no such image
     */
    Optional<ImageResize.Resized> image(String path, ImageSpec spec) {
        String file = path.startsWith("/") ? path.substring(1) : path;
        if (!valid(file) || spec.width() > MAX_DIMENSION || spec.height() > MAX_DIMENSION) return Optional.empty();
        Resource original = new ClassPathResource(ROOT + file);
        if (!original.isReadable()) return Optional.empty();
        String key = file + "|" + spec.text();
        Optional<ImageResize.Resized> cached = resized.get(key);
        if (cached != null) return cached;
        Optional<ImageResize.Resized> rendered;
        try (InputStream in = original.getInputStream()) {
            rendered = Optional.ofNullable(ImageResize.resize(in.readAllBytes(), spec));
        } catch (IOException e) {
            rendered = Optional.empty();
        }
        resized.put(key, rendered);
        return rendered;
    }

    /**
     * Perl: "Invalid ID or no cover available, use generic CD image" — html/images/&lt;name&gt;.png in the size of the
     * spec, always png ($spec =~ s/\.\w+$/.png/)
     *
     * @param name cover, or radio for a remote entry
     */
    Optional<ImageResize.Resized> generic(String name, ImageSpec spec) {
        return image("html/images/" + name + ".png", spec.withExtension("png"));
    }
}
