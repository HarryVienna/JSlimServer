package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.control.dispatch.ClientConnection;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * One connection to the CLI (Perl: an entry of %connections with client_socket_read, client_socket_buf_parse and
 * client_socket_write): the lines one after the other, each answered with the line end the client used last.
 * Runs on its own (virtual) thread, so a line that answers later holds the next ones back like Perl's busy flag.
 */
class CliConnection implements Runnable, ClientConnection {

    private static final Logger LOGGER = LoggerFactory.getLogger(CliConnection.class);
    /** Maximum length of a single incoming CLI line without a terminator (1 MiB) */
    static final int MAX_LINE_BYTES = 1024 * 1024;

    private final Socket socket;
    private final CliRequests requests;
    private final Consumer<CliConnection> closed;
    private final String id;

    /** Perl: $connections{…}{'terminator'} — the line end the client used last, LF at first */
    private volatile String terminator = "\n";

    /** Perl: $connections{…}{'subscribe'}{'listen'} — the notifications the connection wants, null for none */
    private volatile Listen listen;

    /**
     * The lines the server sends by itself (notifications, pushes of subscribed queries), one after the other in
     * their order: they come on the threads of the players and must not wait for a slow client
     */
    private final ExecutorService outgoing =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().name("cli-out").factory());

    CliConnection(Socket socket, CliRequests requests, Consumer<CliConnection> closed) {
        this.socket = socket;
        this.requests = requests;
        this.closed = closed;
        this.id = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
    }

    String id() {
        return id;
    }

    Listen listen() {
        return listen;
    }

    void listen(Listen listen) {
        this.listen = listen;
    }

    @Override
    public void run() {
        LOGGER.info("Accepted connection from {}", id);
        try (socket) {
            socket.setKeepAlive(true);
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
                byte[] rest = handleLines(buffer.toByteArray());
                if (rest == null) return;
                if (rest.length > MAX_LINE_BYTES) {
                    LOGGER.warn("{}: line exceeds {} bytes — closing connection", id, MAX_LINE_BYTES);
                    return;
                }
                buffer.reset();
                buffer.write(rest);
            }
        } catch (SocketException e) {
            LOGGER.debug("{}: {}", id, e.getMessage());
        } catch (IOException e) {
            LOGGER.warn("{}: {}", id, e.getMessage());
        } finally {
            outgoing.shutdownNow();
            closed.accept(this);
            LOGGER.info("Closed connection with {}", id);
        }
    }

    /**
     * Perl: client_socket_buf_parse — every complete line of the buffer: the text before the first run of CR, LF and
     * NUL; the run is the line end of the answer.
     *
     * @return what is left after the last complete line, null if the connection is to be closed
     */
    private byte[] handleLines(byte[] data) throws IOException {
        int start = 0;
        while (start < data.length) {
            int end = start;
            while (end < data.length && !isLineEnd(data[end])) end++;
            if (end == data.length) break;   // no line end yet: wait for more data
            int after = end;
            while (after < data.length && isLineEnd(data[after])) after++;
            terminator = new String(data, end, after - end, StandardCharsets.ISO_8859_1);
            String line = new String(data, start, end - start, StandardCharsets.ISO_8859_1);
            start = after;

            CliRequests.Outcome outcome = requests.process(line, this);
            if (outcome.answer().isPresent()) write(outcome.answer().get());
            if (outcome.after() == CliRequests.After.CLOSE) return null;
        }
        byte[] rest = new byte[data.length - start];
        System.arraycopy(data, start, rest, 0, rest.length);
        return rest;
    }

    private static boolean isLineEnd(byte b) {
        return b == '\r' || b == '\n' || b == 0;
    }

    /** Perl: client_socket_buffer, client_socket_write — one line with the client's line end */
    synchronized void write(String line) throws IOException {
        LOGGER.debug("{} - Sending response [{}]", id, line);
        OutputStream out = socket.getOutputStream();
        out.write((line + terminator).getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** A line the server sends by itself (Perl: cli_request_write of a notification or an autoexecute) */
    void send(String line) {
        try {
            outgoing.execute(() -> {
                try {
                    write(line);
                } catch (IOException e) {
                    LOGGER.debug("{}: {}", id, e.getMessage());
                    close();
                }
            });
        } catch (RejectedExecutionException e) {
            // the connection is closed
        }
    }

    /** Perl: client_socket_close */
    void close() {
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.debug("{}: {}", id, e.getMessage());
        }
    }
}
