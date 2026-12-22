package net.haraldkreuzer.jslimserver.core.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * The end of the server (Perl: main::stopServer, main::restartServer): every bean stops (the players' connections,
 * the CLI, the settings written, the library database closed), then the process ends.
 * <p>
 * A restart is the end with its own exit code: the service manager that started the server (systemd with
 * {@code Restart=on-failure}, a start script) starts it again. Whether one does is known only to whoever started the
 * server, so the start says so: {@code jslimserver.can-restart} (environment {@code JSLIMSERVER_CANRESTART}). Perl
 * restarts the process itself (Slim::Utils::OS canRestartServer, restartServer); the JVM cannot replace itself.
 */
@Component
public class ServerLifecycle {

    /** The exit code of a restart (EX_TEMPFAIL of sysexits.h: end now, start again) */
    public static final int RESTART_EXIT_CODE = 75;

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerLifecycle.class);

    private final ConfigurableApplicationContext context;
    private final boolean canRestart;

    public ServerLifecycle(ConfigurableApplicationContext context,
                           @Value("${jslimserver.can-restart:false}") boolean canRestart) {
        this.context = context;
        this.canRestart = canRestart;
    }

    /** Perl: main::canRestartServer — whatever started the server starts it again after {@link #restart()} */
    public boolean canRestart() {
        return canRestart;
    }

    /**
     * Stops the server and returns at once. On a thread of its own: closing the context also closes the connection
     * that asked for it, which must not wait for itself.
     */
    public void shutdown() {
        LOGGER.info("Shutting down");
        exit(0);
    }

    /**
     * Ends the server with {@link #RESTART_EXIT_CODE}, so that it is started again; returns at once like
     * {@link #shutdown()}.
     *
     * @throws IllegalStateException nothing would start the server again ({@link #canRestart()} is false)
     */
    public void restart() {
        if (!canRestart) throw new IllegalStateException("the server cannot be restarted");
        LOGGER.info("Restarting");
        exit(RESTART_EXIT_CODE);
    }

    private void exit(int code) {
        Thread.ofPlatform().name("shutdown").start(() -> System.exit(SpringApplication.exit(context, () -> code)));
    }
}
