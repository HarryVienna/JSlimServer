package net.haraldkreuzer.jslimserver.core.slimproto;

/**
 * Gets the frames of the players from the {@link SlimProtoServer}. Both methods run on the reader thread of the
 * connection, in the order the player sent the frames; the close comes after the last frame of the connection. The
 * listener takes them into the player's mailbox.
 */
public interface SlimProtoListener {

    /** A frame from the player; the first frame of a connection is always its HELO ({@link Connection#playerId} set) */
    void frameReceived(Connection connection, ClientFrame frame);

    /** The connection is closed (by the player, an error or {@link Connection#close}); called once */
    void connectionClosed(Connection connection);
}
