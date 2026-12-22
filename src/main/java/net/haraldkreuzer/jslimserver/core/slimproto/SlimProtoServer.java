package net.haraldkreuzer.jslimserver.core.slimproto;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * The SlimProto server on TCP 3483 (Perl: Slim::Networking::Slimproto init, slimproto_accept, client_readable), only
 * the I/O: one virtual thread per connection reads the frames blocking and gives each to the listener
 * (PlayerConnections of core.connect). The HELO tells the player of the connection; frames before it close the
 * connection.
 */
@Component
public class SlimProtoServer {

    private static final Logger LOGGER = LoggerFactory.getLogger(SlimProtoServer.class);

    /** Perl: slimproto_accept — "close the connection if we haven't received a HELO in 5 seconds" */
    static final int HELO_TIMEOUT_MS = 5000;

    /** Far above any real frame; protects against a garbled length */
    static final int MAX_FRAME_LENGTH = 1024 * 1024;

    private volatile ServerSocket serverSocket;

    /**
     * Listens on the port at one address of this machine, or all for null or blank (Perl: --playeraddr), and returns at
     * once
     */
    public void start(String address, int port, SlimProtoListener listener) throws IOException {
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(address == null || address.isBlank()
                ? new InetSocketAddress(port) : new InetSocketAddress(address, port));
        serverSocket = socket;
        LOGGER.info("SlimProto server listening on port {}", socket.getLocalPort());
        Thread.ofVirtual().name("slimproto-accept").start(() -> accept(socket, listener));
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    @PreDestroy
    public void stop() {
        ServerSocket socket = serverSocket;
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.debug("Closing the server socket: {}", e.getMessage());
        }
    }

    private void accept(ServerSocket server, SlimProtoListener listener) {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                socket.setTcpNoDelay(true);   // Perl: setsockopt TCP_NODELAY
                Connection connection = new Connection(socket);
                LOGGER.info("Accepted connection from: [{}]", connection.remoteAddress());
                connection.startWriter();
                Thread.ofVirtual().name("slimproto-read-" + connection.remoteAddress())
                        .start(() -> read(socket, connection, listener));
            } catch (IOException e) {
                if (!server.isClosed()) LOGGER.error("Accepting a SlimProto connection", e);
            }
        }
    }

    private void read(Socket socket, Connection connection, SlimProtoListener listener) {
        try (connection) {
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            socket.setSoTimeout(HELO_TIMEOUT_MS);
            byte[] opBytes = new byte[4];
            while (true) {
                in.readFully(opBytes);
                String op = new String(opBytes, StandardCharsets.US_ASCII);
                int length = in.readInt();
                if (length < 0 || length > MAX_FRAME_LENGTH) {
                    LOGGER.error("Client sent bad data: {} / {} from {}", op, length, connection);
                    return;
                }
                byte[] data = new byte[length];
                in.readFully(data);
                LOGGER.debug("Slimproto frame: {}, len: {}", op, length);

                ClientFrame frame = FrameDecoder.decode(op, data);
                if (connection.playerId() == null) {
                    if (!(frame instanceof ClientFrame.Helo helo)) {
                        LOGGER.error("Client not found for slimproto msg op: {} from {}", op, connection);
                        return;
                    }
                    connection.playerId(helo.id());
                    socket.setSoTimeout(0);   // from now on check_all_clients watches the player
                }
                listener.frameReceived(connection, frame);
            }
        } catch (EOFException e) {
            LOGGER.info("half-close from client: {}", connection);
        } catch (SocketTimeoutException e) {
            LOGGER.info("No HELO from {} within {} ms, closing the connection", connection, HELO_TIMEOUT_MS);
        } catch (IOException e) {
            if (connection.isOpen()) LOGGER.info("Error reading from client {}: {}", connection, e.getMessage());
        } finally {
            if (connection.playerId() != null) listener.connectionClosed(connection);
        }
    }
}
