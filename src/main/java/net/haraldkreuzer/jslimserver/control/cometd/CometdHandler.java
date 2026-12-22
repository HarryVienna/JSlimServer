package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.control.dispatch.AcceptLanguage;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.control.dispatch.PushTarget;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.*;

/**
 * WebFlux handler for POST /cometd — equivalent to Perl's Slim::Web::Cometd.
 *
 * Parses the Bayeux message batch, dispatches each message to the appropriate
 * handler, then sends a streaming or long-poll response.
 *
 * Also owns the requestCallback equivalent (notifyPlayerStatus, notifyServerStatus):
 * Perl: sub requestCallback { ... $manager->queue_events($clid, $events) }
 * These are called by StatusPushes (= statusQuery_filter + __autoexecute), also for the player connect/disconnect
 * events of core.connect PlayerConnections.
 */
@Component
public class CometdHandler {

    private static final Logger log = LoggerFactory.getLogger(CometdHandler.class);

    private static final String PROTOCOL_VERSION   = "1.0";
    private static final int    LONG_POLL_TIMEOUT  = 60_000;
    private static final int    LONG_POLL_AUTOKILL = 180_000;
    private static final int    STREAM_RETRY_DELAY = 5_000;
    private static final int    STREAM_AUTOKILL    = 10_000;

    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
            .enable(JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES)
            .build();

    private final CometdManager             manager;
    private final RequestManager            requestManager;
    private final StatusPushes              statusPushes;
    private final NotificationPushes        notificationPushes;
    private final Scheduler                 blockingScheduler;
    private final Translations translations;

    public CometdHandler(CometdManager manager, RequestManager requestManager,
                         StatusPushes statusPushes, NotificationPushes notificationPushes,
                         Scheduler blockingScheduler, Translations translations) {
        this.translations = translations;
        this.manager              = manager;
        this.requestManager       = requestManager;
        this.statusPushes         = statusPushes;
        this.notificationPushes   = notificationPushes;
        this.blockingScheduler    = blockingScheduler;
    }

    // =========================================================================
    // Entry point
    // =========================================================================

    public Mono<ServerResponse> handleCometd(ServerRequest request) {
        return request.bodyToMono(String.class)
                .switchIfEmpty(Mono.just("[]"))
                // Switch to a virtual thread that can do blocking work (DB queries, JPA).
                .publishOn(blockingScheduler)
                .flatMap(body -> {
                    log.debug("COMETD IN: {}", body);
                    try {
                        JsonNode json = mapper.readTree(body);
                        if (!json.isArray()) return badRequest("bayeux message not an array");
                        return processMessages(request, json);
                    } catch (Exception e) {
                        log.error("JSON parse error", e);
                        return badRequest(e.getMessage());
                    }
                });
    }

    // =========================================================================
    // Message processing — Perl: Cometd.pm handleRequest()
    // =========================================================================

