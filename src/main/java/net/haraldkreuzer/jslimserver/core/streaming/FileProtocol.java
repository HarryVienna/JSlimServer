package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Set;

/** A file of the library (Perl: Slim::Player::Protocols::File); /stream reads it for the player */
@Component
public class FileProtocol implements ProtocolHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(FileProtocol.class);

    @Override
    public Set<String> protocols() {
        return Set.of("file");
    }

    @Override
    public boolean isRemote() {
        return false;
    }

    @Override
    public boolean isLocal() {
        return true;
    }

    /** Perl: Slim::Utils::Misc::pathFromFileURL — the URL keeps the raw file name bytes (cp1252 on Windows) */
    public static Path path(String url) {
        try {
            return FileUrls.pathFromFileURL(url);
        } catch (Exception e) {
            LOGGER.warn("Could not parse URL as URI, treating as path: {}", url);
            return Path.of(url);
        }
    }
}
