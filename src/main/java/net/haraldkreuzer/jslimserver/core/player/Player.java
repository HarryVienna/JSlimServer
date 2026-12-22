package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Function;

/**
 * A player the server knows. What makes the device
 * (profile, connection, firmware revision, signal) and the state of the running player (sequence numbers, sleep,
 * idle); what is stored is in PlayerSettings. Known while connected and after
 * a disconnect (Perl: a client lives until it is forgotten, see Players). Changed only in the
 * player's mailbox; the values are volatile, so status and menus read them from anywhere.
 * <p>
 * What the features keep per player (the screens, the buttons, the alarm, the Random Mix …) the player carries as
 * attachments under a {@link Key} that the feature defines; the player does not know their types, so the features
 * depend on the player and not the other way round.
 */
public final class Player {

    private static final Logger LOGGER = LoggerFactory.getLogger(Player.class);

    /**
     * The key of a player's attachment, defined (and usually kept private) by the package that owns its type. An
     * attachment lives as long as the player or anew with each connection; one with an initial value is made at the
     * first {@link #get}, from any thread (the factory must not have side effects). The attachment itself follows
     * the rule of the player: changed in its mailbox.
     *
     * @param <T> the type of the attachment
     */
    public static final class Key<T> {

        private final String name;
        private final Function<Player, T> initial;
        private final boolean perConnection;

        private Key(String name, Function<Player, T> initial, boolean perConnection) {
            this.name = Objects.requireNonNull(name);
            this.initial = initial;
            this.perConnection = perConnection;
        }

        /** Kept as long as the player (over reconnects), made at the first {@link #get} */
        public static <T> Key<T> perPlayer(String name, Function<Player, T> initial) {
            return new Key<>(name, Objects.requireNonNull(initial), false);
        }

        /** Kept as long as the player, only what is {@link #put} (no initial value, {@link #find} reads it) */
        public static <T> Key<T> perPlayer(String name) {
            return new Key<>(name, null, false);
        }

        /** Anew with each connection (the HELO drops it), made at the first {@link #get} */
        public static <T> Key<T> perConnection(String name, Function<Player, T> initial) {
            return new Key<>(name, Objects.requireNonNull(initial), true);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private final Map<Key<?>, Object> attachments = new ConcurrentHashMap<>();

    private final PlayerId id;
    private volatile DeviceProfile profile = DeviceProfile.CLIENT;
    private volatile DeviceConnection connection;
    private volatile InetSocketAddress address;
    private volatile String revision;
    private volatile Integer signalStrength;
    /** Perl: Slimproto::voltage — of the last STAT or LIOS: bit 0 the line in, bit 1 the line out (Boom) */
    private volatile int lineInOut;
    /** Perl: forgetClient — the server does not list the player until it says HELO again */
    private volatile boolean forgotten;
    /** Perl: $client->uuid — of the HELO, null for older firmware */
    private volatile String uuid;
    /** Perl: isUpgrading — the server sends the firmware; reset when the player comes back */
    private volatile boolean upgrading;
    /** Perl: needsUpgrade — decided at the HELO (core.firmware FirmwareUpdate), anew with each connection */
    private volatile boolean needsUpgrade;

    Player(PlayerId id) {
        this.id = id;
    }

    public PlayerId id() {
        return id;
    }

    /** The attachment, made with the key's initial value if there is none yet */
    @SuppressWarnings("unchecked")
    public <T> T get(Key<T> key) {
        if (key.initial == null) throw new IllegalArgumentException("no initial value for " + key + ", use find");
        return (T) attachments.computeIfAbsent(key, k -> key.initial.apply(this));
    }

    /** The attachment, empty if there is none */
    @SuppressWarnings("unchecked")
    public <T> Optional<T> find(Key<T> key) {
        return Optional.ofNullable((T) attachments.get(key));
    }

    public <T> void put(Key<T> key, T value) {
        attachments.put(key, Objects.requireNonNull(value));
    }

    public DeviceProfile profile() {
        return profile;
    }

    /**
     * At the HELO: the profile follows it (new firmware), what the device keeps starts anew with the connection (also
     * the attachments per connection)
     */
    void connect(DeviceConnection connection, DeviceProfile profile, String revision) {
        this.connection = connection;
        this.address = connection.remoteAddress();
        this.profile = profile;
        this.revision = revision;
        this.signalStrength = null;
        this.lineInOut = 0;
        this.forgotten = false;
        this.upgrading = false;
        this.needsUpgrade = false;
        attachments.keySet().removeIf(key -> key.perConnection);
        cancelVolumeFade();
        this.tempVolume = null;
    }

    /** Perl: isUpgrading — the server is sending it its firmware (until it comes back with HELO) */
    public boolean upgrading() {
        return upgrading;
    }

    public void upgrading(boolean upgrading) {
        this.upgrading = upgrading;
    }

    /**
     * Perl: needsUpgrade — the player needs another firmware and the server has the file; it depends only on the
     * profile and revision of the HELO, so it is decided there
     */
    public boolean needsUpgrade() {
        return needsUpgrade;
    }

    public void needsUpgrade(boolean needsUpgrade) {
        this.needsUpgrade = needsUpgrade;
    }

    /** Perl: forgetClient (Players.forget) — closes and drops ephemeral attachments and timers */
    void forget() {
        forgotten = true;
        cancelSleep();
        cancelVolumeFade();
        tempVolume = null;
        idle = false;
        attachments.entrySet().removeIf(entry -> {
            if (entry.getKey().initial == null && !entry.getKey().perConnection) return false;
            if (entry.getValue() instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception e) {
                    LOGGER.debug("{}: closing attachment {}: {}", id, entry.getKey(), e.getMessage());
                }
            }
            return true;
        });
    }

