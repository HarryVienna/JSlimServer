package net.haraldkreuzer.jslimserver.plugins.spotify;

import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON command payloads for the local Spotify Soloist WebSocket API.
 */
public final class SoloistCommand {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private SoloistCommand() {
    }

    public static String play() {
        return command("play", Map.of());
    }

    public static String play(String uri) {
        return command("play", Map.of("uri", uri));
    }

    public static String pause() {
        return command("pause", Map.of());
    }

    public static String skipNext() {
        return command("skip_next", Map.of());
    }

    public static String skipPrev() {
        return command("skip_prev", Map.of());
    }

    public static String setVolume(int volume) {
        return command("set_volume", Map.of("volume", Math.max(0, Math.min(100, volume))));
    }

    public static String setShuffle(boolean enabled) {
        return command("set_shuffle", Map.of("enabled", enabled));
    }

    public static String setRepeatContext(boolean enabled) {
        return command("set_repeat_context", Map.of("enabled", enabled));
    }

    public static String setRepeatTrack(boolean enabled) {
        return command("set_repeat_track", Map.of("enabled", enabled));
    }

    public static String seek(long positionMs) {
        return command("seek", Map.of("position_ms", Math.max(0L, positionMs)));
    }

    private static String command(String name, Map<String, Object> extra) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "command");
        payload.put("command", name);
        payload.putAll(extra);
        return MAPPER.writeValueAsString(payload);
    }
}
