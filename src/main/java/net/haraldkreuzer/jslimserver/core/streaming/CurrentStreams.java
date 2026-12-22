package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What /stream serves each player next: set in the player's mailbox when the engine opens a song, read by the audio
 * HTTP endpoint when the player connects (Perl: the songStreamController of the streaming song).
 */
@Component
public class CurrentStreams {

    private final Map<PlayerId, StreamSource> sources = new ConcurrentHashMap<>();

    public void set(PlayerId player, StreamSource source) {
        sources.put(player, source);
    }

    /** null if nothing was opened for the player */
    public StreamSource get(PlayerId player) {
        return sources.get(player);
    }

    public void remove(PlayerId player) {
        sources.remove(player);
    }

    @EventListener
    public void onForgotten(PlayerEvent.Forgotten event) {
        remove(event.playerId());
    }
}