    /** Perl: the client is not in %clientHash any more */
    public boolean forgotten() {
        return forgotten;
    }

    void disconnect() {
        this.connection = null;
    }

    /** The connection, null while the player is disconnected */
    public DeviceConnection connection() {
        return connection;
    }

    public boolean connected() {
        DeviceConnection now = connection;
        return now != null && now.isOpen();
    }

    /** Address and port of the last SlimProto connection, also after a disconnect (Perl: $client->paddr) */
    public Optional<InetSocketAddress> remoteAddress() {
        return Optional.ofNullable(address);
    }

    /** Sends a frame to the device; dropped while it is disconnected (Perl: Squeezebox::sendFrame) */
    public void send(DeviceFrame frame) {
        DeviceConnection to = connection;
        if (to == null) {
            LOGGER.debug("{}: disconnected, dropping frame '{}'", id, frame.op());
            return;
        }
        LOGGER.debug("{}: {} {}", id, frame.op(), HexFormat.of().formatHex(frame.payload()));
        to.send(frame.op(), frame.payload());
    }

    public void send(String op, byte[] payload) {
        send(new DeviceFrame(op, payload));
    }

    /** Perl: $client->revision — the firmware revision of the HELO; SqueezePlay: its firmware (capability Firmware) */
    public String revision() {
        return revision;
    }

    /**
     * Perl: Squeezebox::signalStrength (Slimproto %status signal_strength) — the wireless signal of the last STAT,
     * 0–100; empty for a wired player, before the first STAT and for the SoftSqueeze (Perl: SoftSqueeze undef)
     */
    /** The uuid of the HELO (Perl: $client->uuid); empty for older firmware */
    public Optional<String> uuid() {
        return Optional.ofNullable(uuid);
    }

    /** At the HELO */
    public void uuid(String uuid) {
        this.uuid = uuid;
    }

    public Optional<Integer> signalStrength() {
        return Optional.ofNullable(signalStrength);
    }

    /** read and set only in the player's mailbox (requireMailbox), so it needs no volatile */
    private Playback playback;

    /**
     * The play queue and the playback (core.player Playbacks, at the HELO after the stream device). Only in the
     * player's mailbox: they change while it plays (one player, one thread). A reader outside asks PlayerQueries, which
     * takes a snapshot in the mailbox.
     *
     * @throws IllegalStateException outside the player's mailbox
     */
    public Optional<Playback> playback() {
        requireMailbox();
        return Optional.ofNullable(playback);
    }

    /** The current entry of the playback is an input of the device (Playback#playsInput); false without a playback */
    public boolean playsInput() {
        return playback().map(Playback::playsInput).orElse(false);
    }

    /** At the HELO, in the player's mailbox (Playbacks attach) */
    public void playback(Playback playback) {
        requireMailbox();
        this.playback = playback;
    }

    private void requireMailbox() {
        if (!PlayerMailbox.isCurrentFor(id))
            throw new IllegalStateException("the playback of " + id + " outside its mailbox");
    }

    /** From the player's STAT */
    public void statSignalStrength(int value) {
        signalStrength = value <= 100 && profile.has(DeviceProfile.Feature.SIGNAL_STRENGTH) ? value : null;
    }

