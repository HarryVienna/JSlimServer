package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Notifications without a request that ran (Perl: notifyFromArray): what the core did, in the form of the LMS
 * notifications (playlist newsong, client new, prefset, the commands of buttons and timers …). The subscribers — the
 * CLI connections that listen — get them like the notification of an executed command (RequestEvent). Executing
 * requests is RequestManager's.
 */
@Component
public class RequestNotifier {

    private final ApplicationEventPublisher events;

    public RequestNotifier(ApplicationEventPublisher events) {
        this.events = events;
    }

    /** The notification with its parameters (null: none), in the order of the LMS terms */
    public void notify(Player player, Operation operation, Map<String, Object> params) {
        notify(player, operation, params, Map.of());
    }

    /**
     * The same with results (Perl: the notification of a request renders its results too, e.g. the index of playlist
     * loadtracks)
     */
    public void notify(Player player, Operation operation, Map<String, Object> params, Map<String, Object> results) {
        Request request = new Request(player, operation, params != null ? params : Map.of());
        results.forEach(request::addResult);
        send(request);
    }

    /**
     * The notification of a command that starts now: its place among the notifications is taken now, before those of
     * what the command causes; it goes out with {@link #send} once the command is done, or is given up with
     * {@link #drop} (Perl: execute queues the notification of a command when it starts)
     *
     * @param params the parameters in the order of the LMS terms; they may still be set until it is sent
     */
    public Request reserve(Player player, Operation operation, Map<String, Object> params) {
        Request request = new Request(player, operation, params);
        events.publishEvent(new CommandStarted(request));
        return request;
    }

    /** The notification goes out (at its reserved place, if it has one) */
    public void send(Request notification) {
        events.publishEvent(new RequestEvent(this, notification));
    }

    /** The reserved notification of a command that did nothing is given up */
    public void drop(Request notification) {
        events.publishEvent(new CommandDropped(notification));
    }
}
