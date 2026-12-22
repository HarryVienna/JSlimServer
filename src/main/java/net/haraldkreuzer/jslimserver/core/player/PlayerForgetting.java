package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * Forgetting a player (Perl: Slimproto forget_disconnected_client after $forget_disconnected_time, Commands
 * clientForgetCommand, Client::forgetClient): a player disconnected for five minutes is forgotten; before, it keeps
 * whether and where it played, so that it resumes when it comes back (powerOnResume). Forgotten, it is not listed, and
 * its next HELO makes it new again.
 */
@Component
public class PlayerForgetting {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerForgetting.class);

    /** Perl: $forget_disconnected_time — disconnected clients will be forgotten unless they reconnect before this */
    static final Duration FORGET_AFTER = Duration.ofSeconds(300);

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final PlayerSettingsService settings;
    private final ApplicationEventPublisher events;

    private final Map<PlayerId, ScheduledFuture<?>> timers = new ConcurrentHashMap<>();

    public PlayerForgetting(Players players, PlayerMailboxes mailboxes, PlayerSettingsService settings,
                            ApplicationEventPublisher events) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.settings = settings;
        this.events = events;
    }

    /** Perl: Slimproto::slimproto_close — setTimer forget_disconnected_client */
    @EventListener
    public void on(PlayerEvent.Disconnected event) {
        PlayerId id = event.playerId();
        cancel(id);
        timers.put(id, mailboxes.of(id).schedule(() -> {
            timers.remove(id);
            forgetDisconnected(id);
        }, FORGET_AFTER));
    }

    /** Perl: the HELO of an existing client — killTimers forget_disconnected_client */
    @EventListener
    public void on(PlayerEvent.Reconnected event) {
        cancel(event.playerId());
    }

    @EventListener
    public void on(PlayerEvent.Connected event) {
        cancel(event.playerId());
    }

    private void cancel(PlayerId id) {
        ScheduledFuture<?> timer = timers.remove(id);
        if (timer != null) timer.cancel(false);
    }

    /**
     * Perl: forget_disconnected_client — persist playback state like we would do when turning off a player: a vanishing
     * player that's still playing is treated as one turned off while playing (playingAtPowerOff, positionAtDisconnect);
     * then client forget. In the player's mailbox.
     */
    void forgetDisconnected(PlayerId id) {
        Player player = players.of(id).orElse(null);
        if (player == null || player.connected() || player.forgotten()) return;
        player.playback().ifPresent(playback -> {
            boolean playing = playback.isPlaying(true);
            double position = playing ? playback.engine().playingSongElapsed() : 0;
            settings.update(PlayerSettings.AREA, id, s -> s.withPlayback(playing
                    ? s.playback().withPlayingAtPowerOff(true).withPositionAtDisconnect(position)
                    : s.playback().withPlayingAtPowerOff(false)));
            if (playing) LOGGER.info("{}: disconnected player position {} secs", id, position);
        });
        LOGGER.info("{}: forgetting disconnected client", id);
        forget(id);
    }

    /**
     * Perl: clientForgetCommand — not a player that is connected (again); playerInactive stops its playback, then
     * forgetClient. In the player's mailbox.
     *
     * @return false if the player is connected and stays
     */
    public boolean forget(PlayerId id) {
        Player player = players.of(id).orElse(null);
        if (player == null) return true;
        if (player.connected()) {
            LOGGER.info("{}: not forgetting as connected again", id);
            return false;
        }
        cancel(id);
        player.playback().ifPresent(Playback::stop);
        players.forget(id);
        events.publishEvent(new PlayerEvent.Forgotten(id));
        return true;
    }
}
