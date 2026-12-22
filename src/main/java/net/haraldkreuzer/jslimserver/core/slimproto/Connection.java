package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.DeviceConnection;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The control connection of one player (TCP 3483). Frames to the player go into a queue that a virtual thread writes
 * (Perl: Slim::Networking::Select::writeNoBlockQ), so a sender never waits for a slow or vanished player.
 */
public final class Connection implements Closeable, DeviceConnection {

    private static final Logger LOGGER = LoggerFactory.getLogger(Connection.class);

    /** More than this waiting for the player: it no longer reads, the connection is closed */
    static final long MAX_QUEUED_BYTES = 4 * 1024 * 1024;

    private static final byte[] STOP = new byte[0];

    private final Socket socket;
    private final InetSocketAddress remoteAddress;
    private final LinkedBlockingQueue<byte[]> outbox = new LinkedBlockingQueue<>();
    private final AtomicLong queuedBytes = new AtomicLong();
    private final AtomicBoolean open = new AtomicBoolean(true);
    private volatile PlayerId playerId;

    Connection(Socket socket) {
        this.socket = socket;
        this.remoteAddress = (InetSocketAddress) socket.getRemoteSocketAddress();
    }

    void startWriter() {
        Thread.ofVirtual().name("slimproto-write-" + remoteAddress).start(this::write);
    }

    /** The player of the connection (from its HELO), null before the HELO */
    public PlayerId playerId() {
        return playerId;
    }

    void playerId(PlayerId playerId) {
        this.playerId = playerId;
    }

    public InetSocketAddress remoteAddress() {
        return remoteAddress;
    }

    /** The bytes queued for the player that it has not read yet */
    public long queuedBytes() {
        return queuedBytes.get();
    }

    public boolean isOpen() {
        return open.get();
    }

    /**
     * Queues a frame for the player: length (2 bytes, op included), op (4 letters), payload. Dropped if the
     * connection is closed (Perl: Squeezebox::sendFrame, "don't try to send if the player has disconnected").
     */
    public void send(String op, byte[] payload) {
        if (!isOpen()) {
            LOGGER.debug("Connection {} closed, dropping frame '{}'", remoteAddress, op);
            return;
        }
        byte[] frame = new byte[6 + payload.length];
        int size = 4 + payload.length;
        frame[0] = (byte) (size >> 8);
        frame[1] = (byte) size;
        System.arraycopy(op.getBytes(StandardCharsets.US_ASCII), 0, frame, 2, 4);
        System.arraycopy(payload, 0, frame, 6, payload.length);

        if (queuedBytes.addAndGet(frame.length) > MAX_QUEUED_BYTES) {
            LOGGER.warn("Player {} at {} does not read its frames, closing the connection", playerId, remoteAddress);
            close();
            return;
        }
        outbox.add(frame);
    }

    private void write() {
        try (OutputStream out = new BufferedOutputStream(socket.getOutputStream())) {
            while (true) {
                byte[] frame = outbox.take();
                if (frame == STOP) return;
                out.write(frame);
                queuedBytes.addAndGet(-frame.length);
                if (outbox.isEmpty()) out.flush();
            }
        } catch (IOException e) {
            if (isOpen()) LOGGER.info("Error writing to {}: {}", remoteAddress, e.getMessage());
            close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Closes the socket; the reader then ends and reports the close into the player's mailbox. */
    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) return;
        outbox.add(STOP);
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.debug("Closing {}: {}", remoteAddress, e.getMessage());
        }
    }

    @Override
    public String toString() {
        return remoteAddress + (playerId != null ? " (" + playerId + ")" : "");
    }
}
