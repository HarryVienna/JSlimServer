package net.haraldkreuzer.jslimserver.core.firmware;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The firmware files of the server (Perl: dirsFor('Firmware') and dirsFor('updates') in one): the
 * {@code <model>.version} files and the images. They are part of the server — {@code src/main/resources/firmware},
 * on the class path and so also inside the jar).
 */
@Component
public class FirmwareFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(FirmwareFiles.class);

    /** Where the files are on the class path */
    static final String LOCATION = "classpath:/firmware/";

    /** A file name of the folder: no path, no hidden file */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private final Resource folder;

    /** The firmware of the server, from the class path */
    public FirmwareFiles(ResourceLoader loader) {
        this.folder = loader.getResource(LOCATION);
        LOGGER.info("Firmware from {}", folder.getDescription());
    }

    /** Where the files come from, for the log */
    public String location() {
        return folder.getDescription();
    }

    /** The lines of a text file of the folder (a .version file); empty if it is missing or unreadable */
    public Optional<List<String>> lines(String name) {
        return file(name).flatMap(resource -> {
            try (InputStream in = resource.getInputStream()) {
                return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
            } catch (IOException e) {
                LOGGER.warn("can't read {}: {}", resource.getDescription(), e.getMessage());
                return Optional.empty();
            }
        });
    }

    /** Perl: -r $file && -s $file — a readable file of the folder that is not empty */
    public Optional<Resource> file(String name) {
        if (name == null || !NAME.matcher(name).matches()) return Optional.empty();
        try {
            Resource resource = folder.createRelative(name);
            return resource.exists() && resource.isReadable() && resource.contentLength() > 0
                    ? Optional.of(resource) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
