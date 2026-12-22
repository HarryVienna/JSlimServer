package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

import java.util.List;

/**
 * Where the answers of a subscribed query go (Perl: the connection of %subscribers and the autoExecuteCallback of
 * the request): a Cometd channel of a Cometd client, or a CLI connection.
 */
public interface PushTarget {

    /**
     * Perl: the connection id of %subscribers — a Cometd client or a CLI connection; its subscriptions end with it
     */
    String owner();

    /** Perl: the autoExecuteCallback after __autoexecute — the answer of the query run again */
    void push(Request request);

    /**
     * Perl: the callback of a plain subscription (Request::subscribe, e.g. menustatus) — the notification as an array
     * (renderAsArray), for the player it is about (null: about none)
     */
    void notify(PlayerId playerId, List<?> notification);
}
