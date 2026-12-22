package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.device.VolumeCurve;
import net.haraldkreuzer.jslimserver.core.player.VolumeSequence;
import net.haraldkreuzer.jslimserver.core.playback.StreamFormat;

import java.net.Inet4Address;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.List;
import java.util.OptionalInt;

/**
 * The frames that set the audio (and the display's brightness) of a device, byte for byte as the LMS sends them.
 */
public final class DeviceFrames {

    private DeviceFrames() {
    }

    /** Perl: @volume_map in Squeezebox2.pm — the old-style gain of firmware before 22, by volume 0–100 */
    private static final int[] VOLUME_MAP = {
            0, 1, 1, 1, 2, 2, 2, 3, 3, 4,
            5, 5, 6, 6, 7, 8, 9, 9, 10, 11,
            12, 13, 14, 15, 16, 16, 17, 18, 19, 20,
            22, 23, 24, 25, 26, 27, 28, 29, 30, 32,
            33, 34, 35, 37, 38, 39, 40, 42, 43, 44,
            46, 47, 48, 50, 51, 53, 54, 56, 57, 59,
            60, 61, 63, 65, 66, 68, 69, 71, 72, 74,
            75, 77, 79, 80, 82, 84, 85, 87, 89, 90,
            92, 94, 96, 97, 99, 101, 103, 104, 106, 108, 110,
            112, 113, 115, 117, 119, 121, 123, 125, 127, 128
    };

    /**
     * Perl: Squeezebox2::volume — the gain of both channels, old style (firmware before 22) and new style (16.16 fixed
     * point), with the balance, the digital volume control and the attenuation of the preamp. A volume of 0 or below
     * (muted) is silence. The volume has a fraction during a fade (Perl: fade_volume; the old style gain of
     * int($volume)). The frame has 18 bytes, 22 with the sequence number, 28 with a controller's sequence.
     */
    public static DeviceFrame audg(double volume, VolumeCurve curve, PlayerSettings.Audio audio, VolumeSequence sequence) {
        long oldGain = volume > 0 ? VOLUME_MAP[Math.min((int) volume, 100)] : 0;
        long newGain = volume > 0 ? dBToFixed(curve.decibels(volume)) : 0;
        int balance = audio.balance();
        double left = balance > 0 ? (25 - balance) / 25.0 : 1;
        double right = balance < 0 ? (25 + balance) / 25.0 : 1;
        int preamp = 255 - (int) (2 * audio.preampAttenuation());

        ByteBuffer frame = ByteBuffer.allocate(sequence.controllerId() != null ? 28 : sequence.number() != null ? 22 : 18);
        // Perl: pack('N', $gain * $left) — the product truncated to a whole number
        frame.putInt((int) (long) (oldGain * left));
        frame.putInt((int) (long) (oldGain * right));
        frame.put((byte) (audio.digitalVolumeControl() ? 1 : 0));
        frame.put((byte) preamp);
        frame.putInt((int) (long) (newGain * left));
        frame.putInt((int) (long) (newGain * right));
        if (sequence.controllerId() != null) {
            frame.putInt(sequence.controllerNumber() != null ? sequence.controllerNumber() : 0);
            // Perl: pack('a6') — the id, cut or filled with zero bytes to six
            byte[] id = new byte[6];
            byte[] given = sequence.controllerId().getBytes(StandardCharsets.UTF_8);
            System.arraycopy(given, 0, id, 0, Math.min(6, given.length));
            frame.put(id);
        } else if (sequence.number() != null) {
            frame.putInt(sequence.number());
        }
        return new DeviceFrame("audg", frame.array());
    }

    /** Perl: Squeezebox2::dBToFixed — 16.16 fixed point, with 8 bits of accuracy from −30 dB to 0 dB */
    public static int dBToFixed(double db) {
        double floatMult = Math.pow(10.0, db / 20.0);
        if (db >= -30 && db <= 0) return (int) (floatMult * (1 << 8) + 0.5) * (1 << 8);
        return (int) (floatMult * (1 << 16) + 0.5);
    }

    // =================================================================================================================
    // The settings the player keeps itself (Perl: Squeezebox2::setPlayerSetting, getPlayerSetting)
    // =================================================================================================================

    /** Perl: setPlayerSetting — pack('C' . $pack): the id, then the name as text with a zero byte (Z*) or a byte */
    static DeviceFrame setd(FirmwareSetting setting, Object value) {
        byte[] data;
        if (setting.isText()) {
            byte[] text = ((String) value).getBytes(StandardCharsets.UTF_8);
            data = new byte[text.length + 2];
            System.arraycopy(text, 0, data, 1, text.length);
        } else {
            data = new byte[]{0, (byte) (int) value};
        }
        data[0] = (byte) setting.id;
        return new DeviceFrame("setd", data);
    }

