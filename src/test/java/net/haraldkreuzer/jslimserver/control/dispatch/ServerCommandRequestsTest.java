package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.server.ServerLifecycle;
import org.junit.jupiter.api.Test;

import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** stopserver and restartserver: the answer first, then the end of the server */
class ServerCommandRequestsTest {

    private final ServerLifecycle lifecycle = mock(ServerLifecycle.class);
    private final ServerCommandRequests requests = new ServerCommandRequests(lifecycle);

    private static Request request(String command) {
        return new Request(null, Operation.of(command, false), new HashMap<>());
    }

    @Test
    void stopServerAnswersThenEndsTheServer() {
        Request request = request("stopserver");
        requests.stopServer(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        verify(lifecycle, timeout(2000)).shutdown();
    }

    @Test
    void restartServerAnswersThenRestarts() {
        when(lifecycle.canRestart()).thenReturn(true);
        Request request = request("restartserver");
        requests.restartServer(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        verify(lifecycle, timeout(2000)).restart();
    }

    /** Unlike Perl: Perl stops a server it cannot restart; here the command is refused and the server goes on */
    @Test
    void restartServerIsRefusedWhenNothingWouldStartTheServerAgain() {
        Request request = request("restartserver");
        requests.restartServer(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_DISPATCH);
        verify(lifecycle, after(500).never()).restart();
        verify(lifecycle, never()).shutdown();
    }
}
