package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A Random Mix as a URL, randomplay://track|contributor|album|year (Perl: Slim::Plugin::RandomPlay::ProtocolHandler):
 * nothing to stream — reaching it starts the mix (an alarm sound, a favorite). The query takes genres=a,b (the genres
 * of this mix by name) and dontContinue=1 (a one-off mix, Perl: randomplay disable after it).
 * <p>
 * Unlike Perl: Perl does not start a mix in the middle of a playlist while the track before still plays
 * (streamingSongIndex and playingSongDuration); here the mix starts when the playback reaches the URL.
 */
@Component
public class RandomMixProtocol implements ProtocolHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(RandomMixProtocol.class);

    public static final String SCHEME = "randomplay";

    private final RandomMix randomMix;

    public RandomMixProtocol(RandomMix randomMix) {
        this.randomMix = randomMix;
    }

    /** The URL of a mix of the kind (Perl: the alarm playlists of getAlarmPlaylists) */
    public static String url(MixType type) {
        return SCHEME + "://" + type.urlName();
    }

    @Override
    public Set<String> protocols() {
        return Set.of(SCHEME);
    }

    /** Perl: isRemote 0 */
    @Override
    public boolean isRemote() {
        return false;
    }

    /** Perl: overridePlayback — randomplay <type> genres:…, then randomplay disable for dontContinue */
    @Override
    public boolean overridePlayback(PlayerId playerId, String url, Double fadeIn) {
        URI uri = URI.create(url);
        Optional<MixType> type = MixType.ofUrlName(uri.getHost() != null ? uri.getHost() : "");
        if (type.isEmpty()) {
            LOGGER.warn("{}: no mix of the kind of {}", playerId, url);
            return true;
        }
        Map<String, String> query = query(uri.getRawQuery());
        Set<String> genres = query.containsKey("genres")
                ? new LinkedHashSet<>(Arrays.asList(query.get("genres").split(","))) : null;
        randomMix.startFromUrl(playerId, type.get(), genres, query.containsKey("dontContinue"), fadeIn);
        return true;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> params = new HashMap<>();
        if (raw == null) return params;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String key = URLDecoder.decode(eq >= 0 ? pair.substring(0, eq) : pair, StandardCharsets.UTF_8);
            String value = eq >= 0 ? URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8) : "";
            params.put(key, value);
        }
        return params;
    }
}