    /** Perl: getPlayerSetting — only the id: the player answers with its value (SETD) */
    static DeviceFrame setdQuery(FirmwareSetting setting) {
        return new DeviceFrame("setd", new byte[]{(byte) setting.id});
    }

    // =================================================================================================================
    // Transporter and Boom: clock, effects loop, filter, analog output
    // =================================================================================================================

    // =================================================================================================================
    // strm: the stream (Perl: Squeezebox::stream_s, Squeezebox::stream — pack 'aaaaaaaCCCaCCCNnN', 24 bytes)
    // =================================================================================================================

    /** The strm 's' frame and what it chose */
    public record StreamStart(DeviceFrame frame, char format, int bufferThreshold, boolean reducedThreshold) {
    }

    /**
     * Perl: Squeezebox::stream_s — command 's', autostart '1', the format byte and the PCM fields of the content type,
     * the buffer threshold (smaller for a small file), S/PDIF auto, the transition of the settings, the flags
     * (polarity inversion), the output threshold, the server's port (the address of the control connection), and the
     * HTTP request for /stream with the player's id.
     *
     * @param reconnect  the stream goes on after the player lost its connection (Perl: flags 0x40)
     * @param replayGain 16.16 fixed point, 0 for none (Perl: canDoReplayGain)
     */
    public static StreamStart streamStart(StreamFormat track,
                                          PlayerSettings.Audio audio, boolean polarityInversion, boolean reconnect,
                                          PlayerId playerId, int httpPort, int replayGain) {
        return streamStart(track, audio, 255, polarityInversion, reconnect, false, playerId, httpPort, replayGain);
    }

