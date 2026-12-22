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
 * The alarm clock's events as the LMS notifications (Perl: Slim::Utils::Alarm notifyFromArray — alarm
 * sound|snooze|snooze_end|end &lt;id&gt;, and alarm _cmd after planning, bugs 15585, 15755).
 */
@Component
public class AlarmNotifications {

    private final RequestNotifier notifier;
    private final Players players;

    public AlarmNotifications(RequestNotifier notifier, Players players) {
        this.notifier = notifier;
        this.players = players;
    }

    @EventListener
    public void on(PlayerEvent.AlarmSounded event) {
        notify(event.playerId(), "sound", event.alarmId());
    }

    @EventListener
    public void on(PlayerEvent.AlarmSnoozed event) {
        notify(event.playerId(), "snooze", event.alarmId());
    }

    @EventListener
    public void on(PlayerEvent.AlarmSnoozeEnded event) {
        notify(event.playerId(), "snooze_end", event.alarmId());
    }

    @EventListener
    public void on(PlayerEvent.AlarmEnded event) {
        notify(event.playerId(), "end", event.alarmId());
    }

    @EventListener
    public void on(PlayerEvent.AlarmsScheduled event) {
        notify(event.playerId(), "_cmd", null);
    }

    /** Perl: Slim::Control::Request::notifyFromArray($client, ['alarm', $sub, $id]) */
    private void notify(PlayerId playerId, String subCommand, String id) {
        Player player = players.of(playerId).orElse(null);
        if (player == null) return;
        Map<String, Object> params = new LinkedHashMap<>();
        // Perl: Request->new(['alarm', '_cmd']) names the param _cmd with the value '_cmd'
        if ("_cmd".equals(subCommand)) params.put("_cmd", "_cmd");
        else params.put("_id", id);
        notifier.notify(player,"_cmd".equals(subCommand)
                ? Operation.of("alarm", false) : Operation.of("alarm", subCommand, false), params);
    }

}
