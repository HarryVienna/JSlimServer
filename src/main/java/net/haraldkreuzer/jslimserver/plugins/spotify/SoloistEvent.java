package net.haraldkreuzer.jslimserver.plugins.spotify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Typed domain events received from the local Spotify Soloist WebSocket API (verified against Soloist 2.0.0.28).
 */
public sealed interface SoloistEvent {

    Logger LOGGER = LoggerFactory.getLogger(SoloistEvent.class);
    JsonMapper MAPPER = JsonMapper.builder().build();

    enum Status {
        PLAYING,
        PAUSED,
        BUFFERING,
        STOPPED,
        UNKNOWN;

        static Status fromJson(String value) {
            if (value == null) return UNKNOWN;
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "playing" -> PLAYING;
                case "paused" -> PAUSED;
                case "buffering" -> BUFFERING;
                case "stopped" -> STOPPED;
                default -> UNKNOWN;
            };
        }
    }

    /** Repeat mode reported by Soloist in {@code options.repeat}. */
    enum RepeatMode {
        OFF,
        CONTEXT,
        TRACK;

        static RepeatMode fromJson(String value) {
            if (value == null) return OFF;
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "context" -> CONTEXT;
                case "track" -> TRACK;
                default -> OFF;
            };
        }
    }

    /** Playback options sent by {@code playback_state} and {@code options_changed}. */
    record Options(boolean shuffle, RepeatMode repeat) {
    }

    /** Metadata of the active Spotify track extracted from {@code item.decorations}. */
    record TrackInfo(String uri, String title, String artist, String album, String coverUrl, long durationMs) {

        public double durationSeconds() {
            return durationMs > 0 ? durationMs / 1000.0 : 0.0;
        }
    }

    /** Metadata of the active Spotify container context (playlist, album, show, artist) extracted from {@code context}. */
    record ContextInfo(String uri, String type, String name, String coverUrl) {
    }

    /** Playback timeline anchor sent by {@code playback_state} and {@code position_sync}. */
    record Position(long positionMs, long timestampMs, double speed) {
    }

    record AuthState(boolean loggedIn, boolean active, String deviceName) implements SoloistEvent {
    }

    record DeviceChanged(boolean active, String deviceName) implements SoloistEvent {
    }

    record TrackChanged(TrackInfo track) implements SoloistEvent {
    }

    record ContextChanged(ContextInfo context) implements SoloistEvent {
    }

    record PlaybackChanged(Status status) implements SoloistEvent {
    }

    record OptionsChanged(Options options) implements SoloistEvent {
    }

    record PlaybackState(Status status, TrackInfo track, ContextInfo context, Position position, Integer volume,
                         boolean active, boolean canSeek, Options options) implements SoloistEvent {
        PlaybackState(Status status, TrackInfo track, ContextInfo context, Position position, Integer volume,
                      boolean active, boolean canSeek) {
            this(status, track, context, position, volume, active, canSeek, null);
        }

        PlaybackState(Status status, TrackInfo track, Position position, Integer volume, boolean active,
                      boolean canSeek) {
            this(status, track, null, position, volume, active, canSeek, null);
        }
    }

    record PositionSync(Position position) implements SoloistEvent {
    }

    record VolumeChanged(int volume) implements SoloistEvent {
    }

    record CommandResult(String command) implements SoloistEvent {
    }

    record Error(String message) implements SoloistEvent {
    }

    /** Known or future informational events that do not affect playback state (e.g. {@code queue_changed}). */
    record Ignored(String type) implements SoloistEvent {
    }

    /**
     * Parses a single JSON message from the Soloist WebSocket server.
     *
     * @return the typed event, or empty if the message is not valid JSON or lacks a {@code type} field
     */
    static Optional<SoloistEvent> parse(String json) {
        if (json == null || json.isBlank()) return Optional.empty();
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JacksonException e) {
            LOGGER.warn("Ignoring malformed Soloist JSON message: {}", e.getMessage());
            return Optional.empty();
        }
        if (root == null || !root.isObject()) return Optional.empty();
        String type = text(root, "type");
        if (type == null || type.isEmpty()) return Optional.empty();

        return Optional.of(switch (type) {
            case "auth_state" -> new AuthState(
                    root.path("logged_in").asBoolean(false),
                    root.path("is_active").asBoolean(false),
                    text(root, "device_name"));
            case "device_changed" -> new DeviceChanged(
                    root.path("is_active").asBoolean(false),
                    text(root, "device_name"));
            case "track_changed" -> new TrackChanged(parseTrack(root.path("item")));
            case "context_changed" -> new ContextChanged(parseContext(root.path("context")));
            case "playback_changed" -> new PlaybackChanged(Status.fromJson(text(root, "status")));
            case "options_changed" -> new OptionsChanged(parseOptions(root.path("options")));
            case "playback_state" -> parsePlaybackState(root);
            case "position_sync" -> new PositionSync(parsePosition(root.path("position")));
            case "volume_changed" -> new VolumeChanged(clampVolume(root.path("volume").asInt(0)));
            case "command_result" -> new CommandResult(text(root, "command"));
            case "error" -> new Error(text(root, "message"));
            default -> new Ignored(type);
        });
    }

    private static PlaybackState parsePlaybackState(JsonNode root) {
        Status status = Status.fromJson(text(root, "status"));
        TrackInfo track = parseTrack(root.path("item"));
        ContextInfo context = parseContext(root.path("context"));
        Position position = parsePosition(root.path("position"));
        Integer volume = root.has("volume") && root.get("volume").isNumber()
                ? clampVolume(root.get("volume").asInt())
                : null;
        boolean active = root.path("is_active").asBoolean(false);
        JsonNode actions = root.path("available_actions");
        boolean canSeek = !actions.isObject() || actions.has("seek");
        Options options = parseOptions(root.path("options"));
        return new PlaybackState(status, track, context, position, volume, active, canSeek, options);
    }

    private static Options parseOptions(JsonNode options) {
        if (options == null || !options.isObject()) return null;
        boolean shuffle = options.path("shuffle").asBoolean(false);
        RepeatMode repeat = RepeatMode.fromJson(text(options, "repeat"));
        return new Options(shuffle, repeat);
    }

    private static ContextInfo parseContext(JsonNode context) {
        if (context == null || !context.isObject()) return null;
        String uri = text(context, "uri");
        if (uri == null || uri.isBlank()) return null;
        String type = text(context, "entity_type");
        JsonNode decorations = context.path("decorations");
        String name = text(decorations.path("identity"), "name");
        String coverUrl = parseCoverUrl(decorations.path("visual_identity").path("cover"));
        return new ContextInfo(uri, type, name, coverUrl);
    }

    private static TrackInfo parseTrack(JsonNode item) {
        if (item == null || !item.isObject()) return null;
        String uri = text(item, "uri");
        JsonNode decorations = item.path("decorations");
        String title = text(decorations.path("identity"), "name");
        String album = text(decorations.path("parent").path("entity").path("decorations").path("identity"), "name");
        String artist = parseArtists(decorations.path("creators"));
        String coverUrl = parseCoverUrl(decorations.path("visual_identity").path("cover"));
        long durationMs = Math.max(0L, decorations.path("playback").path("duration_ms").asLong(0L));
        if (uri == null && title == null) return null;
        return new TrackInfo(uri, title, artist, album, coverUrl, durationMs);
    }

    private static String parseArtists(JsonNode creators) {
        if (!creators.isArray() || creators.isEmpty()) return null;
        List<String> names = new ArrayList<>();
        for (JsonNode creator : creators) {
            String name = text(creator.path("entity").path("decorations").path("identity"), "name");
            if (name != null && !name.isBlank()) names.add(name);
        }
        return names.isEmpty() ? null : String.join(", ", names);
    }

    private static String parseCoverUrl(JsonNode covers) {
        if (!covers.isArray() || covers.isEmpty()) return null;
        for (String preferred : List.of("large", "xlarge", "default", "small")) {
            for (JsonNode entry : covers) {
                if (preferred.equalsIgnoreCase(text(entry, "size"))) {
                    String url = text(entry, "url");
                    if (url != null && !url.isBlank()) return url;
                }
            }
        }
        for (JsonNode entry : covers) {
            String url = text(entry, "url");
            if (url != null && !url.isBlank()) return url;
        }
        return null;
    }

    private static Position parsePosition(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        long posMs = Math.max(0L, node.path("position_ms").asLong(0L));
        long tsMs = Math.max(0L, node.path("timestamp_ms").asLong(0L));
        double speed = node.path("speed").asDouble(0.0);
        return new Position(posMs, tsMs, speed);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) return null;
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        String s = value.asString();
        return s != null && !s.isEmpty() ? s : null;
    }

    private static int clampVolume(int volume) {
        return Math.max(0, Math.min(100, volume));
    }
}