    private Mono<ServerResponse> processMessages(ServerRequest httpRequest, JsonNode messages) {
        // Perl: "Detect the language Jive wants content returned in"
        Language language = AcceptLanguage.of(httpRequest.headers().firstHeader("Accept-Language"),
                translations.languages());
        String clientId = null;
        List<ObjectNode> responses = new ArrayList<>();
        JsonNode connectMsg   = null;
        String connectMsgId   = null;

        boolean stopProcessing = false;
        for (JsonNode msg : messages) {
            if (stopProcessing) break;
            if (!msg.isObject()) return badRequest("bayeux event not a hash");

            String channel = msg.path("channel").asString("");
            String msgId   = msg.path("id").asString("");

            if ("/meta/handshake".equals(channel)) {
                clientId = UUID.randomUUID().toString().replace("-", "");
                manager.addClient(clientId);
                responses.add(buildHandshakeResponse(msgId, clientId));
                log.info("Handshake: assigned clientId={}", clientId);
                continue;
            }

            if (clientId == null) {
                clientId = msg.has("clientId")
                        ? msg.path("clientId").asString()
                        : extractClientIdFromData(msg, channel);
                if (clientId == null) {
                    log.warn("No clientId for channel={}", channel);
                    responses.add(error(msgId, channel, "No clientId found"));
                    break;
                }
            }

            if (!manager.isValidClientId(clientId)) {
                log.warn("Invalid clientId={} on channel={}", clientId, channel);
                responses.add(invalidClientId(msgId, channel));
                break;
            }

            switch (channel) {
                case "/meta/connect", "/meta/reconnect" -> {
                    connectMsg   = msg;
                    connectMsgId = msgId;
                    manager.cancelAutoKill(clientId);
                    // Perl: register_connection replaces the client's connection. A long-poll still held
                    // from an earlier connect is answered now, with its own connect response.
                    manager.flushLongPoll(clientId);
                }
                case "/meta/disconnect" -> {
                    responses.add(buildDisconnectResponse(msgId, clientId));
                    disconnectClient(clientId);
                }
                case "/meta/subscribe"   -> responses.addAll(handleMetaSubscribe(msg, clientId, msgId));
                case "/meta/unsubscribe" -> responses.addAll(handleMetaUnsubscribe(msg, clientId, msgId));
                case "/slim/subscribe"   -> {
                    List<ObjectNode> subscribeResult = handleSlimSubscribe(msg, clientId, msgId, language);
                    responses.addAll(subscribeResult);
                    // Perl: the client stops processing responses after an error with reconnect advice,
                    // so stop processing further requests (last)
                    if (subscribeResult.stream().anyMatch(n -> n.has("advice"))) stopProcessing = true;
                }
                case "/slim/unsubscribe" -> responses.add(handleSlimUnsubscribe(msg, clientId, msgId));
                case "/slim/request"     -> responses.addAll(handleSlimRequest(msg, clientId, msgId, language));
                default -> {
                    if (!channel.startsWith("/service/")) {
                        manager.deliverToChannel(channel, (ObjectNode) msg);
                    }
                    responses.add(success(msgId, channel));
                }
            }
        }

        if (connectMsg != null) {
            boolean streaming = "streaming".equals(connectMsg.path("connectionType").asString());
            ObjectNode connectResponse = buildConnectResponse(connectMsgId, clientId,
                    connectMsg.path("channel").asString(), streaming);

            // Perl: a long-poll is answered at once only if data events are waiting (has_pending_events, and the
            // requestCallback deliveries of this batch). The batch's own meta responses are queued afterwards
            // and go out with the held response.
            long expectedVersion = manager.prepareConnect(clientId, connectResponse, responses);

            if (streaming) {
                log.info("Streaming connect for clientId={}", clientId);
                return handleStreamingConnect(clientId);
            } else {
                log.info("Long-poll connect for clientId={}", clientId);
                return handleLongPollingConnect(clientId, connectMsg, expectedVersion);
            }
        }

        return sendImmediate(clientId, responses);
    }

    // =========================================================================
    // slim/subscribe — Perl: Cometd.pm /slim/subscribe handling
    // =========================================================================

