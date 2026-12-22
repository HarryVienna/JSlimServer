package net.haraldkreuzer.jslimserver.core.library.artwork;

import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.format.FileFormats;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.streaming.FileProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;

/** The covers of the library: the image of a cover id. Which cover a track has is found by the scan (TrackCovers). */
@Component
public class Artwork {

    private static final Logger LOGGER = LoggerFactory.getLogger(Artwork.class);

    /** Perl: a cover id is 8 hex digits (Web::Graphics: $id =~ /^[0-9a-f]{8}$/) */
    private static final Pattern COVER_ID = Pattern.compile("^[0-9a-f]{8}$");

    /**
     * The original image of a cover
     *
     * @param data     the bytes of the image
     * @param embedded the picture in the tag of the audio file, else the image file of its folder
     * @param source   where it is: the image file, or the audio file of an embedded picture
     */
    public record CoverImage(byte[] data, boolean embedded, String source) {
    }

    private final TrackRepository tracks;

    public Artwork(TrackRepository tracks) {
        this.tracks = tracks;
    }

    /**
     * Perl: Web::Graphics artworkRequest, "SELECT url, cover FROM tracks WHERE coverid = ?" — the image the scanner
     * chose for the cover id (tracks.cover): the picture in the audio file if cover is its size, else the image file.
     * Empty for an unknown id, a track without cover or a file that cannot be read.
     */
    @Transactional(readOnly = true)
    public Optional<CoverImage> image(String coverId) {
        if (coverId == null || !COVER_ID.matcher(coverId).matches()) return Optional.empty();
        return tracks.findFirstByCoverid(coverId).filter(track -> track.getCover() != null).flatMap(Artwork::read);
    }

    private static Optional<CoverImage> read(Track track) {
        String cover = track.getCover();
        try {
            if (cover.matches("^\\d+$")) {
                // the size of the embedded picture: from the tag of the audio file (a cue track: the file it plays)
                String url = track.getUrl();
                int hash = url.indexOf('#');
                Path audio = FileProtocol.path(hash >= 0 ? url.substring(0, hash) : url);
                return FileFormats.cover(audio, ContentTypes.typeFromSuffix(audio.getFileName().toString()))
                        .flatMap(picture -> picture.data())
                        .map(data -> new CoverImage(data, true, audio.toString()));
            }
            Path file = Path.of(cover);
            return Optional.of(new CoverImage(Files.readAllBytes(file), false, file.toString()));
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Cover {} of track {} cannot be read: {}", cover, track.getId(), e.toString());
            return Optional.empty();
        }
    }
}
