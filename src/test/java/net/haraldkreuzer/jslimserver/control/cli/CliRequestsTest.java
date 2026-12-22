package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.control.cometd.StatusPushes;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.PlayerLookup;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Perl: Slim::Plugin::CLI::Plugin cli_process, cli_cmd_login */
class CliRequestsTest {

    private final RequestManager manager = mock(RequestManager.class);
    private final CliRequests cli = new CliRequests(manager, mock(PlayerLookup.class), mock(Players.class), null, null);
    /** The connection the lines come on */
    private final CliConnection connection = mock(CliConnection.class);

    /** A request the dispatch table does not know: the terms as positional params (Perl: no match in dispatchDB) */
    private static Request unknown(List<String> terms) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < terms.size(); i++) params.put("_p" + i, terms.get(i));
        Request request = new Request(null, Operation.of(terms.getFirst(), false), params);
        request.setTerms(List.of());
        request.setStatus(RequestStatus.UNKNOWN_IN_DISPATCH_TABLE);
        return request;
    }

    @Test
    void anUnknownRequestIsEchoed() {
        when(manager.newRequest(eq(null), eq(List.of("foo", "bar baz")))).thenReturn(unknown(List.of("foo", "bar baz")));

        CliRequests.Outcome outcome = cli.process("foo bar%20baz", connection);

        assertThat(outcome.answer()).contains("foo bar%20baz");
        assertThat(outcome.after()).isEqualTo(CliRequests.After.STAY);
        verify(manager, never()).execute(any());
    }

    @Test
    void loginHidesThePassword_exitCloses_emptyLinesGetNoAnswer() {
        when(manager.newRequest(eq(null), eq(List.of("login", "harald", "secret"))))
                .thenReturn(unknown(List.of("login", "harald", "secret")));
        when(manager.newRequest(eq(null), eq(List.of("exit")))).thenReturn(unknown(List.of("exit")));

        assertThat(cli.process("login harald secret", connection).answer()).contains("login harald ******");
        CliRequests.Outcome exit = cli.process("exit", connection);
        assertThat(exit.answer()).contains("exit");
        assertThat(exit.after()).isEqualTo(CliRequests.After.CLOSE);
        assertThat(cli.process("   ", connection).answer()).isEmpty();
    }

    @Test
    void aKnownRequestIsExecutedAndAnswered() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", null);
        params.put("_quantity", null);
        Request request = new Request(null, Operation.of("serverstatus", true), params);
        request.setTerms(List.of("serverstatus"));
        request.setSubscribable(true);
        when(manager.newRequest(eq(null), eq(List.of("serverstatus")))).thenReturn(request);
        doAnswer(inv -> {
            Request r = inv.getArgument(0);
            r.addResult("version", "8.3.0");
            r.setStatus(RequestStatus.DONE);
            return null;
        }).when(manager).execute(request);

        assertThat(cli.process("serverstatus", connection).answer()).contains("serverstatus   version%3A8.3.0");
    }

    /** Perl: registerAutoExecute in serverstatusQuery — over the CLI with the connection as the target */
    @Test
    void aQueryWithSubscribeIsSubscribedForTheConnection_afterItsAnswer() {
        StatusPushes pushes = mock(StatusPushes.class);
        CliRequests withPushes = new CliRequests(manager, mock(PlayerLookup.class), mock(Players.class), null, pushes);
        when(connection.id()).thenReturn("127.0.0.1:5000");

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", "0");
        params.put("_quantity", "0");
        params.put("subscribe", "30");
        Request request = new Request(null, Operation.of("serverstatus", true), params);
        request.setTerms(List.of("serverstatus"));
        request.setSubscribable(true);
        when(manager.newRequest(eq(null), eq(List.of("serverstatus", "0", "0", "subscribe:30")))).thenReturn(request);
        doAnswer(inv -> {
            inv.<Request>getArgument(0).setStatus(RequestStatus.DONE);
            return null;
        }).when(manager).execute(request);

        assertThat(withPushes.process("serverstatus 0 0 subscribe:30", connection).answer())
                .contains("serverstatus 0 0 subscribe%3A30");
        verify(pushes).subscribe(new CliTarget(connection), request, "30");

        // without subscribe: nothing is subscribed
        Request plain = new Request(null, Operation.of("serverstatus", true), new LinkedHashMap<>());
        plain.setTerms(List.of("serverstatus"));
        plain.setSubscribable(true);
        when(manager.newRequest(eq(null), eq(List.of("serverstatus")))).thenReturn(plain);
        withPushes.process("serverstatus", connection);
        verify(pushes, times(1)).subscribe(any(), any(), any());
    }
}
