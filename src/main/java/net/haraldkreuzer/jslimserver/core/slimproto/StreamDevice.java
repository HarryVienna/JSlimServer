package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.ReplayGain;
import net.haraldkreuzer.jslimserver.core.playback.PlayerDevice;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.playback.StreamFormat;
import net.haraldkreuzer.jslimserver.core.playback.StreamRequest;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * The player device as the playback sees it, over SlimProto: the strm frames
 * (Perl: Squeezebox::stream_s, stream), the state of the player's buffer, and the STAT codes as the events of the
 * engine (Perl: Squeezebox2::statHandler; Squeezebox1::statHandler for the SB1). One per player, an attachment of
 * the {@link Player} ({@link StreamDevices}, at the HELO); used only in the player's mailbox. The engine is the one of
 * the player's Playback.
 */
public final class StreamDevice implements PlayerDevice<Song> {

    private static final Logger LOGGER = LoggerFactory.getLogger(StreamDevice.class);

    private static final Player.Key<StreamDevice> KEY = Player.Key.perPlayer("stream device");

    /** The stream device of the player; none before its first HELO */
    public static Optional<StreamDevice> of(Player player) {
        return player.find(KEY);
    }

    /** {@link StreamDevices#attach} */
    static void attach(Player player, StreamDevice device) {
        player.put(KEY, device);
    }

    private final Player player;
    private final Supplier<PlayerSettings> settings;
    private final IntSupplier bufferSecs;
    private final DeviceSettings deviceSettings;
    private final int httpPort;
    private final VolumeFades fades;

    private boolean bufferReady;
    private boolean readyToStream = true;
    private boolean connecting;
    /** a STMc came for the stream that was started last (Perl: the stream's start timestamp) */
    private boolean streamConnected;
    /** Perl: bufferSize — the size of the player's decode buffer (the STAT) */
    private int bufferSize;
    /** Perl: bufferFullness — the decode buffer (the STAT's fullness) */
    private int bufferFullness;
    /** Perl: outputBufferFullness — the output buffer */
    private int outputBufferFullness;
    /** Perl: elapsed_milliseconds — the time played of the current stream as the last STAT reported it */
    private long elapsedMs;
    /** The time elapsedMs was true (epoch seconds): the time played goes on from there until the next STAT */
    private double elapsedAt;
    /** The player is paused (strm 'p'): the time played stands still */
    private boolean paused;
    /** Epoch seconds */
    private final DoubleSupplier clock;
    /** Perl: buffering, rebuffer, _buffering — the feedback while a stream buffers */
    private final Buffering buffering;

    StreamDevice(Player player, Supplier<PlayerSettings> settings, IntSupplier bufferSecs,
                 DeviceSettings deviceSettings, VolumeFades fades, int httpPort,
                 PlayerMailbox mailbox, Consumer<PlayerEvent> events, DoubleSupplier clock) {
        this.player = player;
        this.clock = clock;
        this.fades = fades;
        this.settings = settings;
        this.bufferSecs = bufferSecs;
        this.deviceSettings = deviceSettings;
        this.httpPort = httpPort;
        this.buffering = new Buffering(player.id(), this, this::engine,
                () -> settings.get().power().on(), mailbox, events, clock);
    }

    /** The engine the events of the device go to: the player's playback (attached at the same HELO) */
    private PlaybackEngine<Song> engine() {
        return player.playback().orElseThrow().engine();
    }

    private boolean has(DeviceProfile.Feature feature) {
        return player.profile().has(feature);
    }

    // =================================================================================================================
    // The engine's view (PlayerDevice)
    // =================================================================================================================

    @Override
    public DeviceProfile profile() {
        return player.profile();
    }

    /** Perl: Squeezebox2::play — strm 's'; "make sure volume is set" after it (Squeezebox::stream) */
    @Override
    public boolean stream(StreamRequest<Song> request) {
        Song song = request.song();
        // Perl: Boom::play, Transporter::play — playing from the network again: the input off
        if (player.profile().hasInputs()) AudioInputs.switchInput(player, settings.get(), 0);
        if (request.fromStopped()) elapsedMs = 0;
        else LOGGER.info("Gapless: Queuing next song {} for {}", song.getIndex(), player.id());
        DeviceFrames.StreamStart started;
        Double gain = song.getReplayGain();
        boolean suppressTransition = settings.get().audio().smartTransition()
                && player.playback().map(p -> ReplayGain.suppressTransition(
                        song.getIndex(), i -> p.track(i, true), p.count(), p.repeat())).orElse(false);
        if (song.getConversion() != null) {
            started = start(song.getConversion().format(), request.reconnect(), gain, suppressTransition);
        } else if (song.isRemote() && song.getRemoteStream() != null) {
            RemoteStream remote = song.getRemoteStream();
            started = start(StreamFormat.remote(remote.format(), remote.bitrateKbps(), bufferSecs.getAsInt()),
                    request.reconnect(), gain, suppressTransition);
        } else {
            started = start(StreamFormat.of(song.getTrack()), request.reconnect(), gain, suppressTransition);
        }
        // Perl: Squeezebox::stream — for a remote stream $client->buffering(bufferThreshold * 1024,
        // bufferSecs * 44100 * 2 * 4): the feedback while the stream fills the buffer
        if (song.isRemote()) {
            buffering.start(started.bufferThreshold() * 1024, bufferSecs.getAsInt() * 44_100 * 2 * 4, title(song));
        }
        deviceSettings.sendVolume(player.id());
        return true;
    }

