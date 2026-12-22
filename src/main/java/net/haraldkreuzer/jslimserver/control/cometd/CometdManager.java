package net.haraldkreuzer.jslimserver.control.cometd;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/**
 * The Cometd transport (Perl: Slim::Web::Cometd::Manager): clients, Bayeux channels, the queued events and their
 * delivery over streaming or long-polling. All mutable state of one client lives in a single {@link ClientSession},
 * guarded atomically by its monitor so removal, streaming chunks, and long-poll registration never race or leak.
 */
@Component
public class CometdManager {

    private static final Logger log = LoggerFactory.getLogger(CometdManager.class);
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static final class ClientSession {
        final String id;
        final List<String> channels = new CopyOnWriteArrayList<>();
        final Deque<ObjectNode> pending = new ArrayDeque<>();
        ObjectNode firstEvent;
        Sinks.Many<byte[]> streamingSink;
        Runnable longPollListener;
        ScheduledFuture<?> longPollTimeout;
        ScheduledFuture<?> autoKillTask;
        /** Incremented on every data event queued; lets awaitLongPoll detect events arriving mid-connect */
        long dataVersion;
        boolean removed;

        ClientSession(String id) {
            this.id = id;
        }
    }

    private final Map<String, ClientSession> sessions = new ConcurrentHashMap<>();

