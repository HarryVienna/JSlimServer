package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibraryNames;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.randommix.MixType;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The LMS commands of Random Mix (Perl: Slim::Plugin::RandomPlay::Plugin cliRequest, cliIsActive, chooseGenre,
 * genreSelectAllOrNone). The mix is the core's (core.randommix RandomMix); here only the LMS names and parameters.
 */
@Component
public class RandomMixRequests implements CommandRegistrar {

    /** Perl: %mixTypeMap with the internal names — "try mapping CLI plural values on singular values" */
    private static final Map<String, MixType> MODES = Map.of(
            "tracks", MixType.TRACK, "track", MixType.TRACK,
            "contributors", MixType.CONTRIBUTOR, "artists", MixType.CONTRIBUTOR, "contributor", MixType.CONTRIBUTOR,
            "albums", MixType.ALBUM, "album", MixType.ALBUM,
            "year", MixType.YEAR);

    private final RandomMix randomMix;
    private final LibraryNames libraryNames;

    public RandomMixRequests(RandomMix randomMix, LibraryNames libraryNames) {
        this.randomMix = randomMix;
        this.libraryNames = libraryNames;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("randomplay", "_mode"), 1, 0, 1, this::randomplay);
        registry.addDispatch(List.of("randomplayisactive"), 1, 1, 0, this::isActive);
        registry.addDispatch(List.of("randomplaychoosegenre", "_genre", "_value"), 1, 0, 0, this::chooseGenre);
        registry.addDispatch(List.of("randomplaygenreselectall", "_value"), 1, 0, 0, this::chooseAllGenres);
    }

    /**
     * ['randomplay', _mode] — tracks, albums, contributors/artists, year start a mix, disable ends it; the tags
     * genres: (names, comma separated, URI-escaped) or genre_id: choose the genres of this mix
     */
    public void randomplay(Request request) {
        PlayerId player = request.getPlayerId();
        String mode = request.getParam("_mode");
        if (player == null || mode == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        if (mode.equals("disable")) {
            // nothing to do here unless a mix is going on
            randomMix.stop(player);
            request.setStatus(RequestStatus.DONE);
            return;
        }
        MixType type = MODES.get(mode);
        if (type == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        randomMix.start(player, type, genres(request), null);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: include_genres from genres: (uri_unescape, split /,/) or the name of genre_id:; null: the setting */
    private Set<String> genres(Request request) {
        String names = request.getParam("genres");
        if (PerlUtils.isTrue(names)) {
            return new LinkedHashSet<>(Arrays.asList(FileUrls.unescape(names).split(",")));
        }
        String genreId = request.getParam("genre_id");
        if (PerlUtils.isTrue(genreId)) {
            return PerlUtils.id(genreId).map(id -> libraryNames.genres(List.of(id))).filter(found -> !found.isEmpty())
                    .map(Set::copyOf).orElse(null);
        }
        return null;
    }

    /** ['randomplayisactive'] — the kind of the mix that goes on (Perl: pluginData('type')), empty if none */
    public void isActive(Request request) {
        PlayerId player = request.getPlayerId();
        String type = player != null ? randomMix.active(player).map(MixType::urlName).orElse("") : "";
        request.addResult("_randomplayisactive", type);
        request.setStatus(RequestStatus.DONE);
    }

    /** ['randomplaychoosegenre', _genre, _value] — 1 takes the genre into the mixes, 0 leaves it out */
    public void chooseGenre(Request request) {
        String genre = request.getParam("_genre");
        if (genre == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        randomMix.chooseGenre(genre, PerlUtils.isTrue(request.getParam("_value")));
        request.setStatus(RequestStatus.DONE);
    }

    /** ['randomplaygenreselectall', _value] — 1 takes all genres, 0 none */
    public void chooseAllGenres(Request request) {
        randomMix.chooseAllGenres(PerlUtils.isTrue(request.getParam("_value")));
        request.setStatus(RequestStatus.DONE);
    }
}
