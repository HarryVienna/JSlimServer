package net.haraldkreuzer.jslimserver.core.device;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * The mailboxes of all players, by player id. A mailbox is created on first use and lives as long as the server: a
 * forgotten player stays known for its resume (Players keeps it, its next HELO takes it up again), and so does its
 * mailbox — an idle virtual thread costs next to nothing. All timers share one scheduler thread that only posts the
 * due task into the player's mailbox.
 */
@Component
public class PlayerMailboxes {

    /** How long a call waits for its turn in a busy mailbox */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);

    private final Map<PlayerId, PlayerMailbox> mailboxes = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("player-timers").factory());

    /** The mailbox of the player, created on first use. */
    public PlayerMailbox of(PlayerId player) {
        return mailboxes.computeIfAbsent(player, id -> new PlayerMailbox(id, timers, CALL_TIMEOUT));
    }

    @PreDestroy
    public void shutdown() {
        timers.shutdownNow();
        mailboxes.values().forEach(PlayerMailbox::close);
        mailboxes.clear();
    }
}
