package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.core.library.ArtworkCacheService;
import net.haraldkreuzer.jslimserver.core.library.artwork.Artwork;
import net.haraldkreuzer.jslimserver.core.library.entity.ArtworkCache;
import net.haraldkreuzer.jslimserver.core.player.CurrentImage;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.web.ImageSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The covers of the library (Perl: Slim::Web::Graphics artworkRequest for music/…): {@code /music/<coverid>/cover},
 * {@code cover.jpg}, {@code cover_41x41_m.png}, {@code cover_100xX.jpg} ({@link ImageSpec}). The image is the one the
 * scanner chose ({@link Artwork#image}); rendered sizes are kept in the artwork cache. Without an image the generic
 * one in the size asked: the radio for a remote entry (a negative id), else the cover.
 * <p>
 * {@code /music/current/cover…?player=<mac>} is the image of what the player plays now ({@link
 * PlayerQueries#currentImage}).
 */
@RestController
public class ArtworkController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ArtworkController.class);

    /** Perl: Web::HTTP — the player of a request without player parameter */
    private static final String PLAYER_COOKIE = "Squeezebox-player";

    private final Artwork artwork;
    private final ArtworkCacheService cache;
    private final ServerImages serverImages;
    private final ProxiedImages proxiedImages;
    private final PlayerQueries playerQueries;

    ArtworkController(Artwork artwork, ArtworkCacheService cache, ServerImages serverImages,
                      ProxiedImages proxiedImages, PlayerQueries playerQueries) {
        this.artwork = artwork;
        this.cache = cache;
        this.serverImages = serverImages;
        this.proxiedImages = proxiedImages;
        this.playerQueries = playerQueries;
    }

    @GetMapping("/music/{id}/cover")
    public ResponseEntity<byte[]> cover(@PathVariable String id,
                                        @RequestParam(required = false) String player,
                                        @CookieValue(name = PLAYER_COOKIE, required = false) String cookie) {
        return serve(id, "cover", player, cookie);
    }

    @GetMapping("/music/{id}/cover{suffix:.+}")
    public ResponseEntity<byte[]> cover(@PathVariable String id, @PathVariable String suffix,
                                        @RequestParam(required = false) String player,
                                        @CookieValue(name = PLAYER_COOKIE, required = false) String cookie) {
        return serve(id, "cover" + suffix, player, cookie);
    }

    private ResponseEntity<byte[]> serve(String id, String file, String player, String cookie) {
        ImageSpec spec = ImageSpec.parse(file);
        if (id.equals("current")) {
            String playerId = player != null ? player
                    : cookie != null ? URLDecoder.decode(cookie, StandardCharsets.UTF_8) : null;
            return current(currentImage(playerId), file, spec);
        }
        return cover(id, file, spec);
    }

    /**
     * The boundary where the player's id comes in: none named is any player (Perl: clientRandom); a name that is no
     * player id has no image
     */
    private CurrentImage currentImage(String playerId) {
        if (playerId == null) return playerQueries.currentImageOfAnyPlayer();
        if (!PlayerId.isValid(playerId)) return new CurrentImage.None(false);
        return playerQueries.currentImage(PlayerId.of(playerId));
    }

    /** Perl: /music/<coverid>/… — from the cache, else the image of the cover id resized and kept */
    private ResponseEntity<byte[]> cover(String id, String file, ImageSpec spec) {
        String key = id + "/" + file;
        Optional<ArtworkCache> kept = cache.get(key);
        if (kept.isPresent()) {
            return ImageResponses.image(kept.get().getData(), kept.get().getContentType(), ImageResponses.ONE_YEAR);
        }
        Optional<Artwork.CoverImage> image = artwork.image(id);
        if (image.isEmpty()) return ImageResponses.generic(serverImages.generic(id.startsWith("-") ? "radio" : "cover", spec));

        ImageResize.Resized resized;
        try {
            resized = ImageResize.resize(image.get().data(), spec);
        } catch (IOException | RuntimeException e) {
            resized = null;
        }
        if (resized == null) {
            LOGGER.warn("Artwork resize for {} failed ({})", key, image.get().source());
            return ImageResponses.failed();
        }
        if (resized.original()) {
            // Perl: the picture of the tag as it is (ONE_YEAR), the image file as it is ("pre-cached file", ONE_DAY)
            return ImageResponses.image(resized.data(), resized.contentType(),
                    image.get().embedded() ? ImageResponses.ONE_YEAR : ImageResponses.ONE_DAY);
        }
        try {
            cache.set(key, resized.contentType(), null, image.get().source(), resized.data());
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to cache artwork for {}: {}", key, e.getMessage());
        }
        return ImageResponses.image(resized.data(), resized.contentType(), ImageResponses.ONE_YEAR);
    }

    /**
     * Perl: the special case /music/current/cover.jpg — the cover of the track, the handler's image of a remote entry
     * (an external one through the proxy, one of the server's files resized), else the generic image.
     * Never kept by the client; the LMS lets it keep the rendered cover for a
     * year (the path of a cover id), though the image changes with the song.
     */
    private ResponseEntity<byte[]> current(CurrentImage image, String file, ImageSpec spec) {
        ResponseEntity<byte[]> answer = switch (image) {
            case CurrentImage.Cover cover -> cover(cover.coverId(), file, spec);
            case CurrentImage.Remote remote when remote.image().matches("(?i)^https?:.*") ->
                    proxiedImages.image(remote.image(), file);
            case CurrentImage.Remote remote -> serverImages.image(remote.image(), spec)
                    .map(resized -> ImageResponses.image(resized.data(), resized.contentType(), ImageResponses.ONE_DAY))
                    .orElseGet(() -> ImageResponses.generic(serverImages.generic("radio", spec)));
            case CurrentImage.None none -> ImageResponses.generic(serverImages.generic(none.remote() ? "radio" : "cover", spec));
        };
        return ImageResponses.notKept(answer);
    }
}
