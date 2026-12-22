package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The preview of an alarm sound in the alarm menu of a SqueezePlay (Perl: Slim::Control::Commands
 * playlistPreviewCommand): the sound plays instead of the queue, and at the end the queue is back as it was, at its
 * position, without playing. The commands are the user's (no source), in the player's mailbox.
 * <p>
 * Unlike Perl: Perl saves the queue as the playlist tempplaylist_&lt;mac&gt;, resumes it with noplay
 * and deletes it (wipePlaylist). Here the queue is kept as a {@link net.haraldkreuzer.jslimserver.core.player.Playback.Snapshot}
 * — without Perl's side effects: no temporary playlist in the list while the sound plays, no reshuffle at the end,
 * remote entries keep title and icon, and a scan does not lose the queue (Perl cannot save while scanning).
 */
@Component
public class AlarmSoundPreview {

    private static final Logger LOGGER = LoggerFactory.getLogger(AlarmSoundPreview.class);

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final PlayerControl control;
    private final UrlItems urlItems;
    private final AlarmSounds sounds;

    public AlarmSoundPreview(Players players, PlayerMailboxes mailboxes, PlayerControl control,
                             UrlItems urlItems, AlarmSounds sounds) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.control = control;
        this.urlItems = urlItems;
        this.sounds = sounds;
    }

    /**
     * Perl: playlist preview url:… title:… fadein:… — the sound plays with the fade in; the queue of before is kept
     * (a second preview keeps the first one's: Perl would save the first sound as the queue to go back to)
     */
    public void play(PlayerId id, String url, String title, Double fadeIn) {
        players.of(id).ifPresent(player -> mailboxes.of(id).run(() -> play(player, url, title, fadeIn)));
    }

    private void play(Player player, String url, String title, Double fadeIn) {
        AlarmState state = AlarmState.of(player);
        if (state.beforePreview == null) state.beforePreview = player.playback().orElseThrow().snapshot();
        LOGGER.info("{}: queuing up {} for preview", player.id(), title);
        // the picture of the sound (a station's logo), as the alarm will play it
        List<QueueItem> items = urlItems.of(url, title, sounds.find(url).flatMap(AlarmSounds.Sound::image).orElse(null));
        control.execute(player.id(), new PlayerCommand.Load(items, 0, null, false,
                PlayerCommand.Origin.ITEM, fadeIn));
    }

    /**
     * Perl: playlist preview cmd:stop — the sound stops and the queue is back as before the preview; without a
     * preview the queue is empty (Perl: stopAndClear, and the temporary playlist to resume does not exist)
     */
    public void stop(PlayerId id) {
        players.of(id).ifPresent(player -> mailboxes.of(id).run(() -> stop(player)));
    }

    private void stop(Player player) {
        AlarmState state = AlarmState.of(player);
        PlayerCommand command = state.beforePreview != null
                ? new PlayerCommand.RestoreQueue(state.beforePreview) : new PlayerCommand.Clear();
        state.beforePreview = null;
        LOGGER.info("{}: preview ended, the queue of before", player.id());
        control.execute(player.id(), command);
    }
}
