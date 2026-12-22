package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.control.dispatch.CommandDropped;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandStarted;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;

/**
 * The notifications to the CLI connections that listen (Perl: Slim::Plugin::CLI::Plugin cli_subscribe_notification):
 * every executed command and every notification (RequestEvent) as a line, to each connection whose listen or
 * subscribe wants it — not back to the connection the command came on, which has its answer.
 * <p>
 * The order is Perl's @notificationQueue: a command has its place from the moment it starts (CommandStarted), what it
 * causes meanwhile — on the player's thread, e.g. playlist pause from a pause command — waits behind it until the
 * command has run.
 */
@Component
public class CliNotifications {

    /** A command whose RequestEvent does not come within this time no longer holds the others back */
    static final long MAX_WAIT_MS = 5000;

    /** A place in the queue: the request, ready once it has run */
    private static final class Slot {
        final Request request;
        final long since = System.currentTimeMillis();
        boolean ready;

        Slot(Request request, boolean ready) {
            this.request = request;
            this.ready = ready;
        }
    }

    private final CliServer server;
    private final Deque<Slot> queue = new ArrayDeque<>();

    public CliNotifications(CliServer server) {
        this.server = server;
    }

    /** Perl: execute — push @notificationQueue, $self (only while someone listens) */
    @EventListener
    public void on(CommandStarted event) {
        if (server.connections().stream().noneMatch(c -> c.listen() != null)) return;
        synchronized (queue) {
            queue.add(new Slot(event.request(), false));
        }
    }

    /** Perl: executeDone takes the notification of a command back that did nothing — its place is given up */
    @EventListener
    public void on(CommandDropped event) {
        synchronized (queue) {
            queue.removeIf(s -> s.request == event.request() && !s.ready);
            flush();
        }
    }

    /** Perl: checkNotifications — the command has run, or a notification without command */
    @EventListener
    public void on(RequestEvent event) {
        Request request = event.getRequest();
        synchronized (queue) {
            Slot reserved = queue.stream().filter(s -> s.request == request && !s.ready).findFirst().orElse(null);
            if (reserved != null) {
                reserved.ready = true;
            } else {
                if (server.connections().stream().noneMatch(c -> c.listen() != null)) return;
                queue.add(new Slot(request, true));
            }
            flush();
        }
    }

    private void flush() {
        long now = System.currentTimeMillis();
        while (!queue.isEmpty()) {
            Slot head = queue.peek();
            if (!head.ready && now - head.since < MAX_WAIT_MS) return;
            queue.poll();
            if (head.ready) notify(head.request, server.connections());
        }
    }

    static void notify(Request request, Collection<CliConnection> connections) {
        // Perl: executeDone takes the notification back if the command failed
        if (request == null || request.getOperation() == null || request.isStatusError()) return;
        String line = null;
        for (CliConnection connection : connections) {
            Listen listen = connection.listen();
            if (listen == null) continue;
            // don't echo twice to the sender
            if (request.getConnection() == connection) continue;
            if (!listen.wants(request)) continue;
            if (line == null) line = CliRequests.write(request);
            connection.send(line);
        }
    }
}