    /** Perl: getCurrentTitle($client, $url) || title($url) */
    private String title(Song song) {
        String title = player.playback().map(playback -> playback.title(song.getIndex())).orElse(null);
        return title != null ? title : song.getStreamUrl();
    }

    /**
     * Perl: _stopClient → Squeezebox::stop — strm 'q' only. Unpausing first would play the old buffer for a moment
     * (Radio: pause, then play another song).
     */
    @Override
    public void stop() {
        buffering.stop();
        player.send(DeviceFrames.streamCommand('q'));
        readyToStream = true;
        paused = false;
        LOGGER.info("Sent strm stop command to player {}", player.id());
        // Perl: Boom::stop, Transporter::stop
        if (player.profile().hasInputs() && player.playsInput()) AudioInputs.switchInput(player, settings.get(), 0);
    }

    /** strm 'f' (Perl: Squeezebox2::flush; Player::flush ends the buffering feedback): ready for another next song */
    @Override
    public void flush() {
        buffering.stop();
        player.send(DeviceFrames.streamCommand('f'));
        readyToStream = true;
    }

    /** strm 'p' (Perl: Player::pause ends the buffering feedback) */
    @Override
    public void pause() {
        buffering.stop();
        if (!paused && elapsedMs > 0 && player.connected()) {
            double now = clock.getAsDouble();
            elapsedMs += Math.round(Math.max(0, now - elapsedAt) * 1000.0);
            elapsedAt = now;
        }
        player.send(DeviceFrames.streamCommand('p'));
        paused = true;
        // Perl: Boom::pause, Transporter::pause
        if (player.profile().hasInputs() && player.playsInput()) AudioInputs.switchInput(player, settings.get(), 0);
    }

    /** strm 'u' (Perl: Player::resume ends the buffering feedback) */
    @Override
    public void resume() {
        buffering.stop();
        player.send(DeviceFrames.streamCommand('u'));
        if (paused) elapsedAt = clock.getAsDouble();
        paused = false;
        // Perl: Boom::resume, Transporter::resume — setLineIn(url), setDigitalInput(url): the input again, with the
        // volume
        if (player.profile().hasInputs() && player.playsInput()) {
            deviceSettings.sendVolume(player.id());
            AudioInputs.switchInput(player, settings.get(),
                    player.playback().map(Playback::currentInput).orElse(0));
        }
    }

    @Override
    public void silence() {
        fades.silence(player);
    }

    @Override
    public void resetVolume() {
        fades.reset(player);
    }

    @Override
    public void fadeVolume(double seconds, Runnable done) {
        fades.fade(player, seconds, done);
    }

    /**
     * Perl: Player::rebuffer — after an output underrun the playing song fills the buffer again: 5 s of its bitrate
     * (else 80 KB, at most the buffer less 4000 bytes) and 5 s of output; the feedback resumes the playback when it
     * is full
     */
    @Override
    public void rebuffer() {
        Song song = engine().playingSong();
        if (song == null) return;
        RemoteStream remote = song.getRemoteStream();
        if (remote != null && remote.isRawPcm()
                && song.getConversion() != null && song.getConversion().format().bufferThreshold() != null) {
            int lowLatency = song.getConversion().format().bufferThreshold() * 1024;
            LOGGER.info("{}: Rebuffering (low-latency): {} / {}", player.id(), bufferFullness, lowLatency);
            bufferReady = false;
            buffering.start(lowLatency, 44_100 * 2 * 4 / 2, title(song));
            return;
        }
        int threshold = 80 * 1024;   // 5 seconds of 128k
        if (song.streamBitrate() > 0) threshold = 5 * (song.streamBitrate() / 8);
        // cheating, really for SliMP3s
        if (bufferSize > 0 && threshold > bufferSize - 4000) threshold = bufferSize - 4000;
        LOGGER.info("{}: Rebuffering: {} / {}", player.id(), bufferFullness, threshold);
        bufferReady = false;
        buffering.start(threshold, 5 * 44_100 * 2 * 4, title(song));
    }

