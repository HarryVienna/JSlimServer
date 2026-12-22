package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

/**
 * {@link ProtocolHandler} for player-independent Spotify URIs ({@code spotify:playlist:...}, {@code spotify:album:...},
 * {@code spotify:track:...}, {@code spotify:episode:...}) stored as favorites, presets or alarm sounds.
 * <p>
 * Like {@code randomplay://}, nothing is streamed directly for the URI itself ({@link #isRemote()} is {@code false}):
 * {@link #overridePlayback} asks the triggering player's Soloist instance to activate and play the URI, after which
 * the normal {@code spotifyconnect://<playerId>} live stream takes over.
 */
@Component
@ConditionalOnPlugin(value = SpotifyPlugin.ID, enabledByDefault = SpotifyPlugin.ENABLED_BY_DEFAULT)
public class SpotifyUriProtocol implements ProtocolHandler {

    public static final String SCHEME = "spotify";
    private static final String PREFIX = SCHEME + ":";

    private final SoloistManager manager;

    public SpotifyUriProtocol(SoloistManager manager) {
        this.manager = manager;
    }

    public static boolean isSpotifyUri(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    @Override
    public Set<String> protocols() {
        return Set.of(SCHEME);
    }

    @Override
    public boolean isRemote() {
        return false;
    }

    @Override
    public boolean overridePlayback(PlayerId playerId, String url, Double fadeIn) {
        manager.playUri(playerId, url, fadeIn);
        return true;
    }
}