    /**
     * Perl: Squeezebox::stream_s — full strm 's' with player bufferThreshold, smart-transition suppression and
     * combined-mono output channels.
     */
    public static StreamStart streamStart(StreamFormat track, PlayerSettings.Audio audio, int defaultBufferThreshold,
                                          boolean polarityInversion, boolean reconnect, boolean suppressTransition,
                                          PlayerId playerId, int httpPort, int replayGain) {
        String contentType = track.contentType() != null ? track.contentType().toLowerCase() : "mp3";
        char format;
        char sampleSize = '?';
        char sampleRate = '?';
        char channels = '?';
        char endian = '?';
        int outputThreshold;
        switch (contentType) {
            case "flc", "flac" -> {
                format = 'f';
                int rate = track.samplerate() != null ? track.samplerate() : 44100;
                outputThreshold = rate >= 88200 ? 20 : 0;
            }
            case "ogg", "oga" -> {
                format = 'o';
                outputThreshold = 20;
            }
            case "aac", "mp4", "m4a" -> {
                // pcmsamplesize: '2' ADTS, '5' the mp4ff container
                format = 'a';
                sampleSize = "aac".equals(contentType) ? '2' : '5';
                outputThreshold = 0;
            }
            case "dsf", "dff" -> {
                // Perl: Squeezebox::stream_s — format 'd', the pcm sample size field tells DSF (0) from DSDIFF (1)
                format = 'd';
                sampleSize = "dsf".equals(contentType) ? '0' : '1';
                outputThreshold = 0;
            }
            case "wma", "asx" -> {
                format = 'w';
                outputThreshold = 10;
            }
            case "wav", "pcm", "aif", "aiff" -> {
                format = 'p';
                sampleSize = pcmSampleSize(track.samplesize() != null ? track.samplesize() : 16);
                sampleRate = pcmSampleRate(track.samplerate() != null ? track.samplerate() : 44100);
                channels = track.channels() != null ? (char) ('0' + Math.min(track.channels(), 9)) : '2';
                // WAV little endian, AIFF big endian
                endian = contentType.startsWith("aif") ? '0' : '1';
                outputThreshold = 0;
            }
            default -> {
                // assume mp3
                format = 'm';
                outputThreshold = 1;
            }
        }

        // Reduce buffer threshold if a file is really small
        int bufferThreshold = track.bufferThreshold() != null ? track.bufferThreshold() : defaultBufferThreshold;
        boolean reduced = false;
        if (track.filesize() != null && track.filesize() > 0 && track.filesize() < bufferThreshold * 1024L) {
            bufferThreshold = Math.max(2, (int) (track.filesize() / 1024));
            reduced = true;
        }

        int transition = suppressTransition ? 0 : audio.transition().ordinal();
        int flags = (polarityInversion ? 0x03 : 0) | (reconnect ? 0x40 : 0);
        // Perl: Squeezebox.pm — without sync groups, only combined mono (0x03) applies
        if (audio.outputChannels() == PlayerSettings.OutputChannels.COMBINED) flags |= (0x03 << 2);

        byte[] request = ("GET /stream?player=" + playerId.value() + " HTTP/1.0\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        ByteBuffer frame = ByteBuffer.allocate(24 + request.length);
        frame.put((byte) 's').put((byte) '1').put((byte) format).put((byte) sampleSize).put((byte) sampleRate)
                .put((byte) channels).put((byte) endian)
                .put((byte) bufferThreshold)
                .put((byte) 0)                                                 // S/PDIF auto
                .put((byte) audio.transitionDuration().toSeconds())
                .put((byte) ('0' + transition))
                .put((byte) flags)
                .put((byte) outputThreshold)
                .put((byte) 0)                                                 // slave streams
                .putInt(replayGain)                                            // replay gain, 16.16
                .putShort((short) httpPort)
                .putInt(0)                                                     // server IP: the control connection's
                .put(request);
        return new StreamStart(new DeviceFrame("strm", frame.array()), format, bufferThreshold, reduced);
    }

    /** Perl: Squeezebox.pm pcm_sample_sizes — $track->samplesize() || 16 */
    private static char pcmSampleSize(int bits) {
        return switch (bits) {
            case 8 -> '0';
            case 24 -> '2';
            case 32 -> '3';
            default -> '1';
        };
    }

    /** Perl: Squeezebox2.pm pcm_sample_rates — 44.1 kHz if unknown */
    private static char pcmSampleRate(int hz) {
        return switch (hz) {
            case 8000 -> '5';
            case 11025 -> '0';
            case 12000 -> '6';
            case 16000 -> '7';
            case 22050 -> '1';
            case 24000 -> '8';
            case 32000 -> '2';
            case 48000 -> '4';
            case 88200 -> ':';
            case 96000 -> '9';
            default -> '3';
        };
    }

    /** strm 'q' (stop), 'p' (pause), 'u' (unpause): the command, then zeros */
    public static DeviceFrame streamCommand(char command) {
        byte[] frame = new byte[24];
        frame[0] = (byte) command;
        return new DeviceFrame("strm", frame);
    }

    /**
     * Perl: Squeezebox::stream($client, 't') — the generic frame of a command without a stream ('t': report the
     * status now): autostart '0', format 'm', the PCM fields '?', transition type '0', the flags
     */
    public static DeviceFrame streamStatus(boolean polarityInversion) {
        ByteBuffer frame = ByteBuffer.allocate(24);
        frame.put((byte) 't').put((byte) '0').put((byte) 'm').put((byte) '?').put((byte) '?').put((byte) '?')
                .put((byte) '?').put((byte) 0).put((byte) 0).put((byte) 0).put((byte) '0')
                .put((byte) (polarityInversion ? 0x03 : 0));
        return new DeviceFrame("strm", frame.array());
    }

    /**
     * Perl: Boom::setLineIn, Transporter::setDigitalInput — audp, pack('C', $input): 0 the network, 1 the line in,
     * 1–4 the digital inputs of the Transporter
     */
    public static DeviceFrame audioInput(int input) {
        return new DeviceFrame("audp", new byte[]{(byte) input});
    }

    /**
     * Perl: Commands clientConnectCommand — serv, pack('N', $host): the player connects to the server at that IPv4
     * address (the sync group id after it is not sent: no synchronisation)
     */
    public static DeviceFrame serv(Inet4Address server) {
        return new DeviceFrame("serv", server.getAddress());
    }

    /** Perl: Squeezebox2::audio_outputs_enable — pack('CC', $enabled, $enabled): S/PDIF and DAC */
    public static DeviceFrame audioOutputs(boolean enabled) {
        byte flag = (byte) (enabled ? 1 : 0);
        return new DeviceFrame("aude", new byte[]{flag, flag});
    }

    /** Perl: Transporter::updateClockSource */
    public static DeviceFrame clockSource(PlayerSettings.ClockSource source) {
        return new DeviceFrame("audc", new byte[]{(byte) source.ordinal()});
    }

    /** Perl: Transporter::updateEffectsLoop */
    public static DeviceFrame effectsLoop(PlayerSettings.FxLoopSource source, PlayerSettings.FxLoopClock clock) {
        return new DeviceFrame("audf", new byte[]{(byte) source.ordinal(), (byte) clock.ordinal()});
    }

    /** Perl: Transporter::updateRolloff */
    public static DeviceFrame rolloff(boolean slow) {
        return new DeviceFrame("audr", new byte[]{(byte) (slow ? 1 : 0)});
    }

    /** Perl: Boom::setAnalogOutMode — 0 headphone (internal speakers off), 1 sub out, 2 always on, 3 always off */
    public static DeviceFrame analogOut(PlayerSettings.AnalogOut mode) {
        return new DeviceFrame("audo", new byte[]{(byte) mode.ordinal()});
    }

    /**
     * Perl: Boom::setRTCTime — first the display format of the clock (bit 1 always: the RTC counts 24 hours; bit 2
     * for a 24-hour display; bit 3 marks the time as set), then the time in BCD
     */
    public static List<DeviceFrame> rtcTime(boolean twelveHours, LocalTime now) {
        return List.of(
                new DeviceFrame("rtcs", new byte[]{0x00, (byte) (twelveHours ? 0b00001010 : 0b00001110)}),
                new DeviceFrame("rtcs", new byte[]{0x03, bcd(now.getHour()), bcd(now.getMinute()), bcd(now.getSecond())}));
    }

    /** Perl: Slim::Utils::DateTime::bcdTime */
    private static byte bcd(int value) {
        return (byte) (value / 10 * 16 + value % 10);
    }

    // =================================================================================================================
    // The display's brightness
    // =================================================================================================================

    /** Perl: Display::Squeezebox2 brightnessMap — 65535 is off */
    private static final int[] SQUEEZEBOX2_BRIGHTNESS = {65535, 0, 1, 3, 4};
    /** Perl: Display::SqueezeboxG brightnessMap */
    private static final int[] SQUEEZEBOX_G_BRIGHTNESS = {0, 1, 4, 16, 30};

    /**
     * Perl: brightnessMap of the display — the value of the level for the display's register; empty for a display
     * without one (none; a text display takes its level when it draws). The Boom's level 6 is the light
     * sensor's mode: the sensor's value divided by the upper byte plus the lower byte.
     */
    public static OptionalInt brightnessValue(DeviceProfile.Display display,
                                              PlayerSettings.Display.Brightness settings, int level) {
        int[] map = switch (display) {
            case SQUEEZEBOX2, TRANSPORTER -> SQUEEZEBOX2_BRIGHTNESS;
            case SQUEEZEBOX_G -> SQUEEZEBOX_G_BRIGHTNESS;
            case BOOM -> new int[]{0, 1, 2, 3, 4, 5, (21 - settings.autoSensitivity()) * 256 + settings.minAuto()};
            case NONE, TEXT -> null;
        };
        return map == null ? OptionalInt.empty() : OptionalInt.of(map[Math.clamp(level, 0, map.length - 1)]);
    }

    /**
     * Perl: Boom::setRTCAlarm — the alarm clock of the Boom at a time of day, always in 24h mode: hour and minute in
     * BCD, the MSB (0x80) makes them active; the second frame is the alarm's volume
     */
    public static List<DeviceFrame> rtcAlarm(LocalTime time, int volume) {
        return List.of(new DeviceFrame("rtcs", new byte[]{0x04, (byte) (bcd(time.getHour()) | 0x80),
                        (byte) (bcd(time.getMinute()) | 0x80)}),
                new DeviceFrame("rtcs", new byte[]{0x05, (byte) volume}));
    }

    /** Perl: Boom::setRTCAlarm(undef) — clear the alarm clock of the Boom */
    public static DeviceFrame rtcAlarmClear() {
        return new DeviceFrame("rtcs", new byte[]{0x04, 0x00, 0x00});
    }

    /** Perl: Slimproto — ask the player to request its firmware update (it answers UREQ) */
    public static DeviceFrame updateRequest() {
        return new DeviceFrame("ureq", new byte[0]);
    }

    /** Perl: upgradeFirmware_SDK5 — a part of the firmware image, 1024 bytes at most */
    public static DeviceFrame updateData(byte[] part) {
        return new DeviceFrame("upda", part);
    }

    /** Perl: upgradeFirmware_SDK5 — the image is sent ("upgrade done"): the player flashes it and starts again */
    public static DeviceFrame updateDone() {
        return new DeviceFrame("updn", new byte[]{' '});
    }

    /**
     * Perl: Transporter::updateKnob — a new list for the knob: pack "NNCcncc", listIndex, listLen, knobSync, flags,
     * width, height, backForce; the knob parameters of a mode (knobFlags, knobWidth, knobHeight,
     * knobBackgroundForce) are 0, no screen of the core sets them
     */
    public static DeviceFrame knob(int listIndex, int listLen, int knobSync) {
        ByteBuffer frame = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN);
        frame.putInt(listIndex);
        frame.putInt(listLen);
        frame.put((byte) knobSync);
        frame.put((byte) 0);
        frame.putShort((short) 0);
        frame.put((byte) 0);
        frame.put((byte) 0);
        return new DeviceFrame("knob", frame.array());
    }