    /**
     * Handles /slim/subscribe.
     *
     * If the request args contain "subscribe:N" it's a request+subscribe (auto-refresh).
     * If not, it's a plain subscription — Perl calls Request::subscribe() with a callback
     * that fires renderAsArray on each update. The subscriptions are StatusPushes' (status,
     * serverstatus) and NotificationPushes' (menustatus, displaystatus); the initial response goes out now.
     *
     * Perl: handleRequest(type='subscribe') → if no 'subscribe:' → plain subscription
     */
    private List<ObjectNode> handleSlimSubscribe(JsonNode msg, String clientId, String msgId, Language language) {
        List<ObjectNode> result = new ArrayList<>();
        JsonNode data           = msg.path("data");
        String responseChannel  = data.path("response").asString("");
        JsonNode requestArray   = data.path("request");

        if (responseChannel.isEmpty() || requestArray.isMissingNode()) {
            result.add(error(msgId, "/slim/subscribe", "request or response missing"));
            return result;
        }

        log.debug("/slim/subscribe clientId={} response={} request={}", clientId, responseChannel, requestArray);

        // Extract mac and args from ["mac", ["cmd", "arg1", ...]]
        String mac  = requestArray.isArray() && requestArray.size() > 0
                ? requestArray.get(0).asString("") : "";
        JsonNode argsNode = requestArray.isArray() && requestArray.size() > 1
                ? requestArray.get(1) : mapper.createArrayNode();
        String cmd = argsNode.isArray() && argsNode.size() > 0
                ? argsNode.get(0).asString("") : "";

        // Perl: Slim::Control::Request->new($clientid, $args)
        Request req = requestManager.newRequest(mac.isEmpty() ? null : mac, toRequestLine(argsNode));
        // Perl: languageOverride of the client, or of the request without one
        req.setLanguage(language);

        // Perl: handleRequest — 'invalid request: <status>'; errorNeedClient adds reconnect advice
        // ("Let the client pick the interval to give SlimProto a chance to reconnect.")
        if (req.isStatusError()) {
            ObjectNode err = error(msgId, "/slim/subscribe", "invalid request: " + req.getStatus().getText());
            if (req.getStatus() == RequestStatus.MISSING_CLIENT) {
                log.warn("errorNeedsClient: {} {}", mac, argsNode);
                ObjectNode advice = mapper.createObjectNode();
                advice.put("reconnect", "retry");
                err.set("advice", advice);
            }
            result.add(err);
            return result;
        }
        // Perl: handleRequest — $request->fixEncoding; $request->connectionID($clid)
        req.fixEncoding();
        req.setConnection(new CometdConnection(clientId));

        List<ObjectNode> events = new ArrayList<>();
        CometdTarget target = new CometdTarget(clientId, responseChannel);

        if (req.isSubscribable()) {
            // Perl: registerAutoExecute in statusQuery / serverstatusQuery (and subscribable plugin queries) —
            // subscribe:N pushes every N seconds too (the progress bar of the Jive clients)
            requestManager.execute(req);
            if (req.isStatusError()) return List.of(requestFailed(msgId, "/slim/subscribe", req));
            events.add(manager.buildEvent(responseChannel, null, resultsToNode(req)));
            statusPushes.subscribe(target, req, subscribeTimeout(req));
        } else {
            switch (cmd) {
                case "menustatus" ->
                    // Perl: a plain subscription to ['menustatus'] notifications — nothing is sent now;
                    // JiveHomeMenu.notify pushes ['menustatus', $menu, $action, $id] when menus change.
                    // (The Radio fetches the menu itself with "menu 0 100 direct:1".)
                    notificationPushes.subscribeMenuStatus(target, NotificationPushes.Follows.ofMac(mac));
                case "date", "firmwareupgrade" -> {
                    requestManager.execute(req);
                    if (req.isStatusError()) return List.of(requestFailed(msgId, "/slim/subscribe", req));
                    events.add(manager.buildEvent(responseChannel, null, resultsToNode(req)));
                }
                case "displaystatus" ->
                    // Perl: displaystatusQuery, the branch of a new subscription — no results now; the subscription
                    // sets the notifyLevel of the player's display (update/bits are not implemented, see
                    // NotificationPushes.subscribeDisplayStatus)
                    notificationPushes.subscribeDisplayStatus(target, req);
                default -> log.info("Unhandled slim/subscribe cmd={}", cmd);
            }
        }

        result.add(success(msgId, "/slim/subscribe"));
        // Perl: requestCallback → queue_events/deliver_events — data goes to the client's connection (stream or
        // held long-poll); without one it waits and sendResponse adds it to this response.
        manager.queueEvents(clientId, events);
        return result;
    }

    // =========================================================================
    // slim/request — Perl: Cometd.pm /slim/request handling
    // =========================================================================

