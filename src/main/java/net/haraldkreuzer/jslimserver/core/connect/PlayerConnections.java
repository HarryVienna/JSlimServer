package net.haraldkreuzer.jslimserver.core.connect;

import jakarta.annotation.PreDestroy;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.firmware.FirmwareUpdate;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.player.Playbacks;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.Connection;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceSettings;
import net.haraldkreuzer.jslimserver.core.slimproto.SlimProtoListener;
import net.haraldkreuzer.jslimserver.core.slimproto.SlimProtoServer;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevices;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Displays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The life of a player's SlimProto connection (Perl: Slim::Networking::Slimproto, the message handlers): the HELO of a
 * new or a known player, the frames after it, the heartbeat that closes a connection the player left, the close. The
 * {@link SlimProtoServer} only reads and writes; everything here runs in the player's mailbox, in the order the player
 * sent its frames.
 */
@Component
public class PlayerConnections implements SlimProtoListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerConnections.class);

    /** Perl: $check_all_clients_time — the heartbeat's interval, in milliseconds */
    static final long CHECK_ALL_CLIENTS_MS = 5_000;

    private final int tcpPort;
    /** Perl: --playeraddr — the address the players connect to; blank: all addresses of this machine */
    private final String playerAddress;
    private final boolean autoStart;

    private final SlimProtoServer server;
    private final PlayerMailboxes mailboxes;
    private final Players players;
    private final StreamDevices streamDevices;
    private final Playbacks playbacks;
    private final Displays displays;
    private final PlayerSettingsService playerSettings;
    private final DeviceSettings deviceSettings;
    private final ApplicationEventPublisher events;
    private final ScreenSession screens;
    private final AlarmClock alarmClock;
    private final LineIn lineIn;
    private final PlayerControl playerControl;
    private final FirmwareUpdate firmwareUpdate;
    private final ServerHost serverHost;

    /** Perl: the timer of check_all_clients — a thread of its own, it only posts each round into the mailboxes */
    private final ScheduledExecutorService checkTimer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("slimproto-heartbeat").factory());

    /** Perl: %sock2client — the connections whose HELO was taken */
    private final Map<Connection, PlayerId> clients = new ConcurrentHashMap<>();

    /** Perl: %heartbeat — when we last heard a stat response from a client, epoch milliseconds */
    private final Map<PlayerId, Long> heartbeat = new ConcurrentHashMap<>();

    /** Perl: $check_time — when check_all_clients is expected to run next (time-travel guard), epoch milliseconds */
    private volatile long checkTime;

    public PlayerConnections(@Value("${application.tcpPort}") int tcpPort,
                             @Value("${application.playerAddress:}") String playerAddress,
                             @Value("${application.autoStart:false}") boolean autoStart, SlimProtoServer server,
                             PlayerMailboxes mailboxes, Players players, StreamDevices streamDevices,
                             Playbacks playbacks, Displays displays, PlayerSettingsService playerSettings,
                             DeviceSettings deviceSettings, ApplicationEventPublisher events, ScreenSession screens,
                             AlarmClock alarmClock, LineIn lineIn, PlayerControl playerControl,
                             FirmwareUpdate firmwareUpdate, ServerHost serverHost) {
        this.tcpPort = tcpPort;
        this.playerAddress = playerAddress;
        this.autoStart = autoStart;
        this.server = server;
        this.mailboxes = mailboxes;
        this.players = players;
        this.streamDevices = streamDevices;
        this.playbacks = playbacks;
        this.displays = displays;
        this.playerSettings = playerSettings;
        this.deviceSettings = deviceSettings;
        this.events = events;
        this.screens = screens;
        this.alarmClock = alarmClock;
        this.lineIn = lineIn;
        this.playerControl = playerControl;
        this.firmwareUpdate = firmwareUpdate;
        this.serverHost = serverHost;
    }

    /**
     * Perl: Slimproto::init — listens for the players, the heartbeat's first round after its interval. When the
     * application is ready, like the discovery: a player that connected earlier would send events no listener receives
     * yet (its power on changed no screen).
     */
    @EventListener(ApplicationReadyEvent.class)
    public void listen() {
        if (!autoStart) return;
        try {
            server.start(playerAddress, tcpPort, this);
        } catch (IOException e) {
            // e.g. a LMS holds the port (golden master runs): HTTP keeps working, players cannot connect
            LOGGER.error("Cannot listen on TCP port {}: {}", tcpPort, e.getMessage());
        }
        checkTime = System.currentTimeMillis() + CHECK_ALL_CLIENTS_MS;
        checkTimer.scheduleAtFixedRate(this::checkAllClients, CHECK_ALL_CLIENTS_MS, CHECK_ALL_CLIENTS_MS,
                TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stopHeartbeat() {
        checkTimer.shutdownNow();
    }

    /** On the connection's reader thread: into the player's mailbox, in the order of the frames */
    @Override
    public void frameReceived(Connection connection, ClientFrame frame) {
        mailboxes.of(connection.playerId()).post(() -> received(connection, frame));
    }

    /** On the connection's reader thread, after its last frame */
    @Override
    public void connectionClosed(Connection connection) {
        mailboxes.of(connection.playerId()).post(() -> {
            players.closed(connection.playerId(), connection);
            slimprotoClose(connection, false);
        });
    }

    /** In the player's mailbox (Perl: client_readable → the message handler). */
    private void received(Connection connection, ClientFrame frame) {
        if (!connection.isOpen()) {
            LOGGER.debug("Dropping op '{}' of a closed connection {}", frame.op(), connection);
            return;
        }
        PlayerId id = clients.get(connection);
        Player player = id != null ? players.of(id).orElse(null) : null;
        if (player == null) {
            if (frame instanceof ClientFrame.Helo helo) {
                heloHandler(connection, helo);
            } else {
                LOGGER.warn("Client not found for slimproto op '{}' — closing connection", frame.op());
                slimprotoClose(connection, false);
            }
            return;
        }

        switch (frame) {
            case ClientFrame.Stat stat -> statHandler(player, stat);
            // Perl: _ir_handler, _button_handler, _knob_handler — the screen adapter
            case ClientFrame.Ir _, ClientFrame.Button _, ClientFrame.Knob _ -> screens.receivedInput(player, frame);
            // Perl: _disco_handler
            case ClientFrame.Disconnect disco -> StreamDevice.of(player).ifPresent(stream -> stream.disconnected(disco));
            case ClientFrame.HttpResponse _ -> httpResponseHandler(player);
            case ClientFrame.AnimationComplete anic -> Display.of(player)
                    .ifPresent(display -> display.clientAnimationComplete(ByteBuffer.wrap(anic.data())));
            case ClientFrame.Helo _ -> LOGGER.warn("Second HELO on connection {}", connection);
            case ClientFrame.Malformed bad -> LOGGER.warn("Invalid {} message length: {}", bad.op(), bad.length());
            case ClientFrame.Setd setd -> deviceSettings.received(player.id(), setd);
            case ClientFrame.LineInOut lios -> lineIn.lios(player, lios.state());
            case ClientFrame.UpdateRequest _ -> {
                // Perl: _update_request_handler — Bug 3881, stop watching this client
                heartbeat.remove(player.id());
                firmwareUpdate.requested(player);
            }
            case ClientFrame.Unhandled other -> LOGGER.warn("No handler for op '{}'", other.op());
        }
    }

    /** Perl: slimproto_close — idempotent: the reader reports every close, also one the server started */
    private void slimprotoClose(Connection connection, boolean reconnect) {
        connection.close();
        PlayerId id = clients.remove(connection);
        if (id == null) return;
        LOGGER.info("Closing connection {}", connection);
        heartbeat.remove(id);
        players.closed(id, connection);
        // If we're closing an old socket for a reconnecting client, we don't need to do any of this disconnect stuff
        if (!reconnect && players.of(id).filter(player -> !player.forgotten()).isPresent()) {
            events.publishEvent(new PlayerEvent.Disconnected(id));
        }
    }

    /** Closes any previous SlimProto connections of the player without emitting a disconnect */
    private void closeOtherConnections(PlayerId id, Connection current) {
        clients.entrySet().stream().filter(e -> e.getValue().equals(id) && e.getKey() != current)
                .map(Map.Entry::getKey).toList().forEach(old -> {
                    LOGGER.debug("Closing previous socket to client: {} on ipport: {}", id, old.remoteAddress());
                    slimprotoClose(old, true);
                });
    }

    /**
     * Perl: _hello_handler. Known is a player of an earlier HELO that is not forgotten; it comes back as a new one when
     * it says HELO as another kind of device (Perl: the class of the client, Slim::Player::Squeezebox2 …).
     */
    private void heloHandler(Connection connection, ClientFrame.Helo helo) {
        PlayerId id = helo.id();
        DeviceProfile profile = DeviceProfiles.of(helo);
        // Perl: %deviceids — an id it does not know is no player
        if (profile == null) {
            LOGGER.info("Unknown device type for {} in HELO frame! Closing connection", helo.deviceId());
            connection.close();
            return;
        }
        String known = players.of(id).filter(player -> !player.forgotten())
                .map(player -> player.profile().model()).orElse(null);
        String model = profile.model();
        if (known != null && !known.equals(model)) {
            LOGGER.info("Forgetting client, it is not a {}", model);
            closeOtherConnections(id, connection);
            // Perl: forgetClient
            alarmClock.forget(id);
            playerSettings.forget(id);
            players.forget(id);
            known = null;
        }
        Player player = connect(id, connection, profile, helo);

        String capabilities = helo.capabilities().isEmpty() ? null : helo.capabilities();
        LOGGER.info("HELO deviceId={} revision={} mac={} capabilities=[{}]", helo.deviceId(), helo.revision(), id,
                capabilities);
        if (known == null) {
            LOGGER.debug("HELO from new player with MAC {}. It is a {}", id, model);
            // Perl: Client->new — a uuid of zeros is none
            player.uuid(helo.uuid() != null && helo.uuid().contains("0000000000") ? null : helo.uuid());
            events.publishEvent(new PlayerEvent.Connected(id));
            playerSettings.open(id);
            // Perl: SqueezePlay init — sequenceNumber(0)
            if (player.profile().has(DeviceProfile.Feature.SEQUENCE_NUMBERS)) player.sequenceNumber(0);
            reconnect(player, helo.revision());
        } else {
            LOGGER.debug("HELO from existing player with MAC {}", id);
            // new firmware or capabilities: the profile followed the HELO
            playerSettings.open(id);
            closeOtherConnections(id, connection);
            reconnect(player, helo.revision());
            events.publishEvent(new PlayerEvent.Reconnected(id));
        }

        clients.put(connection, id);
        // Perl: $heartbeat{ $client->id } = Time::HiRes::time();
        heartbeat.put(id, System.currentTimeMillis());
        deviceSettings.connected(id);
        // Perl: loadAlarms at the client's init — planned at each HELO (it also puts the alarm into a Boom again)
        alarmClock.connected(id);
        // Perl: Player::init — power($prefs power, 1): the screen of the power state (the device: aude in
        // DeviceSettings.connected); turning on restores a dark display to level 1
        boolean on = playerSettings.get(PlayerSettings.AREA, id).power().on();
        if (on && player.profile().display() != DeviceProfile.Display.NONE) {
            playerSettings.update(PlayerSettings.AREA, id,
                    s -> s.withDisplay(s.display().withBrightness(s.display().brightness().poweredOn())));
        }
        screens.connected(player, on);
        resume(player, known == null, helo, on);
        // Perl: the end of _hello_handler — a player that needs another firmware is asked for the update
        firmwareUpdate.connected(player);
    }

    /**
     * Perl: Client->new and the init of its class — the player on its new connection with what makes it play, show and
     * hear its buttons; the stream device first, the playback needs it
     */
    private Player connect(PlayerId id, Connection connection, DeviceProfile profile, ClientFrame.Helo helo) {
        Player player = players.connect(id, connection, profile, DeviceProfiles.revision(helo));
        playbacks.attach(player, streamDevices.attach(player));
        screens.attach(player, displays.attach(player), mailboxes.of(id));
        return player;
    }

    /**
     * Perl: Squeezebox::reconnect — a player that is on resumes as if switched on (resumeOnPower; a new or forgotten one
     * where it was forgotten). A known one that comes back without its stream (no reconnect bit: it restarted or lost
     * the connection) goes on at the bytes it has (playerReconnect); if it is stopped and its profile says so (a
     * Squeezebox2 and its descendants), it is told to stop ("forcing stop on pseudo-reconnect").
     */
    private void resume(Player player, boolean isNew, ClientFrame.Helo helo, boolean on) {
        if (on) playerControl.resumeOnPower(player, isNew);
        if (isNew || helo.reconnect()) return;
        player.playback().ifPresent(playback -> {
            LOGGER.info("{} restarting play on pseudo-reconnect at {}", player.id(), helo.bytesReceived());
            playback.engine().playerReconnect(helo.bytesReceived());
            if (playback.isStopped() && player.profile().has(DeviceProfile.Feature.STOP_ON_PSEUDO_RECONNECT)) {
                LOGGER.info("{} forcing stop on pseudo-reconnect", player.id());
                StreamDevice.of(player).ifPresent(StreamDevice::stop);
            }
        });
    }

    /**
     * Perl: Squeezebox::reconnect — "vers" to a firmware after revision 39 or where the profile says so (a SoftSqueeze);
     * a Transporter (and a SoftSqueeze) tells its knob a new list (Transporter::reconnect, updateKnob(1)).
     * TODO Perl: Boom setRTCTime, upgradeDAC, setLineIn; Receiver the TriLED by the power pref; Squeezebox2
     * getPlayerSetting playername and disableDac
     */
    private void reconnect(Player player, int revision) {
        boolean vers = player.profile().has(DeviceProfile.Feature.SERVER_VERSION) || revision > 39;
        if (vers) player.send(DeviceFrames.vers(serverHost.version()));
        LOGGER.info("reconnect: {} revision={} vers_sent={}", player.id(), revision, vers);
        screens.reconnected(player);
    }

    /**
     * Perl: _http_response_handler — the player sends the HTTP response headers after connecting to a stream URL.
     * JSlimServer proxies all streams, so only the connecting flag is cleared (Perl: $client->connecting(0)): a
     * DSCO with reason≠0 after it is a lost stream, not a failed connect.
     */
    private void httpResponseHandler(Player player) {
        LOGGER.debug("Player {} RESP received", player.id());
        StreamDevice.of(player).ifPresent(StreamDevice::httpResponse);
    }

    /** Perl: _stat_handler */
    private void statHandler(Player player, ClientFrame.Stat stat) {
        // Perl: update the heartbeat value for this player — $heartbeat{ $client->id } = $now;
        heartbeat.put(player.id(), System.currentTimeMillis());
        // Perl: $status{$client}->{'signal_strength'} = $stat->{'signal_strength'}
        if (stat.hasPlayPosition()) player.statSignalStrength(stat.signalStrength());
        // Perl: $stat->{'voltage'} — the line in and out of the Boom (LIOS tells the changes)
        if (stat.hasPlayPosition()) player.lineInOut(stat.voltage());
        // the buffer, the time and the event go to the player's stream device
        StreamDevice.of(player).ifPresent(stream -> stream.stat(stat));
    }

    /** Perl: check_all_clients — every $check_all_clients_time; each client in its mailbox */
    private void checkAllClients() {
        long now = System.currentTimeMillis();
        boolean noTimeTravel = now - checkTime <= CHECK_ALL_CLIENTS_MS;
        for (PlayerId id : heartbeat.keySet()) {
            mailboxes.of(id).post(() -> checkClient(id, now, noTimeTravel));
        }
        checkTime = now + CHECK_ALL_CLIENTS_MS;
    }

    /** In the player's mailbox: one round of check_all_clients for this client. */
    private void checkClient(PlayerId id, long now, boolean noTimeTravel) {
        Long lastStat = heartbeat.get(id);
        if (lastStat == null) return;   // disconnected meanwhile
        Player player = players.of(id).orElse(null);
        if (player == null) return;

        // check when we last heard a stat response from the player
        long lastHeard = now - lastStat;

        // disconnect client if we haven't heard from it in 3 poll intervals and no time travel
        if (lastHeard >= CHECK_ALL_CLIENTS_MS * 3 && noTimeTravel) {
            LOGGER.info("Haven't heard from {} in {} seconds, closing connection", id, lastHeard / 1000);
            clients.entrySet().stream().filter(e -> e.getValue().equals(id)).map(Map.Entry::getKey).toList()
                    .forEach(connection -> slimprotoClose(connection, false));
            return;
        }

        // Always ask for a status request so we can initialize the epoch
        StreamDevice.of(player).ifPresent(StreamDevice::requestStatus);
    }
}
