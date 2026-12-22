package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import jakarta.annotation.PreDestroy;
import net.haraldkreuzer.jslimserver.core.event.ServerEvent;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.control.cometd.StatusPushes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The command line interface on TCP (Perl: Slim::Plugin::CLI::Plugin — cli_socket_open, cli_socket_change,
 * cli_socket_accept, shutdownPlugin): listens on the port of the settings, opens it anew when it changes, a
 * virtual thread per connection. Part of the server, not a plugin.
 * <p>
 * TODO Perl: tcpConnectMaximum, protectSettings, filterHosts/allowedHosts — with the access protection of HTTP and CLI
 */
@Component
public class CliServer {

    private static final Logger LOGGER = LoggerFactory.getLogger(CliServer.class);

    private final SettingsStore settings;
    private final CliRequests requests;
    private final String address;
    private final StatusPushes statusPushes;
    private final ApplicationEventPublisher events;
    private final boolean autoStart;

    private final Set<CliConnection> connections = ConcurrentHashMap.newKeySet();
    private ServerSocket listener;
    private volatile int port;

    public CliServer(SettingsStore settings, CliRequests requests, @Value("${server.address:}") String address,
                     StatusPushes statusPushes, ApplicationEventPublisher events,
                     @Value("${application.autoStart:false}") boolean autoStart) {
        this.events = events;
        this.settings = settings;
        this.statusPushes = statusPushes;
        this.requests = requests;
        this.address = address.isBlank() ? null : address;
        this.autoStart = autoStart;
    }

    /** Perl: initPlugin — register the queries, cli_socket_change */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        requests.register();
        if (!autoStart) return;
        change();
    }

    /** Perl: setChange(\&cli_socket_change, 'cliport') */
    @EventListener
    public void onSettings(SettingsChanged.Global<ServerSettings> event) {
        if (!autoStart) return;
        if (event.before().cli().port() != event.after().cli().port()) change();
    }

    /** The open connections */
    Collection<CliConnection> connections() {
        return connections;
    }

    /**
     * Perl: cli_socket_change — if the port changed, close the old socket and open the new one; the core learns the
     * port it listens on now (the CLIP of the discovery, Perl: $cli_socket_port)
     */
    private synchronized void change() {
        int newPort = settings.get(ServerSettings.AREA).cli().port();
        if (newPort == port && listener != null) return;
        closeListener();
        if (newPort != 0) open(newPort);
        events.publishEvent(new ServerEvent.CliListening(port));
    }

    /** Perl: cli_socket_open */
    private void open(int newPort) {
        try {
            // Unlike Perl: Perl sets ReuseAddr; on Windows that lets a second server take a port in use (it did, with the
            // LMS on the same port) — the JDK default binds exclusively there and reuses on Linux
            ServerSocket socket = new ServerSocket();
            socket.bind(address != null ? new InetSocketAddress(InetAddress.getByName(address), newPort)
                    : new InetSocketAddress(newPort));
            listener = socket;
            port = newPort;
            Thread.ofVirtual().name("cli-accept-" + newPort).start(() -> accept(socket));
            LOGGER.info("Now accepting connections on port {}", newPort);
        } catch (IOException e) {
            // e.g. a LMS holds the port: the server goes on without the CLI
            LOGGER.error("Can't setup the listening port {}: {}", newPort, e.getMessage());
        }
    }

    /** Perl: cli_socket_accept */
    private void accept(ServerSocket socket) {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                CliConnection connection = new CliConnection(client, requests, this::closed);
                connections.add(connection);
                Thread.ofVirtual().name("cli-" + connection.id()).start(connection);
            } catch (IOException e) {
                if (!socket.isClosed()) LOGGER.error("Warning: Could not accept connection: {}", e.getMessage());
            }
        }
    }

    /** Perl: client_socket_close — the connection is gone, and so are its subscriptions */
    private void closed(CliConnection connection) {
        connections.remove(connection);
        statusPushes.unsubscribeAll(CliTarget.owner(connection));
    }

    /** Perl: cli_socket_close — the listener; the connections stay */
    private void closeListener() {
        if (listener != null) {
            LOGGER.info("Closing socket {}", port);
            try {
                listener.close();
            } catch (IOException e) {
                LOGGER.debug("{}", e.getMessage());
            }
            listener = null;
        }
        port = 0;
    }

    /** Perl: shutdownPlugin — every connection, then the listener */
    @PreDestroy
    public synchronized void close() {
        connections.forEach(CliConnection::close);
        closeListener();
    }
}
