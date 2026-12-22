package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Perl bug 17174: a stream title new for the URL is told to every other player that plays the same URL now
 * ('playlist newsong' to them, Perl: Music::Info setCurrentTitle). The player that received it tells it itself.
 */
@Component
public class SharedStreamTitles {

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;

    public SharedStreamTitles(Players players, PlayerMailboxes mailboxes, ApplicationEventPublisher events) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.events = events;
    }

    @EventListener
    public void on(RemoteTitles.TitleChanged changed) {
        for (Player other : players.all()) {
            if (other.id().equals(changed.player())) continue;
            // in the other player's mailbox: it reads its own playback there
            mailboxes.of(other.id()).post(() -> tell(other, changed.url(), changed.title()));
        }
    }

    /** The other player is told if it plays the URL now */
    private void tell(Player player, String url, String title) {
        boolean plays = player.playback()
                .filter(playback -> playback.isPlaying(false))
                .map(playback -> playback.item(playback.currentIndex()))
                .filter(item -> item instanceof RemoteEntry remote && remote.url().equals(url))
                .isPresent();
        if (plays) events.publishEvent(new PlayerEvent.StreamTitleChanged(player.id(), title));
    }
}
