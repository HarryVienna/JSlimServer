package net.haraldkreuzer.jslimserver.plugins.spotify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Tests {@link SoloistWebSocketClient} against an embedded local RFC-6455 test WebSocket server. */
class SoloistWebSocketClientTest {

    @Test
    void readsEndpointFromDataDirFiles(@TempDir Path dir) throws Exception {
        assertThat(SoloistWebSocketClient.readEndpoint(dir)).isEmpty();

        Files.writeString(dir.resolve("ws.port"), "33747\n");
        assertThat(SoloistWebSocketClient.readEndpoint(dir)).contains(URI.create("ws://127.0.0.1:33747"));

        Files.writeString(dir.resolve("ws.addr"), "localhost\n");
        assertThat(SoloistWebSocketClient.readEndpoint(dir)).contains(URI.create("ws://localhost:33747"));

        Files.writeString(dir.resolve("ws.port"), "not-a-port");
        assertThat(SoloistWebSocketClient.readEndpoint(dir)).isEmpty();
    }

    @Test
    void receivesFragmentedEventsAndSendsCommands() throws Exception {
        try (TestWsServer server = new TestWsServer()) {
            List<SoloistEvent> received = new CopyOnWriteArrayList<>();
            CountDownLatch connected = new CountDownLatch(1);
            CountDownLatch gotEvents = new CountDownLatch(2);

            try (SoloistWebSocketClient client = new SoloistWebSocketClient(
                    "test",
                    () -> Optional.of(server.uri()),
                    event -> {
                        received.add(event);
                        gotEvents.countDown();
                    },
                    connected::countDown,
                    () -> { },
                    Duration.ofSeconds(2),
                    Duration.ofMillis(20),
                    Duration.ofMillis(100))) {

                client.start();
                assertThat(connected.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(client.isConnected()).isTrue();

                // Single-frame event
                server.sendText("{\"type\":\"auth_state\",\"logged_in\":true,\"is_active\":true,\"device_name\":\"Test\"}");

                // Fragmented multi-frame event (opcode 0x1 without FIN, then continuation 0x0 with FIN)
                server.sendFragmentedText("{\"type\":\"volume_", "changed\",\"volume\":77}");

                assertThat(gotEvents.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(received).containsExactly(
                        new SoloistEvent.AuthState(true, true, "Test"),
                        new SoloistEvent.VolumeChanged(77));

                assertThat(client.send(SoloistCommand.pause())).isTrue();
                assertThat(client.send(SoloistCommand.seek(45_000L))).isTrue();
                assertThat(client.send(SoloistCommand.skipNext())).isTrue();

                assertThat(server.awaitReceived(5)).isEqualTo(SoloistCommand.pause());
                assertThat(server.awaitReceived(5)).isEqualTo(SoloistCommand.seek(45_000L));
                assertThat(server.awaitReceived(5)).isEqualTo(SoloistCommand.skipNext());
            }
        }
    }

    @Test
    void reconnectsAutomaticallyAfterServerDropsConnection() throws Exception {
        try (TestWsServer server = new TestWsServer()) {
            AtomicInteger connectCount = new AtomicInteger();
            CountDownLatch firstConnect = new CountDownLatch(1);
            CountDownLatch disconnected = new CountDownLatch(1);
            CountDownLatch secondConnect = new CountDownLatch(1);

            try (SoloistWebSocketClient client = new SoloistWebSocketClient(
                    "reconnect",
                    () -> Optional.of(server.uri()),
                    event -> { },
                    () -> {
                        if (connectCount.incrementAndGet() == 1) firstConnect.countDown();
                        else secondConnect.countDown();
                    },
                    disconnected::countDown,
                    Duration.ofSeconds(2),
                    Duration.ofMillis(25),
                    Duration.ofMillis(100))) {

                client.start();
                assertThat(firstConnect.await(5, TimeUnit.SECONDS)).isTrue();

                server.dropCurrentClient();
                assertThat(disconnected.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(secondConnect.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(client.isConnected()).isTrue();
            }
        }
    }

    /** Minimal RFC-6455 loopback server for deterministic WebSocket client testing without extra dependencies. */
    private static final class TestWsServer implements AutoCloseable {

        private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

        private final ServerSocket serverSocket;
        private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
        private volatile boolean closed;
        private volatile Socket currentSocket;
        private volatile OutputStream currentOut;
        private final Object outLock = new Object();

        TestWsServer() throws IOException {
            this.serverSocket = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
            Thread.ofVirtual().name("test-ws-accept").start(this::acceptLoop);
        }

        URI uri() {
            return URI.create("ws://127.0.0.1:" + serverSocket.getLocalPort());
        }

        void sendText(String text) throws IOException {
            byte[] payload = text.getBytes(StandardCharsets.UTF_8);
            writeFrame(0x81, payload);
        }

        void sendFragmentedText(String first, String second) throws IOException {
            writeFrame(0x01, first.getBytes(StandardCharsets.UTF_8));
            writeFrame(0x80, second.getBytes(StandardCharsets.UTF_8));
        }

        String awaitReceived(long seconds) throws InterruptedException {
            return received.poll(seconds, TimeUnit.SECONDS);
        }

        void dropCurrentClient() throws IOException {
            Socket socket = currentSocket;
            if (socket != null) socket.close();
        }

        private void acceptLoop() {
            while (!closed) {
                try {
                    Socket socket = serverSocket.accept();
                    Thread.ofVirtual().name("test-ws-client").start(() -> handleClient(socket));
                } catch (IOException ignored) {
                    if (closed) return;
                }
            }
        }

        private void handleClient(Socket socket) {
            try (socket) {
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                String key = readHandshakeKey(in);
                if (key == null) return;

                String accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                                .digest((key + WS_GUID).getBytes(StandardCharsets.ISO_8859_1)));
                String response = "HTTP/1.1 101 Switching Protocols\r\n"
                        + "Upgrade: websocket\r\n"
                        + "Connection: Upgrade\r\n"
                        + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
                out.write(response.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();

                synchronized (outLock) {
                    currentSocket = socket;
                    currentOut = out;
                }

                while (!closed && !socket.isClosed()) {
                    String msg = readClientTextFrame(in);
                    if (msg == null) break;
                    received.offer(msg);
                }
            } catch (Exception ignored) {
                // test client closed or dropped
            }
        }

        private void writeFrame(int firstByte, byte[] payload) throws IOException {
            synchronized (outLock) {
                OutputStream out = currentOut;
                if (out == null) throw new IOException("No connected client");
                ByteArrayOutputStream frame = new ByteArrayOutputStream();
                frame.write(firstByte);
                if (payload.length < 126) {
                    frame.write(payload.length);
                } else {
                    frame.write(126);
                    frame.write((payload.length >> 8) & 0xFF);
                    frame.write(payload.length & 0xFF);
                }
                frame.write(payload);
                out.write(frame.toByteArray());
                out.flush();
            }
        }

        private static String readHandshakeKey(InputStream in) throws IOException {
            // Read HTTP headers byte-by-byte to avoid BufferedReader consuming post-handshake frame bytes
            ByteArrayOutputStream headerBytes = new ByteArrayOutputStream();
            int b;
            int matched = 0;
            byte[] crlfcrlf = {'\r', '\n', '\r', '\n'};
            while ((b = in.read()) != -1) {
                headerBytes.write(b);
                if (b == crlfcrlf[matched]) {
                    matched++;
                    if (matched == 4) break;
                } else {
                    matched = (b == '\r') ? 1 : 0;
                }
            }
            if (matched < 4) return null;
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new java.io.ByteArrayInputStream(headerBytes.toByteArray()),
                            StandardCharsets.ISO_8859_1));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                    return line.substring("sec-websocket-key:".length()).trim();
                }
            }
            return null;
        }

        private static String readClientTextFrame(InputStream in) throws IOException {
            int b0 = in.read();
            if (b0 == -1) return null;
            int opcode = b0 & 0x0F;
            int b1 = in.read();
            if (b1 == -1) return null;
            boolean masked = (b1 & 0x80) != 0;
            int len = b1 & 0x7F;
            if (len == 126) {
                len = (readByte(in) << 8) | readByte(in);
            } else if (len == 127) {
                throw new IOException("64-bit test frames not supported");
            }
            byte[] mask = new byte[4];
            if (masked) {
                if (in.readNBytes(mask, 0, 4) < 4) throw new EOFException();
            }
            byte[] payload = in.readNBytes(len);
            if (payload.length < len) throw new EOFException();
            if (masked) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
            }
            if (opcode == 0x8) return null; // close frame
            return new String(payload, StandardCharsets.UTF_8);
        }

        private static int readByte(InputStream in) throws IOException {
            int v = in.read();
            if (v == -1) throw new EOFException();
            return v;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            dropCurrentClient();
            serverSocket.close();
        }
    }
}