    /** Perl: $client->bufferReady(1) — the buffer is full again (rebuffering) */
    void bufferReady() {
        bufferReady = true;
    }

    @Override
    public boolean isReadyToStream(Song song, Song playingSong) {
        return readyToStream;
    }

    @Override
    public boolean isBufferReady() {
        return bufferReady;
    }

    /** Perl: Player::reportsTrackStart — every hardware player reports STMs */
    @Override
    public boolean reportsTrackStart() {
        return true;
    }

    /**
     * Perl: Squeezebox2::songElapsedSeconds — the time of the last STAT, which comes every few seconds, and what has
     * passed since then while the player plays; 0 until the first one with a time, the sound may start later
     */
    @Override
    public Double songElapsedSeconds() {
        double elapsed = elapsedMs / 1000.0;
        boolean runs = elapsedMs > 0 && !paused && player.connected() && engine().isPlaying(true);
        return runs ? elapsed + Math.max(0, clock.getAsDouble() - elapsedAt) : elapsed;
    }

    /** The player is on a new connection: the time played goes on where the old one lost it */
    void reconnected() {
        elapsedAt = clock.getAsDouble();
    }

    /** Perl: Player::usage — how full the decode buffer is (0 until a STAT gave its size) */
    @Override
    public double bufferUsage() {
        return bufferSize > 0 ? (double) bufferFullness / bufferSize : 0;
    }

    @Override
    public int bufferFullness() {
        return bufferFullness;
    }

    @Override
    public int outputBufferFullness() {
        return outputBufferFullness;
    }

    /** Perl: Prefs::maxRate — no limit for the Squeezebox2 family and wired players, else 320 */
    @Override
    public int defaultMaxBitrate() {
        // Perl: if maxBitrate hasn't been set yet, allow wired squeezeboxen and ALL SB2's to default to no limit
        return has(DeviceProfile.Feature.UNLIMITED_BITRATE) || player.signalStrength().isEmpty() ? 0 : 320;
    }

    // =================================================================================================================
    // strm
    // =================================================================================================================

    /** Perl: Squeezebox::stream_s — strm 's' for a local track or a remote stream (the proxy serves both at /stream) */
    public DeviceFrames.StreamStart start(StreamFormat track) {
        return start(track, false);
    }

    /** As above; reconnect: the stream goes on after the player lost its connection (Perl: flags 0x40) */
    public DeviceFrames.StreamStart start(StreamFormat track, boolean reconnect) {
        return start(track, reconnect, null);
    }

    /** ... with the replay gain in dB, null for none (Perl: canDoReplayGain — only a player that applies one) */
    public DeviceFrames.StreamStart start(StreamFormat track, boolean reconnect, Double replayGain) {
        return start(track, reconnect, replayGain, false);
    }

    /** ... with smart-transition suppression for adjacent tracks of one album */
    public DeviceFrames.StreamStart start(StreamFormat track, boolean reconnect, Double replayGain,
                                          boolean suppressTransition) {
        streamConnected = false;
        PlayerSettings now = settings.get();
        int gain = replayGain != null && has(DeviceProfile.Feature.REPLAY_GAIN) ? DeviceFrames.dBToFixed(replayGain) : 0;
        DeviceFrames.StreamStart start = DeviceFrames.streamStart(track, now.audio(),
                now.streaming().bufferThreshold(), now.hardware().polarityInversion(), reconnect, suppressTransition,
                player.id(), httpPort, gain);
        if (start.reducedThreshold())
            LOGGER.info("stream_s: reducing bufferThreshold to {} KB for small file ({} bytes)", start.bufferThreshold(),
                    track.filesize());
        player.send(start.frame());
        LOGGER.info("stream_s: {} format='{}' samplerate={} channels={} bufThreshold={} port={} replayGain={}",
                player.id(), start.format(), track.samplerate(), track.channels(), start.bufferThreshold(), httpPort,
                replayGain);
        return start;
    }

    /**
     * Perl: requestStatus — a STAT at once: strm 't' (Squeezebox2::requestStatus, Squeezebox::stream 't'), the SB1
     * i2cc (Squeezebox1::requestStatus)
     */
    public void requestStatus() {
        if (has(DeviceProfile.Feature.STATUS_BY_I2C)) {
            player.send("i2cc", new byte[0]);
        } else if (player.connection() != null) {   // Perl: return unless ($client->opened())
            player.send(DeviceFrames.streamStatus(settings.get().hardware().polarityInversion()));
        }
    }

