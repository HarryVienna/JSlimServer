package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.core.streaming.SourceException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * {@link ProtocolHandler} for {@code spotifyconnect://<playerId>} streams: opens the per-player PipeWire raw PCM
 * capture stream directly, provides live track metadata and timeline state, and delegates Skip/Seek commands back
 * to the player's {@link SoloistSession}.
 */
@Component
@ConditionalOnPlugin(value = SpotifyPlugin.ID, enabledByDefault = SpotifyPlugin.ENABLED_BY_DEFAULT)
public class SpotifyProtocol implements ProtocolHandler {

    public static final String PROTOCOL = "spotifyconnect";
    private static final String PREFIX = PROTOCOL + "://";

    private final SoloistManager manager;

    public SpotifyProtocol(SoloistManager manager) {
        this.manager = manager;
    }

    public static String url(PlayerId playerId) {
        return PREFIX + playerId.value();
    }

    public static Optional<PlayerId> playerIdOf(String url) {
        if (url == null || !url.startsWith(PREFIX)) return Optional.empty();
        String raw = url.substring(PREFIX.length());
        return raw.isBlank() ? Optional.empty() : Optional.of(PlayerId.of(raw));
    }

    @Override
    public Set<String> protocols() {
        return Set.of(PROTOCOL);
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public Optional<RemoteStream> openStream(String url, Consumer<String> titleListener) throws SourceException {
        SoloistSession session = sessionFor(url)
                .orElseThrow(() -> new SourceException("PROBLEM_OPENING", "No active Spotify Connect session for " + url));
        try {
            return Optional.of(session.openStream(url));
        } catch (IOException e) {
            throw new SourceException("PROBLEM_CONNECTING", "Cannot open Spotify Connect audio stream: " + e.getMessage());
        }
    }

    @Override
    public Optional<RemoteMetadata> metadata(RemoteMetadata.Source source) {
        return sessionFor(source.url()).flatMap(SoloistSession::remoteMetadata);
    }

    @Override
    public Optional<Bookmark> bookmark(String url) {
        return sessionFor(url).flatMap(SoloistSession::bookmark);
    }

    @Override
    public Optional<ExternalPlaybackState> playbackState(String url) {
        return sessionFor(url).flatMap(SoloistSession::externalPlaybackState);
    }

    @Override
    public boolean handleSkip(PlayerId playerId, String url, int direction) {
        Optional<SoloistSession> session = sessionFor(url).or(() -> manager.session(playerId));
        if (session.isEmpty()) return false;
        if (direction > 0) {
            session.get().skipNext();
        } else if (direction < 0) {
            session.get().skipPrev();
        } else {
            session.get().seekMs(0L);
        }
        return true;
    }

    @Override
    public boolean handleSeek(PlayerId playerId, String url, double seconds, boolean relative) {
        Optional<SoloistSession> session = sessionFor(url).or(() -> manager.session(playerId));
        if (session.isEmpty()) return false;
        if (relative) {
            session.get().seekRelativeSeconds(seconds);
        } else {
            session.get().seekMs(Math.max(0L, Math.round(seconds * 1000.0)));
        }
        return true;
    }

    private Optional<SoloistSession> sessionFor(String url) {
        return playerIdOf(url).flatMap(manager::session);
    }
}
