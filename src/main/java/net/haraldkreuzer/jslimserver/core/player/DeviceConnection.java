package net.haraldkreuzer.jslimserver.core.player;

import java.net.InetSocketAddress;

/**
 * The connection to the device as the player sees it (core.slimproto Connection implements it; core.player does not
 * depend on core.slimproto).
 */
public interface DeviceConnection {

    /** Queues a frame for the device; dropped once the connection is closed */
    void send(String op, byte[] payload);

    boolean isOpen();

    /** Address and port of the device (Perl: $client->paddr) */
    InetSocketAddress remoteAddress();

    /** The bytes queued and not yet written (the firmware update waits for them) */
    long queuedBytes();
}
