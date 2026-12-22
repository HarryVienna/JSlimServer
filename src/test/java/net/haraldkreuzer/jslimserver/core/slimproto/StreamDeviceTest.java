package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.playback.StreamFormat;
import net.haraldkreuzer.jslimserver.core.playback.StreamRequest;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The strm frames of the player device and the STAT codes as events of the engine. */
class StreamDeviceTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");
    private static final DeviceProfile SB3 = DeviceProfiles.of(4, 137, ID, "");
    private static final DeviceProfile SB1 = DeviceProfiles.of(2, 40, ID, "");
    private static final int PORT = 9000;

    private final List<DeviceFrame> frames = new ArrayList<>();
    private final DeviceSettings deviceSettings = mock(DeviceSettings.class);
    @SuppressWarnings("unchecked")
    private final PlaybackEngine<Song> engine = mock(PlaybackEngine.class);
    /** catches what the device posts and schedules */
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    /** runs the steps of the player as they run when it plays: in its mailbox */
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final List<PlayerEvent> events = new ArrayList<>();
    /** the clock of the device, epoch seconds */
    private double now = 1000;

    private final Connection connection = mock(Connection.class);

    private StreamDevice device(DeviceProfile profile) {
        when(connection.isOpen()).thenReturn(true);
        doAnswer(call -> frames.add(new DeviceFrame(call.getArgument(0), call.getArgument(1))))
                .when(connection).send(anyString(), any());
        Player player = new Players().connect(ID, connection, profile, "137");
        StreamDevice device = new StreamDevice(player, () -> PlayerSettings.defaults(profile), () -> 3, deviceSettings,
                mock(VolumeFades.class), PORT, mailbox, events::add, () -> now);
        Playback playback = mock(Playback.class);
        when(playback.engine()).thenReturn(engine);
        inMailbox(() -> player.playback(playback));
        return device;
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    private void inMailbox(Runnable step) {
        mailboxes.of(ID).run(step);
    }

    private static Song song(StreamFormat format) {
        Song song = mock(Song.class);
        when(song.getConversion()).thenReturn(format != null ? new Song.Conversion(format, 0) : null);
        // no replay gain (a mock answers 0.0 for a Double, which would be 0 dB)
        when(song.getReplayGain()).thenReturn(null);
        return song;
    }

    /** The 24 bytes of a strm 's' with the defaults of the settings (transition none, 10 s; no polarity inversion) */
    private static byte[] streamStart(char format, char sampleSize, char sampleRate, char channels, char endian,
                                      int bufferThreshold, int outputThreshold) {
        byte[] request = ("GET /stream?player=" + ID.value() + " HTTP/1.0\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] head = {'s', '1', (byte) format, (byte) sampleSize, (byte) sampleRate, (byte) channels, (byte) endian,
                (byte) bufferThreshold, 0, 10, '0', 0, (byte) outputThreshold, 0, 0, 0, 0, 0,
                (byte) (PORT >> 8), (byte) PORT, 0, 0, 0, 0};
        byte[] frame = Arrays.copyOf(head, head.length + request.length);
        System.arraycopy(request, 0, frame, head.length, request.length);
        return frame;
    }

    private DeviceFrame last() {
        return frames.getLast();
    }

    // =================================================================================================================
    // strm
    // =================================================================================================================

    @Test
    void stream_aFlac_sendsStrmS_thenTheVolume() {
        StreamDevice device = device(SB3);
        inMailbox(() -> device.stream(new StreamRequest<>(song(new StreamFormat("flc", 44100, 16, 2, null, null)), null, null, true)));

        assertThat(last().op()).isEqualTo("strm");
        assertThat(last().payload()).isEqualTo(streamStart('f', '?', '?', '?', '?', 255, 0));
        verify(deviceSettings).sendVolume(ID);
    }

    @Test
    void stream_aHighResolutionFlac_hasAnOutputThreshold() {
        inMailbox(() -> device(SB3).start(new StreamFormat("flc", 96000, 24, 2, null, null)));

        assertThat(last().payload()).isEqualTo(streamStart('f', '?', '?', '?', '?', 255, 20));
    }

    @Test
    void stream_aWav_carriesThePcmFields_littleEndian() {
        inMailbox(() -> device(SB3).start(new StreamFormat("wav", 48000, 24, 2, null, null)));

        assertThat(last().payload()).isEqualTo(streamStart('p', '2', '4', '2', '1', 255, 0));
    }

    @Test
    void stream_dsd_isFormatD_withDsfOrDsdiffInTheSizeField() {
        inMailbox(() -> device(SB3).start(new StreamFormat("dsf", 2822400, 1, 2, null, null)));
        assertThat(last().payload()).isEqualTo(streamStart('d', '0', '?', '?', '?', 255, 0));

        inMailbox(() -> device(SB3).start(new StreamFormat("dff", 2822400, 1, 2, null, null)));
        assertThat(last().payload()).isEqualTo(streamStart('d', '1', '?', '?', '?', 255, 0));
    }

    @Test
    void stream_theReplayGainGoesAs16_16_onlyToAPlayerThatAppliesIt() {
        inMailbox(() -> device(SB3).start(new StreamFormat("flc", 44100, 16, 2, null, null), false, -6.0));
        // Perl: dBToFixed(-6) — 8 bits of accuracy: int(0.501 * 256 + 0.5) * 256 = 128 * 256
        assertThat(ByteBuffer.wrap(last().payload(), 14, 4).getInt()).isEqualTo(128 * 256);

        inMailbox(() -> device(SB3).start(new StreamFormat("flc", 44100, 16, 2, null, null), false, null));
        assertThat(ByteBuffer.wrap(last().payload(), 14, 4).getInt()).isZero();
    }

    @Test
    void stream_anAiff_isBigEndian() {
        inMailbox(() -> device(SB3).start(new StreamFormat("aif", 44100, 16, 2, null, null)));

        assertThat(last().payload()).isEqualTo(streamStart('p', '1', '3', '2', '0', 255, 0));
    }

    @Test
    void stream_aSmallFile_reducesTheBufferThreshold() {
        // Perl: stream_s — "Reduce buffer threshold if a file is really small"
        inMailbox(() -> device(SB3).start(new StreamFormat("mp3", null, null, null, 100 * 1024L, null)));

        assertThat(last().payload()).isEqualTo(streamStart('m', '?', '?', '?', '?', 100, 1));
    }

    @Test
    void stream_aRemoteStream_buffersTheSecondsOfItsBitrate() {
        // Perl: Squeezebox::play — 3 s at 128 kbit/s = 48 KB, like the LMS for SWR3
        Song song = song(null);
        when(song.isRemote()).thenReturn(true);
        when(song.getRemoteStream()).thenReturn(new RemoteStream("https://example/swr3.mp3", "audio/mpeg", 128,
                "SWR3", new ByteArrayInputStream(new byte[0])));
        when(song.getIndex()).thenReturn(1);

        inMailbox(() -> device(SB3).stream(new StreamRequest<>(song, null, null, false)));

        assertThat(last().payload()).isEqualTo(streamStart('m', '?', '?', '?', '?', 48, 1));
    }

    @Test
    void stop_pause_resume_flush_sendTheirCommands() {
        StreamDevice device = device(SB3);
        inMailbox(() -> device.stop());
        inMailbox(() -> device.pause());
        inMailbox(() -> device.resume());
        inMailbox(() -> device.flush());

        assertThat(frames).extracting(frame -> (char) frame.payload()[0]).containsExactly('q', 'p', 'u', 'f');
        assertThat(frames).allSatisfy(frame -> assertThat(frame.payload()).hasSize(24));
    }

    @Test
    void requestStatus_isAStrmT_andTheSb1sI2cc() {
        inMailbox(() -> device(SB3).requestStatus());
        assertThat(last().op()).isEqualTo("strm");
        assertThat((char) last().payload()[0]).isEqualTo('t');

        inMailbox(() -> device(SB1).requestStatus());
        assertThat(last().op()).isEqualTo("i2cc");
    }

    // =================================================================================================================
    // STAT
    // =================================================================================================================

    @Test
    void events_countOnlyAfterTheStmcOfTheStartedStream() {
        StreamDevice device = device(SB3);
        inMailbox(() -> device.start(new StreamFormat("mp3", null, null, null, null, null)));

        inMailbox(() -> device.event("STMl"));                 // of the stream before
        verifyNoInteractions(engine);
        assertThat(device.isBufferReady()).isFalse();

        inMailbox(() -> device.event("STMc"));
        assertThat(device.isReadyToStream(null, null)).isFalse();
        inMailbox(() -> device.event("STMl"));
        verify(engine).playerBufferReady();
        assertThat(device.isBufferReady()).isTrue();
        inMailbox(() -> device.event("STMs"));
        verify(engine).playerTrackStarted();
        inMailbox(() -> device.event("STMd"));
        verify(engine).playerReadyToStream();
        assertThat(device.isReadyToStream(null, null)).isTrue();
        inMailbox(() -> device.event("STMt"));
        verify(engine).playerStatusHeartbeat();
    }

    @Test
    void stmn_isADecodeError() {
        StreamDevice device = device(SB3);
        inMailbox(() -> device.event("STMc"));
        inMailbox(() -> device.event("STMn"));

        verify(engine).playerStreamingFailed("DECODE_ERROR", false);
    }

    @Test
    void theSb1_startsTheTrackAtStma_withoutWaitingForStmc() {
        // Perl: Squeezebox1::statHandler
        StreamDevice device = device(SB1);
        inMailbox(() -> device.event("STMa"));
        verify(engine).playerTrackStarted();
        inMailbox(() -> device.event("STMu"));
        verify(engine).playerStopped();
    }

    @Test
    void theSb1_isLimitedTo320kbps_onlyWireless() {
        StreamDevice sb1 = device(SB1);
        assertThat(sb1.defaultMaxBitrate()).isZero();

        Player wireless = new Players().connect(ID, TestDevice.to(frames::add), SB1, "40");
        wireless.statSignalStrength(70);
        assertThat(new StreamDevice(wireless, () -> PlayerSettings.defaults(SB1), () -> 3, deviceSettings,
                mock(VolumeFades.class), PORT, mailbox, events::add, () -> now).defaultMaxBitrate()).isEqualTo(320);
        assertThat(device(SB3).defaultMaxBitrate()).isZero();
    }

    // =================================================================================================================
    // STAT: the decode buffer
    // =================================================================================================================

    /** A STAT heartbeat with the decode buffer's fields (size and fullness; the SB1's read and write pointers) */
    private static ClientFrame.Stat stat(long fullnessA, long fullnessB) {
        return new ClientFrame.Stat("STMt", 0, 0, 0, fullnessA, fullnessB, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                ClientFrame.Stat.WITH_ELAPSED_MILLISECONDS);
    }

    @Test
    void bufferUsage_isTheFullnessOfTheDecodeBuffer() {
        // Perl: Player::usage — the paused radio stream stops when the buffer is full (Bug 7620, _CheckPaused)
        StreamDevice device = device(SB3);
        assertThat(device.bufferUsage()).isZero();   // no STAT yet

        inMailbox(() -> device.stat(stat(1_000_000, 990_000)));
        assertThat(device.bufferUsage()).isEqualTo(0.99);
    }

    @Test
    void bufferUsage_ofTheSb1_isTheDistanceOfItsPointers() {
        // the Squeezebox 1 before revision 20 reports its read and write pointers (Perl: _stat_handler)
        StreamDevice device = device(DeviceProfiles.of(2, 10, ID, ""));
        // the write pointer has wrapped around the 256 KiB buffer: 262144 - 100 + 50
        inMailbox(() -> device.stat(stat(100, 50)));
        assertThat(device.bufferUsage()).isEqualTo((262_144 - 50) / 262_144.0);
    }

    // =================================================================================================================
    // STAT: the time played
    // =================================================================================================================

    /** A STAT heartbeat with the time played */
    private void reports(StreamDevice device, long elapsedMs) {
        inMailbox(() -> device.stat(new ClientFrame.Stat("STMt", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, elapsedMs / 1000, 0,
                elapsedMs, 0, 0, ClientFrame.Stat.WITH_ELAPSED_MILLISECONDS)));
    }

    private double elapsed(StreamDevice device) {
        return mailboxes.of(ID).call(device::songElapsedSeconds);
    }

    @Test
    void theTimePlayedGoesOnBetweenTwoReports() {
        when(engine.isPlaying(true)).thenReturn(true);
        StreamDevice device = device(SB3);
        now += 2;
        assertThat(elapsed(device)).isZero();        // no report yet: the sound may start later

        reports(device, 20_000);
        assertThat(elapsed(device)).isEqualTo(20);
        now += 4;
        assertThat(elapsed(device)).isEqualTo(24);
        reports(device, 23_500);                     // the player knows best
        assertThat(elapsed(device)).isEqualTo(23.5);

        when(engine.isPlaying(true)).thenReturn(false);   // buffers again
        now += 4;
        assertThat(elapsed(device)).isEqualTo(23.5);
    }

    @Test
    void theTimePlayedStandsStillInAPause() {
        when(engine.isPlaying(true)).thenReturn(true);
        StreamDevice device = device(SB3);
        reports(device, 20_000);
        inMailbox(device::pause);
        reports(device, 21_000);

        now += 60;
        assertThat(elapsed(device)).isEqualTo(21);
        inMailbox(device::resume);
        assertThat(elapsed(device)).isEqualTo(21);   // the minute of the pause does not count
        now += 2;
        assertThat(elapsed(device)).isEqualTo(23);
    }

    @Test
    void pauseWithoutStatDoesNotJumpBackwardsOnResume() {
        when(engine.isPlaying(true)).thenReturn(true);
        StreamDevice device = device(SB3);
        reports(device, 20_000);
        now += 4;
        inMailbox(device::pause);

        now += 60;
        assertThat(elapsed(device)).isEqualTo(24);
        inMailbox(device::resume);
        assertThat(elapsed(device)).isEqualTo(24);
        now += 2;
        assertThat(elapsed(device)).isEqualTo(26);
    }

    @Test
    void theTimePlayedGoesOnWhereALostConnectionLeftIt() {
        when(engine.isPlaying(true)).thenReturn(true);
        StreamDevice device = device(SB3);
        reports(device, 20_000);
        when(connection.isOpen()).thenReturn(false);
        now += 60;
        assertThat(elapsed(device)).isEqualTo(20);

        when(connection.isOpen()).thenReturn(true);
        inMailbox(device::reconnected);
        now += 1;
        assertThat(elapsed(device)).isEqualTo(21);
    }

    // =================================================================================================================
    // DSCO
    // =================================================================================================================

    @Test
    void aNormalDisconnect_isTheEndOfTheStream() {
        StreamDevice device = device(SB3);
        inMailbox(() -> device.event("STMc"));
        inMailbox(() -> device.disconnected(new ClientFrame.Disconnect(0)));

        verify(engine).playerEndOfStream();
        verify(engine, never()).playerStreamingFailed(anyString(), anyBoolean());
    }

    @Test
    void aLostStream_failsAndStopsAPlayerWithAnEmptyBuffer() {
        // Perl: _disco_handler — reason≠0 and not streamed out: failedDirectStream; playing with an empty buffer: stopped
        StreamDevice device = device(SB3);
        when(engine.isPlaying(true)).thenReturn(true);
        inMailbox(() -> device.disconnected(new ClientFrame.Disconnect(2)));

        verify(engine).playerStreamingFailed("Connection reset by remote host", false);
        verify(engine).playerStopped();
        assertThat(device.isReadyToStream(null, null)).isTrue();
    }

    @Test
    void aLostStreamAfterStreamout_isTheEndOfTheStream() {
        StreamDevice device = device(SB3);
        inMailbox(() -> device.event("STMc"));
        when(engine.isStreamout()).thenReturn(true);
        inMailbox(() -> device.disconnected(new ClientFrame.Disconnect(4)));

        verify(engine).playerEndOfStream();
    }
}