    /** Perl: Squeezebox::reconnect — sendFrame('vers', \$::VERSION): the version of the server */
    public static DeviceFrame vers(String version) {
        return new DeviceFrame("vers", version.getBytes(StandardCharsets.US_ASCII));
    }

    /** Perl: Slimproto::_knob_handler — the knob event is taken */
    public static DeviceFrame knobAck() {
        return new DeviceFrame("knoa", new byte[0]);
    }

    /** Perl: Display::Graphics brightness — pack('n', $brightnessMap[$level]) */
    public static DeviceFrame brightness(int value) {
        return new DeviceFrame("grfb", new byte[]{(byte) (value >> 8), (byte) value});
    }

    // =================================================================================================================
    // Boom: the frames to its DAC (Perl: Boom::sendBDACFrame)
    // =================================================================================================================

    /** Perl: Boom::toneI2CAddress */
    private static final int TONE_I2C_ADDRESS = 55;
    private static final int STEREO_XL_I2C_ADDRESS = 41;

    /**
     * Perl: Boom::sendTone — bass and treble always together; the device counts from the top of the range, and a
     * value beyond 0–47 would make "loud scary noises" (Perl's comment).
     */
    public static DeviceFrame boomTone(int bass, int treble, DeviceProfile.Mixer mixer) {
        int b = Math.clamp((-bass - mixer.bass().min()) & 0xff, 0, 47);
        int t = Math.clamp((-treble - mixer.treble().min()) & 0xff, 0, 47);
        return i2c(new byte[]{TONE_I2C_ADDRESS, 0, 0, (byte) t, (byte) b});
    }