    /** From the player's STAT (its voltage field) or LIOS (Perl: Slimproto::voltage) */
    public void lineInOut(int state) {
        lineInOut = state;
    }

    /** Perl: Boom::lineInConnected — a cable is in the line in */
    public boolean lineInConnected() {
        return (lineInOut & 0x01) != 0;
    }

    /** Perl: Boom::lineOutConnected — a cable is in the line out */
    public boolean lineOutConnected() {
        return (lineInOut & 0x02) != 0;
    }

    // =================================================================================================================
    // The state of a running player (step 5e2) — what is stored lives in PlayerSettings
    // =================================================================================================================

    private volatile Integer sequenceNumber;
    private String controllerSequenceId;
    private Integer controllerSequenceNumber;
    private volatile double sleepTime;
    private volatile double sleepMinutes;
    private ScheduledFuture<?> sleepPowerOffTimer;
    private ScheduledFuture<?> sleepFadeTimer;
    private volatile boolean idle;

    /**
     * Perl: $client->sequenceNumber — the seq_no a SqueezePlay sent last; it compares it with the one of the player
     * status, so that its own volume or power change does not bounce back. Kept, never cleared (like Perl).
     */
    public Optional<Integer> sequenceNumber() {
        return Optional.ofNullable(sequenceNumber);
    }

    public void sequenceNumber(int value) {
        sequenceNumber = value;
    }

    /**
     * Perl: controllerSequenceId/Number — the sequence of the controller whose command changes the volume now; it goes
     * with the next gain frame only (Squeezebox2::volume), so that the Radio skips its own change
     */
    public void controllerSequence(String id, Integer number) {
        controllerSequenceId = id;
        controllerSequenceNumber = id != null ? (number != null ? number : 0) : null;
    }

    /** The sequence numbers for a gain frame; the controller's are used once */
    public VolumeSequence takeSequence() {
        VolumeSequence sequence = new VolumeSequence(sequenceNumber,
                controllerSequenceId != null && !controllerSequenceId.isEmpty() ? controllerSequenceId : null,
                controllerSequenceNumber);
        controllerSequenceId = null;
        controllerSequenceNumber = null;
        return sequence;
    }

    /** Perl: $client->sleepTime — when the sleep timer powers off, epoch seconds; 0 if none */
    public double sleepTime() {
        return sleepTime;
    }

    /** Perl: $client->currentSleepTime — the sleep time that was set, "for some reason this is minutes"; 0 if none */
    public double sleepMinutes() {
        return sleepMinutes;
    }

    /** A running sleep timer: the time of the power off, the minutes that were set, the two timers */
    void sleep(double time, double minutes, ScheduledFuture<?> powerOff, ScheduledFuture<?> fade) {
        cancelSleep();
        sleepTime = time;
        sleepMinutes = minutes;
        sleepPowerOffTimer = powerOff;
        sleepFadeTimer = fade;
    }

    /** The sleep timer fades the volume out now (its fade timer has run) */
    boolean sleepFading() {
        return sleepFadeTimer != null && sleepFadeTimer.isDone() && !sleepFadeTimer.isCancelled();
    }

    /** Cancels a running sleep timer */
    void cancelSleep() {
        if (sleepPowerOffTimer != null) sleepPowerOffTimer.cancel(false);
        if (sleepFadeTimer != null) sleepFadeTimer.cancel(false);
        sleepPowerOffTimer = null;
        sleepFadeTimer = null;
        sleepTime = 0;
        sleepMinutes = 0;
    }

    private volatile Double tempVolume;
    private VolumeFade volumeFade;

    /**
     * Perl: $client->tempVolume — the volume the device has during a fade (VolumeFades), not stored; empty: the
     * stored volume of the settings
     */
    public Optional<Double> tempVolume() {
        return Optional.ofNullable(tempVolume);
    }

    void tempVolume(Double volume) {
        tempVolume = volume;
    }

    VolumeFade volumeFade() {
        return volumeFade;
    }

    void volumeFade(VolumeFade fade) {
        volumeFade = fade;
    }

    /** Stops a running fade without its callback (Perl: killHighTimers($client, \&_fadeVolumeUpdate)) */
    void cancelVolumeFade() {
        if (volumeFade != null) volumeFade.cancelTimer();
        volumeFade = null;
    }

    /** No key pressed for the screensaver timeout (the timer is in core.screen ScreenSavers) */
    public boolean idle() {
        return idle;
    }

    public void idle(boolean idle) {
        this.idle = idle;
    }
}
