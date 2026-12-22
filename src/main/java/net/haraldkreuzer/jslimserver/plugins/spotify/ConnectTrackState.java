package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.plugins.spotify.SoloistEvent.ContextInfo;
import net.haraldkreuzer.jslimserver.plugins.spotify.SoloistEvent.Position;
import net.haraldkreuzer.jslimserver.plugins.spotify.SoloistEvent.Status;
import net.haraldkreuzer.jslimserver.plugins.spotify.SoloistEvent.TrackInfo;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Immutable playback snapshot of one Spotify Connect session, updated purely from {@link SoloistEvent}s.
 * Interpolates elapsed track time while playing and freezes it when paused, buffering or stopped.
 */
public record ConnectTrackState(
        boolean loggedIn,
        boolean active,
        String deviceName,
        Status status,
        TrackInfo track,
        ContextInfo context,
        long positionMs,
        Instant positionAnchor,
        double speed,
        boolean canSeek) {

    /** Maximum clock skew tolerated when anchoring on Soloist's own {@code timestamp_ms}. */
    private static final long MAX_TIMESTAMP_SKEW_MS = 60_000L;

    public static ConnectTrackState empty() {
        return new ConnectTrackState(false, false, null, Status.STOPPED, null, null, 0L, Instant.EPOCH, 0.0, true);
    }

    /**
     * Returns the new immutable state after applying a {@link SoloistEvent} at {@code now}.
     * <p>
     * Spotify broadcasts account-wide playback updates to all logged-in Soloist instances with
     * {@code is_active: false}. While this device is inactive, foreign track, playback and position events
     * are ignored and {@code status} remains {@link Status#STOPPED}, so neither covers leak across players
     * nor does switching back to this player miss a {@code STOPPED -> PLAYING} transition.
     */
    public ConnectTrackState apply(SoloistEvent event, Instant now) {
        return switch (event) {
            case SoloistEvent.AuthState e -> e.active()
                    ? new ConnectTrackState(
                            e.loggedIn(), true, coalesce(e.deviceName(), deviceName),
                            status, track, context, positionMs, positionAnchor, speed, canSeek)
                    : deactivated(e.loggedIn(), e.deviceName(), now);

            case SoloistEvent.DeviceChanged e -> e.active()
                    ? new ConnectTrackState(
                            loggedIn, true, coalesce(e.deviceName(), deviceName),
                            status, track, context, positionMs, positionAnchor, speed, canSeek)
                    : deactivated(loggedIn, e.deviceName(), now);

            case SoloistEvent.TrackChanged e -> {
                if (!active) yield this;
                yield new ConnectTrackState(
                        loggedIn, true, deviceName, status, e.track(), context, 0L, now,
                        status == Status.PLAYING ? 1.0 : 0.0, canSeek);
            }

            case SoloistEvent.ContextChanged e -> {
                if (!active) yield this;
                yield new ConnectTrackState(
                        loggedIn, true, deviceName, status, track, e.context(),
                        positionMs, positionAnchor, speed, canSeek);
            }

            case SoloistEvent.PlaybackChanged e -> {
                if (!active) yield this;
                long current = currentPositionMs(now);
                double nextSpeed = e.status() == Status.PLAYING ? 1.0 : 0.0;
                yield new ConnectTrackState(
                        loggedIn, true, deviceName, e.status(), track, context, current, now, nextSpeed, canSeek);
            }

            case SoloistEvent.PlaybackState e -> {
                if (!e.active()) yield deactivated(loggedIn, deviceName, now);
                TrackInfo nextTrack = e.track() != null ? e.track() : track;
                ContextInfo nextContext = e.context();
                long nextPos = e.position() != null ? e.position().positionMs() : positionMs;
                Instant nextAnchor = anchorOf(e.position(), now);
                double nextSpeed = e.position() != null
                        ? e.position().speed()
                        : (e.status() == Status.PLAYING ? 1.0 : 0.0);
                yield new ConnectTrackState(
                        true, true, deviceName, e.status(), nextTrack, nextContext,
                        nextPos, nextAnchor, nextSpeed, e.canSeek());
            }

            case SoloistEvent.PositionSync e -> {
                if (!active || e.position() == null) yield this;
                yield new ConnectTrackState(
                        loggedIn, true, deviceName, status, track, context,
                        e.position().positionMs(), anchorOf(e.position(), now), e.position().speed(), canSeek);
            }

            case SoloistEvent.VolumeChanged _, SoloistEvent.OptionsChanged _, SoloistEvent.CommandResult _,
                    SoloistEvent.Error _, SoloistEvent.Ignored _ -> this;
        };
    }

    private ConnectTrackState deactivated(boolean nextLoggedIn, String nextDeviceName, Instant now) {
        long frozen = active ? currentPositionMs(now) : positionMs;
        Instant nextAnchor = active ? now : positionAnchor;
        return new ConnectTrackState(
                nextLoggedIn, false, coalesce(nextDeviceName, deviceName),
                Status.STOPPED, track, context, frozen, nextAnchor, 0.0, canSeek);
    }

    /** Current interpolated position in milliseconds at {@code now}, clamped to track duration when known. */
    public long currentPositionMs(Instant now) {
        long base = Math.max(0L, positionMs);
        long computed = base;
        if (status == Status.PLAYING && speed > 0.0 && positionAnchor != null && now.isAfter(positionAnchor)) {
            long deltaMs = Duration.between(positionAnchor, now).toMillis();
            computed = base + Math.round(deltaMs * speed);
        }
        long duration = track != null ? track.durationMs() : 0L;
        if (duration > 0L) {
            computed = Math.min(computed, duration);
        }
        return Math.max(0L, computed);
    }

    /** Current interpolated position in seconds at {@code now}. */
    public double currentElapsedSeconds(Instant now) {
        return currentPositionMs(now) / 1000.0;
    }

    /** Maps the current track state to core's {@link ExternalPlaybackState}, or empty if no track is known. */
    public Optional<ExternalPlaybackState> toExternalPlaybackState(Instant now) {
        if (track == null) return Optional.empty();
        return Optional.of(new ExternalPlaybackState(currentElapsedSeconds(now), track.durationSeconds(), canSeek));
    }

    /** Maps the current track metadata to core's {@link RemoteMetadata}, or empty if no track is known. */
    public Optional<RemoteMetadata> toRemoteMetadata() {
        if (track == null) return Optional.empty();
        return Optional.of(new RemoteMetadata(
                track.artist(), track.title(), track.album(), track.coverUrl(), "Spotify Connect", null));
    }

    /**
     * Player-independent Spotify URI to store when saving the current stream as a favorite or preset: prefers a
     * directly playable playlist/album/track/episode context (with track cover fallback when Spotify sends no context
     * cover), otherwise falls back to the playing track or episode URI. Non-playable contexts such as Liked Songs
     * ({@code spotify:user:...:collection}), artist radios or podcast shows fall back to the playing item.
     */
    public Optional<ProtocolHandler.Bookmark> toBookmark() {
        if (isPlayableContext(context)) {
            String title = coalesce(context.name(), track != null ? coalesce(track.title(), context.uri()) : context.uri());
            String cover = coalesce(context.coverUrl(), track != null ? track.coverUrl() : null);
            return Optional.of(new ProtocolHandler.Bookmark(context.uri(), title, cover));
        }
        if (track != null && isPlayableItemUri(track.uri())) {
            return Optional.of(new ProtocolHandler.Bookmark(track.uri(), coalesce(track.title(), track.uri()), track.coverUrl()));
        }
        return Optional.empty();
    }

    private static boolean isPlayableContext(ContextInfo context) {
        if (context == null || context.uri() == null || context.uri().isBlank()) return false;
        String uri = context.uri();
        return uri.startsWith("spotify:playlist:")
                || uri.startsWith("spotify:album:")
                || uri.startsWith("spotify:track:")
                || uri.startsWith("spotify:episode:")
                || (uri.startsWith("spotify:user:") && uri.contains(":playlist:"));
    }

    private static boolean isPlayableItemUri(String uri) {
        return uri != null && (uri.startsWith("spotify:track:") || uri.startsWith("spotify:episode:"));
    }

    private static Instant anchorOf(Position position, Instant now) {
        if (position == null || position.timestampMs() <= 0L) return now;
        if (Math.abs(now.toEpochMilli() - position.timestampMs()) <= MAX_TIMESTAMP_SKEW_MS) {
            return Instant.ofEpochMilli(position.timestampMs());
        }
        return now;
    }

    private static String coalesce(String preferred, String fallback) {
        return preferred != null && !preferred.isBlank() ? preferred : fallback;
    }
}
