package net.haraldkreuzer.jslimserver.plugins.spotify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Pure Java 25 WebSocket client for the local Spotify Soloist control API.
 * Runs its connection and exponential-backoff reconnect loop on a virtual thread, reassembles fragmented text frames,
 * serializes outgoing command frames and parses incoming messages into {@link SoloistEvent}s.
 */
public final class SoloistWebSocketClient implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(SoloistWebSocketClient.class);

    static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration DEFAULT_INITIAL_BACKOFF = Duration.ofMillis(250);
    static final Duration DEFAULT_MAX_BACKOFF = Duration.ofSeconds(5);

    private final String label;
    private final Supplier<Optional<URI>> endpointSupplier;
    private final Consumer<SoloistEvent> eventListener;
    private final Runnable onConnected;
    private final Runnable onDisconnected;
    private final Duration connectTimeout;
    private final Duration initialBackoff;
    private final Duration maxBackoff;

    private final HttpClient httpClient;
    private final AtomicReference<WebSocket> activeSocket = new AtomicReference<>();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object sendLock = new Object();
    private CompletableFuture<Void> sendChain = CompletableFuture.completedFuture(null);
    private volatile Thread loopThread;

    public SoloistWebSocketClient(String label, Supplier<Optional<URI>> endpointSupplier,
                                  Consumer<SoloistEvent> eventListener) {
        this(label, endpointSupplier, eventListener, () -> { }, () -> { },
                DEFAULT_CONNECT_TIMEOUT, DEFAULT_INITIAL_BACKOFF, DEFAULT_MAX_BACKOFF);
    }

    public SoloistWebSocketClient(String label, Supplier<Optional<URI>> endpointSupplier,
                                  Consumer<SoloistEvent> eventListener, Runnable onConnected, Runnable onDisconnected,
                                  Duration connectTimeout, Duration initialBackoff, Duration maxBackoff) {
        this.label = Objects.requireNonNull(label, "label");
        this.endpointSupplier = Objects.requireNonNull(endpointSupplier, "endpointSupplier");
        this.eventListener = Objects.requireNonNull(eventListener, "eventListener");
        this.onConnected = onConnected != null ? onConnected : () -> { };
        this.onDisconnected = onDisconnected != null ? onDisconnected : () -> { };
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.initialBackoff = Objects.requireNonNull(initialBackoff, "initialBackoff");
        this.maxBackoff = Objects.requireNonNull(maxBackoff, "maxBackoff");
        this.httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    }

    /**
     * Reads Soloist's local WebSocket endpoint from {@code <dataDir>/ws.port} (and optional {@code ws.addr},
     * defaulting to {@code 127.0.0.1}).
     */
    public static Optional<URI> readEndpoint(Path dataDir) {
        if (dataDir == null) return Optional.empty();
        Path portFile = dataDir.resolve("ws.port");
        if (!Files.isRegularFile(portFile)) return Optional.empty();
        try {
            String portText = Files.readString(portFile).trim();
            int port = Integer.parseInt(portText);
            if (port <= 0 || port > 65535) return Optional.empty();
            String addr = "127.0.0.1";
            Path addrFile = dataDir.resolve("ws.addr");
            if (Files.isRegularFile(addrFile)) {
                String readAddr = Files.readString(addrFile).trim();
                if (!readAddr.isEmpty()) addr = readAddr;
            }
            return Optional.of(URI.create("ws://" + addr + ":" + port));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Starts the background connection/reconnect loop on a virtual thread. Idempotent. */
    public void start() {
        if (!started.compareAndSet(false, true) || closed.get()) return;
        loopThread = Thread.ofVirtual().name("soloist-ws-" + label).start(this::connectionLoop);
    }

    public boolean isConnected() {
        WebSocket ws = activeSocket.get();
        return ws != null && !ws.isOutputClosed() && !ws.isInputClosed();
    }

    /**
     * Enqueues a JSON command frame on the active WebSocket without overlapping sends.
     *
     * @return {@code true} if an active socket accepted the command for sending, {@code false} if disconnected
     */
    public boolean send(String commandJson) {
        WebSocket ws = activeSocket.get();
        if (ws == null || ws.isOutputClosed() || closed.get()) return false;
        synchronized (sendLock) {
            sendChain = sendChain
                    .handle((ignored, error) -> (Void) null)
                    .thenCompose(ignored -> ws.sendText(commandJson, true)
                            .orTimeout(5, TimeUnit.SECONDS)
                            .handle((sent, err) -> {
                                if (err != null && !closed.get()) {
                                    LOGGER.debug("{}: failed to send Soloist command: {}", label, err.getMessage());
                                }
                                return null;
                            }));
        }
        return true;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        WebSocket ws = activeSocket.getAndSet(null);
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "shutdown")
                        .orTimeout(1, TimeUnit.SECONDS)
                        .exceptionally(err -> {
                            ws.abort();
                            return null;
                        });
            } catch (RuntimeException e) {
                ws.abort();
            }
        }
        Thread thread = loopThread;
        if (thread != null) thread.interrupt();
        httpClient.shutdownNow();
    }

    private void connectionLoop() {
        long backoffMs = Math.max(10L, initialBackoff.toMillis());
        long maxBackoffMs = Math.max(backoffMs, maxBackoff.toMillis());

        while (!closed.get() && !Thread.currentThread().isInterrupted()) {
            Optional<URI> endpoint = endpointSupplier.get();
            if (endpoint.isEmpty()) {
                if (!sleepBackoff(backoffMs)) break;
                backoffMs = Math.min(maxBackoffMs, backoffMs * 2);
                continue;
            }

            CountDownLatch disconnected = new CountDownLatch(1);
            FrameListener listener = new FrameListener(disconnected);
            WebSocket ws = null;
            boolean connected = false;
            try {
                ws = httpClient.newWebSocketBuilder()
                        .connectTimeout(connectTimeout)
                        .buildAsync(endpoint.get(), listener)
                        .get(connectTimeout.toMillis() + 1000L, TimeUnit.MILLISECONDS);
                if (closed.get()) {
                    ws.abort();
                    break;
                }
                activeSocket.set(ws);
                connected = true;
                backoffMs = Math.max(10L, initialBackoff.toMillis());
                LOGGER.debug("{}: connected to Soloist WebSocket {}", label, endpoint.get());
                notifySafe(onConnected);
                disconnected.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (ws != null) ws.abort();
                break;
            } catch (Exception e) {
                if (!closed.get()) {
                    LOGGER.debug("{}: Soloist WebSocket connection failed ({}): {}", label, endpoint.get(), e.getMessage());
                }
            } finally {
                if (ws != null) activeSocket.compareAndSet(ws, null);
                if (connected) notifySafe(onDisconnected);
            }

            if (closed.get()) break;
            if (!sleepBackoff(backoffMs)) break;
            backoffMs = Math.min(maxBackoffMs, backoffMs * 2);
        }
    }

    private boolean sleepBackoff(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void notifySafe(Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException e) {
            LOGGER.warn("{}: callback threw exception", label, e);
        }
    }

    private final class FrameListener implements WebSocket.Listener {

        private final CountDownLatch disconnected;
        private final StringBuilder buffer = new StringBuilder(512);

        private FrameListener(CountDownLatch disconnected) {
            this.disconnected = disconnected;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String message = buffer.toString();
                buffer.setLength(0);
                SoloistEvent.parse(message).ifPresent(event -> {
                    try {
                        eventListener.accept(event);
                    } catch (RuntimeException e) {
                        LOGGER.warn("{}: Soloist event listener failed for {}", label, event, e);
                    }
                });
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            activeSocket.compareAndSet(webSocket, null);
            disconnected.countDown();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            if (!closed.get()) {
                LOGGER.debug("{}: Soloist WebSocket error: {}", label, error.getMessage());
            }
            activeSocket.compareAndSet(webSocket, null);
            disconnected.countDown();
        }
    }
}
