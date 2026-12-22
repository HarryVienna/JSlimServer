package net.haraldkreuzer.jslimserver.control.jsonrpc;

import net.haraldkreuzer.jslimserver.control.dispatch.AcceptLanguage;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.control.dispatch.PlayerLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * WebFlux handler for POST /jsonrpc.js — equivalent to Perl's Slim::Web::JSONRPC.
 *
 * Supports the single JSON-RPC 1.0 method "slim.request" with params [player, [cmd...]].
 * Not yet ported: x-jive chunked mode (subscriptions over JSON-RPC), CSRF/settings
 * protection, async requests (isStatusProcessing), gzip.
 */
@Component
public class JsonRpcHandler {

    private static final Logger log = LoggerFactory.getLogger(JsonRpcHandler.class);

    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final RequestManager requestManager;
    private final Scheduler blockingScheduler;
    private final PlayerLookup playerLookup;
    private final Translations translations;

    public JsonRpcHandler(RequestManager requestManager, Scheduler blockingScheduler, PlayerLookup playerLookup, Translations translations) {
        this.translations = translations;
        this.requestManager = requestManager;
        this.blockingScheduler = blockingScheduler;
        this.playerLookup = playerLookup;
    }

    /** Perl: handleURI($httpClient, $httpResponse) */
    public Mono<ServerResponse> handleURI(ServerRequest httpRequest) {
        return httpRequest.bodyToMono(String.class)
                .defaultIfEmpty("")
                // Handlers do blocking work (JPA) — on a virtual thread, same as CometdHandler.
                .publishOn(blockingScheduler)
                .flatMap(input -> handleBody(input, AcceptLanguage.of(
                        httpRequest.headers().firstHeader(HttpHeaders.ACCEPT_LANGUAGE), translations.languages())));
    }

    /** @param language the language the client asked for (Perl: Accept-Language), null: none */
    private Mono<ServerResponse> handleBody(String input, Language language) {
        if (input.isEmpty()) {
            log.warn("No POST data found => closing connection");
            return closeHTTPSocket();
        }
        log.debug("POST data: [{}]", input);

        JsonNode procedure;
        try {
            procedure = mapper.readTree(input);
        } catch (Exception e) {
            log.warn("Cannot parse POST data => closing connection");
            return closeHTTPSocket();
        }

        // Perl: we must get a JSON object, i.e. a hash
        if (!procedure.isObject()) {
            log.warn("Cannot parse POST data into Perl hash => closing connection");
            return closeHTTPSocket();
        }

        String method = procedure.path("method").asString("");
        if (method.isEmpty()) {
            log.warn("Request has no method => closing connection");
            return closeHTTPSocket();
        }

        // Perl: my %methods = ('slim.request' => \&requestMethod)
        if (!"slim.request".equals(method)) {
            log.warn("Unknown method {} => closing connection", method);
            return closeHTTPSocket();
        }

        if (!procedure.path("params").isArray()) {
            log.warn("Procedure {} has params not ARRAY => closing connection", method);
            return closeHTTPSocket();
        }

        return requestMethod((ObjectNode) procedure, language);
    }

    /** Perl: requestMethod($context) — handles 'slim.request' calls. */
    private Mono<ServerResponse> requestMethod(ObjectNode procedure, Language language) {
        JsonNode reqParams   = procedure.get("params");
        JsonNode commandargs = reqParams.path(1);

        if (!commandargs.isArray()) {
            log.error("commandargs undef or not an array!");
            return closeHTTPSocket();
        }

        String playername = reqParams.path(0).isNull() ? null : reqParams.path(0).asString("");
        Player client   = playerLookup.find(playername);
        String clientid = client != null ? client.id().value() : null;

        // Perl: my $request = Slim::Control::Request->new($clientid, $commandargs);
        Request request = requestManager.newRequest(clientid, mapper.convertValue(commandargs, List.class));

        if (request.isStatusError()) {
            log.warn("{}request not dispatchable!", playername != null && !playername.isEmpty() ? playername + ": " : "");
            return closeHTTPSocket();
        }

        // Perl: fix the encoding and/or manage charset param
        request.fixEncoding();

        // Perl: $client->languageOverride($lang), or $request->setLanguageOverride($lang) without a player
        request.setLanguage(language);

        // Perl: $request->source('JSONRPC'); $request->connectionID($httpClient) — Unlike Perl: no
        // connection, see ClientConnection
        request.setSource("JSONRPC");
        requestManager.execute(request);

        if (request.isStatusError()) {
            log.error("Request failed with error: {}", request.getStatus());
            return closeHTTPSocket();
        }

        // Perl: a request still processing answers when it is done (e.g. show, when its message has ended)
        return Mono.fromFuture(request.whenDone()).flatMap(done -> requestWrite(procedure, done));
    }

    /** Perl: requestWrite → generateJSONResponse → writeResponse */
    private Mono<ServerResponse> requestWrite(ObjectNode procedure, Request request) {
        ObjectNode response = mapper.createObjectNode();

        // Perl: add ID if we have it
        if (procedure.has("id") && !procedure.get("id").isNull()) {
            response.set("id", procedure.get("id"));
        }

        response.set("result", mapper.valueToTree(request.getResults()));

        // Perl: while not strictly allowed, the JSON specs does not forbid to add the request data to the response...
        response.set("params", echoParams(procedure.get("params"), request));
        response.set("method", procedure.get("method"));

        String json = response.toString();
        log.debug("JSON raw response: [{}]", json);
        return ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(json);
    }

    /**
     * Perl echoes $procedure->{params}, whose command array Request::new has modified in place
     * (numbers used as strings became strings: ["titles",0,1] → ["titles","0","1"]).
     */
    private JsonNode echoParams(JsonNode params, Request request) {
        ArrayNode copy = (ArrayNode) params.deepCopy();
        if (request.getRequestLine() != null && copy.size() > 1) {
            copy.set(1, mapper.valueToTree(request.getRequestLine()));
        }
        return copy;
    }

    /**
     * Perl: Slim::Web::HTTP::closeHTTPSocket($httpClient) — LMS closes without a response.
     * Unlike Perl: WebFlux cannot drop the socket from a handler; we answer with an empty
     * body and "Connection: close".
     */
    private Mono<ServerResponse> closeHTTPSocket() {
        return ServerResponse.ok()
                .header(HttpHeaders.CONNECTION, "close")
                .build();
    }
}
