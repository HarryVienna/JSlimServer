package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.server.ServerLifecycle;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The commands that end the server: {@code stopserver} and {@code restartserver} (Perl: Slim::Control::Commands
 * stopServer). The answer goes out first, the server ends a moment later.
 * <p>
 * Unlike Perl: Perl only stops the server when it cannot restart; here {@code restartserver} is refused then, so a
 * client never ends a server it meant to restart.
 */
@Component
public class ServerCommandRequests implements CommandRegistrar {

    /** Time for the answer to reach the client before the server ends (as the CLI's shutdown) */
    private static final long ANSWER_MS = 200;

    private final ServerLifecycle lifecycle;

    public ServerCommandRequests(ServerLifecycle lifecycle) {
        this.lifecycle = lifecycle;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("stopserver"), 0, 0, 0, this::stopServer);
        registry.addDispatch(List.of("restartserver"), 0, 0, 0, this::restartServer);
    }

    /** Perl: stopServer for ['stopserver'] — main::stopServer */
    public void stopServer(Request request) {
        later(lifecycle::shutdown);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: stopServer for ['restartserver'] — main::restartServer, refused when the server cannot be restarted */
    public void restartServer(Request request) {
        if (!lifecycle.canRestart()) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        later(lifecycle::restart);
        request.setStatus(RequestStatus.DONE);
    }

    private static void later(Runnable end) {
        CompletableFuture.delayedExecutor(ANSWER_MS, TimeUnit.MILLISECONDS).execute(end);
    }
}
