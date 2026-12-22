package net.haraldkreuzer.jslimserver.core.playback;

/**
 * Result of opening the source of a song (Perl: $song->open — the songStreamController or the error).
 *
 * @param streamUrl the URL the player streams from, null if opening failed
 * @param error     a string token (e.g. PROBLEM_OPENING) if opening failed
 */
public record OpenResult(String streamUrl, String error) {

    public static OpenResult opened(String streamUrl) {
        return new OpenResult(streamUrl, null);
    }

    public static OpenResult failed(String error) {
        return new OpenResult(null, error);
    }

    public boolean isOpen() {
        return streamUrl != null;
    }
}