    /**
     * Handles /slim/request — one-shot command or query.
     * Perl: handleRequest(type='request') → Request->new → execute → requestCallback
     */
    private List<ObjectNode> handleSlimRequest(JsonNode msg, String clientId, String msgId, Language language) {
        List<ObjectNode> result = new ArrayList<>();
        JsonNode data          = msg.path("data");
        String responseChannel = data.path("response").asString("");
        JsonNode requestArray  = data.path("request");

        if (responseChannel.isEmpty() || requestArray.isMissingNode()) {
            result.add(error(msgId, "/slim/request", "request or response missing"));
            return result;
        }

        log.debug("/slim/request clientId={} response={} request={}", clientId, responseChannel, requestArray);

        // Perl: if id=0, caller doesn't want a response
        boolean wantsResponse = !msgId.isEmpty() && !"0".equals(msgId);

        String mac  = requestArray.isArray() && requestArray.size() > 0
                ? requestArray.get(0).asString("") : "";
        JsonNode argsNode = requestArray.isArray() && requestArray.size() > 1
                ? requestArray.get(1) : mapper.createArrayNode();

        // Perl: Slim::Control::Request->new($clientid, $args); $request->execute
        Request req = requestManager.newRequest(mac.isEmpty() ? null : mac, toRequestLine(argsNode));
        // Perl: languageOverride of the client, or of the request without one
        req.setLanguage(language);
        if (req.isStatusError()) {
            // Perl: push @errors, { channel => '/slim/request', error => 'invalid request: ...', id => $id }
            result.add(error(msgId, "/slim/request", "invalid request: " + req.getStatus().getText()));
            return result;
        }
        // Perl: handleRequest — $request->fixEncoding; remember the response channel (source), which the commands
        // read to give feedback to the Jive session (favorites add, playlists delete …), and the connection
        req.fixEncoding();
        req.setSource(responseChannel + "|" + clientId);
        req.setConnection(new CometdConnection(clientId));
        requestManager.execute(req);

        // Perl: handleRequest — after execute an error goes back instead of the answer, also without id
        if (req.isStatusError()) {
            result.add(requestFailed(msgId, "/slim/request", req));
            return result;
        }

        // ACK — only if caller wants a response
        if (!wantsResponse) return result;

        result.add(success(msgId, "/slim/request"));
        // Perl: requestCallback — see handleSlimSubscribe; a request still processing calls back when it is done
        req.whenDone().thenAccept(done -> manager.queueEvents(clientId,
                List.of(manager.buildEvent(responseChannel, msgId, resultsToNode(done)))));
        return result;
    }

    // =========================================================================
    // slim/unsubscribe
    // =========================================================================

    private ObjectNode handleSlimUnsubscribe(JsonNode msg, String clientId, String msgId) {
        JsonNode data = msg.path("data");
        String channel = data.path("unsubscribe").asString("");
        if (!channel.isEmpty()) {
            statusPushes.unsubscribe(clientId, sub -> sub.target() instanceof CometdTarget t && t.channel().equals(channel));
            notificationPushes.unsubscribe(clientId, target -> target instanceof CometdTarget t && t.channel().equals(channel));
        }
        ObjectNode node = mapper.createObjectNode();
        node.put("channel",   "/slim/unsubscribe");
        node.put("clientId",  clientId);
        node.put("id",        msgId);
        node.put("successful", true);
        node.set("data", data);
        return node;
    }

    // =========================================================================
    // Streaming connect
    // =========================================================================

    private Mono<ServerResponse> handleStreamingConnect(String clientId) {
        Sinks.Many<byte[]> sink = Sinks.many().unicast().onBackpressureBuffer();
        manager.registerStreamingSink(clientId, sink);

        // Perl: webCloseHandler — only the client's current connection counts. A connection that a newer
        // streaming connect has replaced ends here too and must neither remove the new sink nor start the
        // disconnect timer.
        Flux<byte[]> responseBody = sink.asFlux()
                .doFinally(signal -> {
                    if (manager.closeStreamingSink(clientId, sink)) {
                        log.info("Streaming body ended ({}) for clientId={}", signal, clientId);
                        manager.scheduleAutoKill(clientId,
                                Duration.ofMillis(STREAM_AUTOKILL),
                                () -> disconnectClient(clientId));
                    } else {
                        log.debug("Replaced streaming body ended ({}) for clientId={}", signal, clientId);
                    }
                });

        return ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(responseBody, byte[].class);
    }

    // =========================================================================
    // Long-polling connect
    // =========================================================================

    /** Perl: handler, /meta/connect with connectionType long-polling — holds the response up to the timeout. */
    private Mono<ServerResponse> handleLongPollingConnect(String clientId, JsonNode connectMsg, long expectedVersion) {
        int timeout = LONG_POLL_TIMEOUT;
        if (connectMsg.has("advice") && connectMsg.path("advice").has("timeout")) {
            timeout = connectMsg.path("advice").path("timeout").asInt(LONG_POLL_TIMEOUT);
        }
        final Duration wait = Duration.ofMillis(Math.max(0, timeout));

        return Mono.create(sink -> {
            Runnable flush = () -> buildLongPollResponse(clientId)
                    .subscribe(sink::success, sink::error);
            manager.awaitLongPoll(clientId, expectedVersion, wait, flush);
        });
    }