    /** The long-poll timeouts and the auto-kill of clients that do not come back */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4, r -> {
        Thread t = new Thread(r, "cometd-timer");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

    // ---- Client management ----

    public void addClient(String clientId) {
        if (clientId != null) sessions.computeIfAbsent(clientId, ClientSession::new);
    }

    public boolean isValidClientId(String clientId) {
        return clientId != null && sessions.containsKey(clientId);
    }

    public void removeClient(String clientId) {
        if (clientId == null) return;
        ClientSession session = sessions.remove(clientId);
        if (session == null) return;
        Sinks.Many<byte[]> sinkToClose;
        synchronized (session) {
            session.removed = true;
            session.channels.clear();
            session.pending.clear();
            session.firstEvent = null;
            if (session.autoKillTask != null) {
                session.autoKillTask.cancel(false);
                session.autoKillTask = null;
            }
            if (session.longPollTimeout != null) {
                session.longPollTimeout.cancel(false);
                session.longPollTimeout = null;
            }
            session.longPollListener = null;
            sinkToClose = session.streamingSink;
            session.streamingSink = null;
        }
        if (sinkToClose != null) sinkToClose.tryEmitComplete();
        log.info("Client {} removed", clientId);
    }

    /**
     * Perl: requestCallback — reads channel from request source, queues event to CometD manager.
     * Called after __autoexecute has re-run the statusQuery and populated request.results.
     */
    public void requestCallback(String cometdClientId, String responseChannel, ObjectNode data) {
        if (isValidClientId(cometdClientId)) {
            queueEvents(cometdClientId, List.of(buildEvent(responseChannel, null, data)));
        }
    }

    /**
     * Perl: requestCallback of a plain subscription — the notification as an array (renderAsArray) on the response
     * channel. Java sends it without id and ext; the clients read only channel and data.
     */
    public void notificationCallback(String cometdClientId, String responseChannel, List<?> notification) {
        if (!isValidClientId(cometdClientId)) return;
        ObjectNode event = MAPPER.createObjectNode();
        event.put("channel", responseChannel);
        event.set("data", MAPPER.valueToTree(notification));
        queueEvents(cometdClientId, List.of(event));
    }

    /**
     * Builds a CometD event object — equivalent to Perl's requestCallback output.
     * Format: {channel, id?, data, ext:{priority:""}}
     */
    public ObjectNode buildEvent(String channel, String id, ObjectNode data) {
        ObjectNode event = MAPPER.createObjectNode();
        event.put("channel", channel);
        if (id != null && !id.isEmpty()) event.put("id", id);
        event.set("data", data);
        ObjectNode ext = MAPPER.createObjectNode();
        ext.put("priority", "");
        event.set("ext", ext);
        return event;
    }

    // ---- Bayeux subscriptions ----

    public void addChannels(String clientId, List<String> channels) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session != null) session.channels.addAll(channels);
    }

    public void removeChannels(String clientId, List<String> channels) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session != null) session.channels.removeAll(channels);
    }

    // ---- Event queuing ----

    /**
     * Queues events for a client. If the client has an active streaming sink or long-poll
     * listener, the events are delivered immediately; otherwise they wait for the next connect.
     * Ignored if the client is unknown or already removed.
     */
    public void queueEvents(String clientId, List<ObjectNode> events) {
        if (clientId == null || events == null || events.isEmpty()) return;
        ClientSession session = sessions.get(clientId);
        if (session == null) return;

        Runnable listenerToWake = null;
        synchronized (session) {
            if (session.removed) return;
            session.pending.addAll(events);
            session.dataVersion++;

            if (session.streamingSink != null) {
                List<ObjectNode> drained = drainLocked(session);
                if (!drained.isEmpty()) emitChunkLocked(session, session.streamingSink, drained);
                return;
            }
            if (session.longPollListener != null) {
                listenerToWake = session.longPollListener;
                session.longPollListener = null;
                cancelLongPollTimeoutLocked(session);
            }
        }
        if (listenerToWake != null) listenerToWake.run();
    }

    /** Atomically removes and returns all pending events for a client. */
    public List<ObjectNode> drainPendingEvents(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return Collections.emptyList();
        synchronized (session) {
            return drainLocked(session);
        }
    }

    private static List<ObjectNode> drainLocked(ClientSession session) {
        if (session.pending.isEmpty()) return Collections.emptyList();
        List<ObjectNode> result = new ArrayList<>(session.pending);
        session.pending.clear();
        return result;
    }

    public boolean hasPendingEvents(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return false;
        synchronized (session) {
            return !session.pending.isEmpty();
        }
    }

    // ---- First-event slot & connect preparation ----

    public void setFirstEvent(String clientId, ObjectNode event) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null || event == null) return;
        synchronized (session) {
            if (!session.removed) session.firstEvent = event;
        }
    }

    public ObjectNode removeFirstEvent(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return null;
        synchronized (session) {
            ObjectNode first = session.firstEvent;
            session.firstEvent = null;
            return first;
        }
    }

    /**
     * Atomically records the connect response and queues batch meta responses without counting those meta responses as
     * pending data events. Returns {@code -1} if data events were already waiting, otherwise the session's current
     * data version token to pass to {@link #awaitLongPoll}.
     */
    public long prepareConnect(String clientId, ObjectNode connectResponse, List<ObjectNode> batchResponses) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return -1L;
        synchronized (session) {
            if (session.removed) return -1L;
            session.firstEvent = connectResponse;
            boolean hadData = !session.pending.isEmpty();
            if (batchResponses != null && !batchResponses.isEmpty()) {
                session.pending.addAll(batchResponses);
            }
            return hadData ? -1L : session.dataVersion;
        }
    }

    // ---- Streaming ----

    /**
     * Registers a streaming sink for a client and immediately emits the first chunk
     * (connect response + any pending events). This is the initial flush of data
     * that starts the Jive streaming session.
     */
    public void registerStreamingSink(String clientId, Sinks.Many<byte[]> sink) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) {
            sink.tryEmitComplete();
            return;
        }
        Sinks.Many<byte[]> previous;
        synchronized (session) {
            if (session.removed) {
                sink.tryEmitComplete();
                return;
            }
            previous = session.streamingSink;
            session.streamingSink = sink;

            List<ObjectNode> initial = new ArrayList<>();
            if (session.firstEvent != null) {
                initial.add(session.firstEvent);
                session.firstEvent = null;
            }
            initial.addAll(drainLocked(session));
            if (!initial.isEmpty()) emitChunkLocked(session, sink, initial);
        }
        if (previous != null && previous != sink) previous.tryEmitComplete();
    }

    public void closeStreamingSink(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return;
        Sinks.Many<byte[]> sink;
        synchronized (session) {
            sink = session.streamingSink;
            session.streamingSink = null;
        }
        if (sink != null) sink.tryEmitComplete();
    }

    /**
     * Closes the sink only if it is still the client's current one.
     * @return false if a newer streaming connection has replaced it (or the client is gone)
     */
    public boolean closeStreamingSink(String clientId, Sinks.Many<byte[]> sink) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return false;
        synchronized (session) {
            if (session.streamingSink != sink) return false;
            session.streamingSink = null;
        }
        sink.tryEmitComplete();
        return true;
    }

    /**
     * Writes the events to the sink as one chunk; under the session's lock. A sink that has ended (its connection went
     * before it was closed here) takes nothing: the events go back, before any queued meanwhile, for the next
     * connection.
     */
    private void emitChunkLocked(ClientSession session, Sinks.Many<byte[]> sink, List<ObjectNode> events) {
        byte[] bytes;
        try {
            ArrayNode array = MAPPER.createArrayNode();
            events.forEach(array::add);
            bytes = MAPPER.writeValueAsBytes(array);
        } catch (Exception e) {
            log.error("Failed to serialize streaming chunk", e);
            return;
        }
        Sinks.EmitResult result = sink.tryEmitNext(bytes);
        if (result.isFailure()) {
            log.debug("Streaming sink of {} took no chunk ({}): the events wait for the next connection", session.id,
                    result);
            for (int i = events.size() - 1; i >= 0; i--) {
                session.pending.addFirst(events.get(i));
            }
            if (session.streamingSink == sink) session.streamingSink = null;
        } else {
            log.debug("STREAM CHUNK: {}", new String(bytes));
        }
    }

    // ---- Long-polling ----

    /**
     * Atomically registers a long-poll waiter and its timeout unless data events arrived since {@code expectedVersion}
     * (or {@code expectedVersion < 0} / {@code timeout <= 0}), in which case {@code onEvent} runs immediately.
     */
    public void awaitLongPoll(String clientId, long expectedVersion, Duration timeout, Runnable onEvent) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) {
            onEvent.run();
            return;
        }
        boolean fireNow;
        synchronized (session) {
            fireNow = session.removed || expectedVersion < 0 || session.dataVersion != expectedVersion
                    || timeout == null || !timeout.isPositive();
            if (!fireNow) {
                session.longPollListener = onEvent;
                cancelLongPollTimeoutLocked(session);
                session.longPollTimeout = scheduler.schedule(() -> fireLongPollTimeout(session, onEvent),
                        timeout.toMillis(), TimeUnit.MILLISECONDS);
            }
        }
        if (fireNow) onEvent.run();
    }

    private static void fireLongPollTimeout(ClientSession session, Runnable expectedListener) {
        boolean fire;
        synchronized (session) {
            fire = !session.removed && session.longPollListener == expectedListener;
            if (fire) {
                session.longPollListener = null;
                session.longPollTimeout = null;
            }
        }
        if (fire) expectedListener.run();
    }

    /** Answers a long-poll that is still held for the client (a newer connect replaces it). */
    public void flushLongPoll(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return;
        Runnable listener;
        synchronized (session) {
            listener = session.longPollListener;
            session.longPollListener = null;
            cancelLongPollTimeoutLocked(session);
        }
        if (listener != null) listener.run();
    }

    public void removeLongPollListener(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return;
        synchronized (session) {
            session.longPollListener = null;
        }
    }

    public void cancelLongPollTimeout(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return;
        synchronized (session) {
            cancelLongPollTimeoutLocked(session);
        }
    }

    private static void cancelLongPollTimeoutLocked(ClientSession session) {
        if (session.longPollTimeout != null) {
            session.longPollTimeout.cancel(false);
            session.longPollTimeout = null;
        }
    }

    // ---- Auto-kill ----

    public void scheduleAutoKill(String clientId, Duration delay, Runnable action) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return;
        synchronized (session) {
            if (session.removed) return;
            if (session.autoKillTask != null) session.autoKillTask.cancel(false);
            session.autoKillTask = scheduler.schedule(action, delay.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    public void cancelAutoKill(String clientId) {
        ClientSession session = clientId != null ? sessions.get(clientId) : null;
        if (session == null) return;
        synchronized (session) {
            if (session.autoKillTask != null) {
                session.autoKillTask.cancel(false);
                session.autoKillTask = null;
            }
        }
    }

    // ---- Channel-based delivery ----

    /** Delivers an event to all clients subscribed to a matching Bayeux channel. */
    public void deliverToChannel(String channel, ObjectNode event) {
        for (ClientSession session : sessions.values()) {
            boolean matches = session.channels.stream().anyMatch(sub -> channelMatches(sub, channel));
            if (matches) {
                queueEvents(session.id, List.of(event));
            }
        }
    }

    private boolean channelMatches(String subscription, String channel) {
        if (subscription.equals(channel)) return true;
        if (subscription.endsWith("/**")) {
            String prefix = subscription.substring(0, subscription.length() - 3);
            return channel.startsWith(prefix + "/") || channel.equals(prefix);
        }
        if (subscription.endsWith("/*")) {
            String prefix = subscription.substring(0, subscription.length() - 2);
            if (!channel.startsWith(prefix + "/")) return false;
            String rest = channel.substring(prefix.length() + 1);
            return !rest.contains("/");
        }
        return false;
    }

    public Set<String> getValidClients() {
        return Collections.unmodifiableSet(sessions.keySet());
    }
}