    /** Perl: Boom::stereoxl — the depth of levels 1–3 at −6, 0 and +6 dB, level 0 is off */
    public static DeviceFrame boomStereoXl(int level) {
        double depth = switch (level) {
            case 1 -> Math.pow(10, -6 / 20.0);
            case 2 -> 1;
            case 3 -> Math.pow(10, 6 / 20.0);
            default -> 0;
        };
        int depthInt = (int) (depth * 0x00800000 + 0.5);
        ByteBuffer data = ByteBuffer.allocate(17);
        data.put((byte) STEREO_XL_I2C_ADDRESS).putInt(depthInt).putInt(-depthInt).putInt(0).putInt(0);
        return i2c(data.array());
    }

    /**
     * Perl: Boom::reconnect — the tables from volume (16.16) to the bass extension of the woofer (index 0 extends
     * most, 9 least), the second for the subwoofer output; Perl's values, not the firmware's defaults.
     */
    public static List<DeviceFrame> boomWooferTables() {
        return List.of(
                table(6, 658, 980, 1729, 2816, 5120, 8960, 0x8fffffff, 0x8fffffff, 0x8fffffff),
                table(7, 0, 0, 0, 0, 0, 0, 0, 0x8fffffff, 0x8fffffff));
    }

    /**
     * Perl: Boom::setLineInLevel — sendBDACFrame DACLINEINGAIN (type 8, pack 'N'): the level on the line in's volume
     * curve, 0 is off
     */
    public static DeviceFrame boomLineInGain(int level) {
        int gain = level != 0 ? dBToFixed(VolumeCurve.BOOM_LINE_IN.decibels(level)) : 0;
        ByteBuffer buf = ByteBuffer.allocate(5);
        buf.put((byte) 8).putInt(gain);
        return new DeviceFrame("bdac", buf.array());
    }

    /** Perl: sendBDACFrame DACI2CGEN — type 4, the length, the bytes for the I2C bus */
    private static DeviceFrame i2c(byte[] data) {
        ByteBuffer buf = ByteBuffer.allocate(2 + data.length);
        buf.put((byte) 4).put((byte) data.length).put(data);
        return new DeviceFrame("bdac", buf.array());
    }

    /** Perl: sendBDACFrame DACWOOFERBQ (6) and DACWOOFERBQSUB (7) — the type, the count, the values */
    private static DeviceFrame table(int type, int... values) {
        ByteBuffer buf = ByteBuffer.allocate(2 + 4 * values.length);
        buf.put((byte) type).put((byte) values.length);
        for (int value : values) buf.putInt(value);
        return new DeviceFrame("bdac", buf.array());
    }
}