    private Mono<ServerResponse> buildLongPollResponse(String clientId) {
        List<ObjectNode> events = new ArrayList<>();
        ObjectNode first = manager.removeFirstEvent(clientId);
        if (first != null) events.add(first);
        events.addAll(manager.drainPendingEvents(clientId));

        manager.removeLongPollListener(clientId);
        manager.cancelLongPollTimeout(clientId);
        manager.scheduleAutoKill(clientId,
                Duration.ofMillis(LONG_POLL_AUTOKILL),
                () -> disconnectClient(clientId));

        return toJsonResponse(events);
    }

    // =========================================================================
    // Immediate response
    // =========================================================================

    private Mono<ServerResponse> sendImmediate(String clientId, List<ObjectNode> events) {
        if (clientId != null) {
            // Do not steal firstEvent here — it belongs exclusively to an active /meta/connect long-poll
            events.addAll(manager.drainPendingEvents(clientId));
        }
        return toJsonResponse(events);
    }

    private Mono<ServerResponse> toJsonResponse(List<ObjectNode> events) {
        ArrayNode array = mapper.createArrayNode();
        events.forEach(array::add);
        String json = array.toString();
        log.debug("COMETD OUT: {}", json);
        return ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(json);
    }

    // =========================================================================
    // Bayeux meta handlers
    // =========================================================================

