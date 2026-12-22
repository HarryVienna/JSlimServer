package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The playback's domain events as Perl's notifications (playlist newsong, stop, pause, open — Jive players go to Now
 * Playing on them). Runs in the player's mailbox, where the engine publishes. The display of the players with a
 * screen follows the events in core.screen NowPlaying, the popups in core.screen PlaybackMessages.
 */
@Component
public class PlaybackNotifications {

    private final RequestNotifier notifier;
    private final Players players;

    public PlaybackNotifications(RequestNotifier notifier, Players players) {
        this.notifier = notifier;
        this.players = players;
    }

    /**
     * Perl: _Playing — playlist newsong with the title and the position of the song; always, so that clients like the
     * Squeezebox Radio go to Now Playing
     */
    @EventListener
    public void on(PlayerEvent.NewSong event) {
        Player player = player(event.playerId());
        if (player == null) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_title", player.playback().map(p -> p.title(event.index())).orElse(null));
        params.put("_index", event.index());
        notifier.notify(player, Operation.of("playlist", "newsong", false), params);
    }

    /** Perl: playlist stop, playlist pause 1 / 0 */
    @EventListener
    public void on(PlayerEvent.PlaybackStateChanged event) {
        switch (event.state()) {
            case STOPPED -> notifyPlaylist(event.playerId(), "stop", Map.of());
            case PAUSED -> notifyPlaylist(event.playerId(), "pause", Map.of("_newvalue", 1));
            case PLAYING -> notifyPlaylist(event.playerId(), "pause", Map.of("_newvalue", 0));
        }
    }

    /** Perl: Song open — playlist open <url> (Jive clients go to Now Playing) */
    @EventListener
    public void on(PlayerEvent.StreamOpened event) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_url", event.url());
        notifyPlaylist(event.playerId(), "open", params);
    }

    /** Perl: HTTP::parseMetadata → setCurrentTitle — 'playlist newsong <title>' */
    @EventListener
    public void on(PlayerEvent.StreamTitleChanged event) {
        notifyPlaylist(event.playerId(), "newsong", Map.of("_title", event.title()));
    }

    private void notifyPlaylist(PlayerId playerId, String subCommand, Map<String, Object> params) {
        Player player = player(playerId);
        if (player != null) notifier.notify(player,Operation.of("playlist", subCommand, false), params);
    }

    /** The player of an id the events name; null if it is gone */
    private Player player(PlayerId playerId) {
        return players.of(playerId).orElse(null);
    }

}
