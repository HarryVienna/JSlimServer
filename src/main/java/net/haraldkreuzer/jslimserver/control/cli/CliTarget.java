package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.control.dispatch.PushTarget;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;

import java.util.List;

/**
 * A CLI connection as the target of a subscribed query (Perl: the connectionID of %subscribers and
 * cli_request_write as the autoExecuteCallback): each push is the answer line of the query run again.
 */
record CliTarget(CliConnection connection) implements PushTarget {

    /** The owner of the subscriptions of a connection */
    static String owner(CliConnection connection) {
        return "cli:" + connection.id();
    }

    @Override
    public String owner() {
        return owner(connection);
    }

    @Override
    public void push(Request request) {
        connection.send(CliRequests.write(request));
    }

    /**
     * Perl: cli_request_write of a notification — its terms as one line. The CLI cannot subscribe to plain
     * notifications yet (menustatus over the CLI); a term that is no text goes as its text, like
     * Perl's reference.
     */
    @Override
    public void notify(PlayerId playerId, List<?> notification) {
        connection.send(CliLine.format(playerId != null ? playerId.value() : null,
                notification.stream().map(String::valueOf).toList()));
    }
}