    // =================================================================================================================
    // What the player reports
    // =================================================================================================================

    /**
     * Perl: _stat_handler — the buffers and the time of the STAT, then its event: the decode buffer (size and
     * fullness; the Squeezebox 1 before revision 20 reports its read and write pointers), the output buffer
     */
    public void stat(ClientFrame.Stat stat) {
        if (has(DeviceProfile.Feature.READ_WRITE_POINTERS)) {
            bufferSize = 262_144;
            long fullness = stat.fullnessB() - stat.fullnessA();
            bufferFullness = (int) (fullness < 0 ? bufferSize + fullness : fullness);
        } else {
            bufferSize = (int) stat.fullnessA();
            bufferFullness = (int) stat.fullnessB();
        }
        if (stat.hasPlayPosition()) {
            outputBufferFullness = (int) stat.outputBufferFullness();
            elapsedMs = stat.elapsedMilliseconds();
            elapsedAt = clock.getAsDouble();
        }
        event(stat.event());
    }

    /**
     * Perl: _http_response_handler — the player sent the HTTP response headers of the stream; JSlimServer proxies all
     * streams, so only the connecting flag is cleared: a DSCO with reason≠0 after it is a lost stream, not a failed
     * connect.
     */
    public void httpResponse() {
        connecting = false;
    }

    /** Perl: _disco_handler — the data connection of the stream closed */
    public void disconnected(ClientFrame.Disconnect disco) {
        String reason = disco.reasonText();
        LOGGER.info("Player {} data channel disconnected: {}", player.id(), reason);
        if (disco.reason() != 0) LOGGER.warn("Player {} unexpected data stream disconnect: {}", player.id(), reason);
        if (connecting) {
            connecting = false;
            readyToStream = true;
        }
        if (disco.reason() != 0 && !engine().isStreamout()) {
            failedDirectStream(reason);
            if (engine().isPlaying(true) && bufferFullness == 0) engine().playerStopped();
        } else {
            event("EoS");
        }
    }

    /** Perl: Squeezebox2::failedDirectStream — bug 10407, make sure ready to stream again */
    private void failedDirectStream(String reason) {
        LOGGER.warn("failedDirectStream: {} reason={}", player.id(), reason);
        readyToStream = true;
        engine().playerStreamingFailed(reason != null ? reason : "PROBLEM_CONNECTING", false);
    }

    /** Perl: Squeezebox2::statHandler, Squeezebox1::statHandler — a STAT code, or EoS after a DSCO */
    void event(String code) {
        switch (code) {
            case "STMd", "STMl", "STMs", "STMu", "STMc", "STMn", "STMo", "STMa" ->
                    LOGGER.info("statHandler: {} code={}", player.id(), code);
            default -> LOGGER.debug("statHandler: {} code={}", player.id(), code);
        }
        if (has(DeviceProfile.Feature.SQUEEZEBOX1_EVENTS)) sb1Event(code);
        else squeezebox2Event(code);
    }

    private void squeezebox2Event(String code) {
        // STMc = connect: from now on the events of this stream count
        if ("STMc".equals(code)) {
            streamConnected = true;
        } else if (!streamConnected) {
            LOGGER.debug("statHandler: ignoring {} — no STMc yet", code);
            return;
        }
        switch (code) {
            case "STMd" -> { readyToStream = true; engine().playerReadyToStream(); }
            case "STMn" -> { readyToStream = true; engine().playerStreamingFailed("DECODE_ERROR", false); }
            case "STMl" -> { bufferReady = true; engine().playerBufferReady(); }
            case "STMu" -> { readyToStream = true; engine().playerStopped(); }
            case "STMa" -> bufferReady = true;
            case "STMc" -> { readyToStream = false; bufferReady = false; connecting = true; }
            case "STMs" -> engine().playerTrackStarted();
            case "STMo" -> engine().playerOutputUnderrun();
            case "EoS" -> engine().playerEndOfStream();
            default -> engine().playerStatusHeartbeat();
        }
    }

    /**
     * Perl: Squeezebox1::statHandler — STMa is the track start, STMu stops (Perl checks the streaming socket for an
     * underrun first; there is none here); no EoS (no direct streaming)
     */
    private void sb1Event(String code) {
        switch (code) {
            case "STMl" -> { bufferReady = true; engine().playerBufferReady(); }
            case "STMu" -> { readyToStream = true; engine().playerStopped(); }
            case "STMa" -> { bufferReady = true; engine().playerTrackStarted(); }
            case "STMc" -> { readyToStream = false; bufferReady = false; }
            default -> engine().playerStatusHeartbeat();
        }
    }
}
