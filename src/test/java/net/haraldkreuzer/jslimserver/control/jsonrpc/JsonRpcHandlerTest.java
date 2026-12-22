package net.haraldkreuzer.jslimserver.control.jsonrpc;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.PlayerLookup;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.web.reactive.function.server.RequestPredicates.POST;
import static org.springframework.web.reactive.function.server.RouterFunctions.route;

/** POST /jsonrpc.js with the method slim.request (Perl: Slim::Web::JSONRPC handleURI, requestMethod, requestWrite) */
class JsonRpcHandlerTest {

    private final RequestManager manager = mock(RequestManager.class);
    private final JsonRpcHandler handler = new JsonRpcHandler(manager, Schedulers.immediate(), mock(PlayerLookup.class),
            TestTexts.TRANSLATIONS);
    private final WebTestClient client = WebTestClient
            .bindToRouterFunction(route(POST("/jsonrpc.js"), handler::handleURI)).build();

    private WebTestClient.ResponseSpec post(String body) {
        return client.post().uri("/jsonrpc.js").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "de-AT,de;q=0.9").bodyValue(body).exchange();
    }

    /** serverstatus as the dispatch table makes it: the request line with the numbers as strings */
    private Request serverstatus() {
        Request request = new Request(null, Operation.of("serverstatus", true), new LinkedHashMap<>());
        request.setRequestLine(new ArrayList<>(List.of("serverstatus", "0", "1")));
        when(manager.newRequest(eq(null), eq(List.of("serverstatus", 0, 1)))).thenReturn(request);
        doAnswer(call -> {
            Request executed = call.getArgument(0);
            executed.addResult("player count", 0);
            executed.setStatus(RequestStatus.DONE);
            return null;
        }).when(manager).execute(request);
        return request;
    }

    @Test
    void slimRequestIsAnsweredWithIdResultTheEchoedParamsAndTheMethod() {
        Request request = serverstatus();

        post("{\"id\":7,\"method\":\"slim.request\",\"params\":[\"\",[\"serverstatus\",0,1]]}")
                .expectStatus().isOk()
                .expectBody().json("{\"id\":7,\"method\":\"slim.request\",\"result\":{\"player count\":0},"
                        + "\"params\":[\"\",[\"serverstatus\",\"0\",\"1\"]]}", true);

        assertThat(request.getSource()).isEqualTo("JSONRPC");
        assertThat(request.getLanguage()).isEqualTo(new Language("DE"));
    }

    @Test
    void whatIsNotASlimRequestGetsNoAnswer() {
        for (String body : List.of("", "not json", "[1,2]", "{\"params\":[]}",
                "{\"method\":\"other\",\"params\":[]}", "{\"method\":\"slim.request\",\"params\":{}}",
                "{\"method\":\"slim.request\",\"params\":[\"\",\"serverstatus\"]}")) {
            post(body).expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.CONNECTION, "close")
                    .expectBody().isEmpty();
        }
        verify(manager, never()).newRequest(any(), any());
    }

    @Test
    void aRequestTheTableDoesNotKnowGetsNoAnswer() {
        Request unknown = new Request(null, Operation.of("foo", false), new LinkedHashMap<>());
        unknown.setStatus(RequestStatus.UNKNOWN_IN_DISPATCH_TABLE);
        when(manager.newRequest(eq(null), any())).thenReturn(unknown);

        post("{\"id\":1,\"method\":\"slim.request\",\"params\":[\"\",[\"foo\"]]}")
                .expectHeader().valueEquals(HttpHeaders.CONNECTION, "close").expectBody().isEmpty();
        verify(manager, never()).execute(any());
    }
}