    private ObjectNode buildHandshakeResponse(String msgId, String clientId) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id",       msgId);
        node.put("channel",  "/meta/handshake");
        node.put("version",  PROTOCOL_VERSION);
        ArrayNode types = node.putArray("supportedConnectionTypes");
        types.add("long-polling");
        types.add("streaming");
        node.put("clientId",   clientId);
        node.put("successful", true);
        ObjectNode advice = mapper.createObjectNode();
        advice.put("reconnect", "retry");
        advice.put("interval",  0);
        advice.put("timeout",   LONG_POLL_TIMEOUT);
        node.set("advice", advice);
        return node;
    }

    private ObjectNode buildConnectResponse(String msgId, String clientId,
                                             String channel, boolean streaming) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id",         msgId);
        node.put("channel",    channel);
        node.put("clientId",   clientId);
        node.put("successful", true);
        ObjectNode advice = mapper.createObjectNode();
        advice.put("interval", streaming ? STREAM_RETRY_DELAY : 0);
        node.set("advice", advice);
        return node;
    }

    private ObjectNode buildDisconnectResponse(String msgId, String clientId) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id",         msgId);
        node.put("channel",    "/meta/disconnect");
        node.put("clientId",   clientId);
        node.put("successful", true);
        return node;
    }

    private List<ObjectNode> handleMetaSubscribe(JsonNode msg, String clientId, String msgId) {
        List<ObjectNode> result = new ArrayList<>();
        JsonNode subs = msg.path("subscription");
        List<String> list = new ArrayList<>();
        if (subs.isString()) list.add(subs.asString());
        else if (subs.isArray()) subs.forEach(s -> list.add(s.asString()));
        manager.addChannels(clientId, list);
        for (String sub : list) {
            ObjectNode node = mapper.createObjectNode();
            node.put("id",           msgId);
            node.put("channel",      "/meta/subscribe");
            node.put("clientId",     clientId);
            node.put("successful",   true);
            node.put("subscription", sub);
            result.add(node);
        }
        return result;
    }

    private List<ObjectNode> handleMetaUnsubscribe(JsonNode msg, String clientId, String msgId) {
        List<ObjectNode> result = new ArrayList<>();
        JsonNode subs = msg.path("subscription");
        List<String> list = new ArrayList<>();
        if (subs.isString()) list.add(subs.asString());
        else if (subs.isArray()) subs.forEach(s -> list.add(s.asString()));
        manager.removeChannels(clientId, list);
        for (String sub : list) {
            ObjectNode node = mapper.createObjectNode();
            node.put("id",           msgId);
            node.put("channel",      "/meta/unsubscribe");
            node.put("clientId",     clientId);
            node.put("subscription", sub);
            node.put("successful",   true);
            result.add(node);
        }
        return result;
    }

    // =========================================================================
    // requestCallback — Perl: Cometd.pm sub requestCallback
    //
    // Called after __autoexecute has re-run the query and populated request.results.
    // Reads channel + cometd client id from request.source, queues event to manager.
    // =========================================================================

    /**
     * Perl: sub requestCallback — reads "$channel|$clid" from request.source,
     * builds CometD event from request results, queues to manager.
     */
    void requestCallback(CometdTarget target, Request request) {
        manager.requestCallback(target.owner(), target.channel(), resultsToNode(request));
        log.debug("requestCallback: pushed to channel={} client={}", target.channel(), target.owner());
    }

    /**
     * The response channel of a Cometd client as the target of a subscribed query (Perl: the request's source
     * "$channel|$clid" and requestCallback); equal for the same client and channel (Perl: $subCallbacks{$response})
     */
    final class CometdTarget implements PushTarget {
        private final String clientId;
        private final String channel;

        CometdTarget(String clientId, String channel) {
            this.clientId = clientId;
            this.channel = channel;
        }

        @Override
        public String owner() {
            return clientId;
        }

        String channel() {
            return channel;
        }

        @Override
        public void push(Request request) {
            requestCallback(this, request);
        }

        /** Perl: requestCallback of a plain subscription — data = [ $request->renderAsArray ] */
        @Override
        public void notify(PlayerId playerId, List<?> notification) {
            manager.notificationCallback(clientId, channel, notification);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof CometdTarget t && t.clientId.equals(clientId) && t.channel.equals(channel);
        }

        @Override
        public int hashCode() {
            return Objects.hash(clientId, channel);
        }
    }

    /** Perl: handleRequest — 'request failed with error: <status>' when the executed request failed */
    private ObjectNode requestFailed(String msgId, String channel, Request request) {
        return error(msgId, channel, "request failed with error: " + request.getStatus().getText());
    }

    /**
     * The subscribe: of a /slim/subscribe request; a status or serverstatus there without one is subscribed to the
     * changes all the same (Java always did; the clients send one)
     */
    private static String subscribeTimeout(Request request) {
        String timeout = request.getParam("subscribe");
        return timeout != null ? timeout : "0";
    }

    /**
     * Converts a Request's results map to an ObjectNode for CometD delivery.
     * Perl: $request->getResults — the data payload for requestCallback.
     */
    private ObjectNode resultsToNode(Request request) {
        ObjectNode data = mapper.createObjectNode();
        for (Map.Entry<String, Object> entry : request.getResults().entrySet()) {
            data.set(entry.getKey(), mapper.valueToTree(entry.getValue()));
        }
        return data;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void disconnectClient(String clientId) {
        log.info("Disconnecting client {}", clientId);
        manager.removeClient(clientId);
        statusPushes.unsubscribeAll(clientId);
        notificationPushes.unsubscribeAll(clientId);
    }

    /** Converts the JSON args array to the plain Java request line for RequestManager.newRequest(). */
    private List<?> toRequestLine(JsonNode argsNode) {
        return argsNode.isArray() ? mapper.convertValue(argsNode, List.class) : List.of();
    }

    private String extractClientIdFromData(JsonNode msg, String channel) {
        String source = null;
        if (channel.startsWith("/slim/subscribe") || channel.startsWith("/slim/request")) {
            source = msg.path("data").path("response").asString(null);
        } else if (channel.startsWith("/slim/unsubscribe")) {
            source = msg.path("data").path("unsubscribe").asString(null);
        }
        if (source == null || !source.startsWith("/")) return null;
        int slash = source.indexOf('/', 1);
        return slash > 1 ? source.substring(1, slash) : null;
    }

    private ObjectNode success(String id, String channel) {
        ObjectNode node = mapper.createObjectNode();
        node.put("successful", true);
        if (id != null && !id.isEmpty()) node.put("id", id);
        if (channel != null)             node.put("channel", channel);
        return node;
    }

    private ObjectNode error(String id, String channel, String msg) {
        ObjectNode node = mapper.createObjectNode();
        node.put("successful", false);
        node.put("error",      msg);
        if (id != null && !id.isEmpty()) node.put("id", id);
        if (channel != null)             node.put("channel", channel);
        return node;
    }

    private ObjectNode invalidClientId(String id, String channel) {
        ObjectNode node = error(id, channel, "invalid clientId");
        ObjectNode advice = mapper.createObjectNode();
        advice.put("reconnect", "handshake");
        advice.put("interval",  0);
        node.set("advice", advice);
        return node;
    }

    private Mono<ServerResponse> badRequest(String msg) {
        ObjectNode node = mapper.createObjectNode();
        node.put("successful", false);
        node.put("error",      msg);
        return ServerResponse.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(node.toString());
    }
}
