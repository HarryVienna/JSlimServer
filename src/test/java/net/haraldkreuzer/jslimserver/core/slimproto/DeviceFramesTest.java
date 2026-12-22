package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.playback.StreamFormat;
import net.haraldkreuzer.jslimserver.core.player.VolumeSequence;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.device.VolumeCurve;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The frames to the devices, byte for byte as the LMS 8.3.0 sends them. The expected bytes come from Perl's own
 * formulas (Squeezebox2::volume, getVolume, dBToFixed; Boom::sendTone, stereoxl, sendBDACFrame), run with perl.
 */
class DeviceFramesTest {

    private static final PlayerSettings.Audio AUDIO = PlayerSettings.defaults(DeviceProfile.CLIENT).audio();
    private static final DeviceProfile.Mixer BOOM = DeviceProfile.Mixer.CLIENT
            .withBass(new DeviceProfile.Range(-23, 23)).withTreble(new DeviceProfile.Range(-23, 23));

    private static String hex(DeviceFrame frame) {
        return HexFormat.of().formatHex(frame.payload());
    }

    private static String audg(int volume, PlayerSettings.Audio audio, VolumeSequence sequence) {
        DeviceFrame frame = DeviceFrames.audg(volume, VolumeCurve.SQUEEZEBOX2, audio, sequence);
        assertThat(frame.op()).isEqualTo("audg");
        return hex(frame);
    }

    @Test
    void theGainOfBothChannels() {
        assertThat(audg(50, AUDIO, VolumeSequence.NONE)).isEqualTo("0000002e0000002e01ff00000f0000000f00");
        // muted: silence
        assertThat(audg(-20, AUDIO, VolumeSequence.NONE)).isEqualTo("000000000000000001ff0000000000000000");
    }

    @Test
    void balanceDigitalVolumeControlAndPreamp() {
        PlayerSettings.Audio audio = AUDIO.withBalance(10).withDigitalVolumeControl(false).withPreampAttenuation(3.5);
        assertThat(audg(50, audio, VolumeSequence.NONE)).isEqualTo("0000001b0000002e00f80000090000000f00");
    }

    @Test
    void theSequenceNumberOfTheController() {
        assertThat(audg(73, AUDIO.withBalance(-7), new VolumeSequence(12, null, null)))
                .isEqualTo("000000500000003901ff00003700000027990000000c");
        assertThat(DeviceFrames.audg(50, VolumeCurve.SQUEEZEBOX2, AUDIO, new VolumeSequence(null, "abc", 7))
                .payload()).hasSize(28);
    }

    @Test
    void theGainOfTheBoomsLineIn_andTheInput() {
        // the LMS 8.3.0 at the HELO (level 50) and after playerpref lineInLevel 80 (recorded with a simulated Boom)
        assertThat(hex(DeviceFrames.boomLineInGain(50))).isEqualTo("0800002600");
        assertThat(hex(DeviceFrames.boomLineInGain(80))).isEqualTo("0800026f9a");
        assertThat(hex(DeviceFrames.boomLineInGain(0))).isEqualTo("0800000000");
        assertThat(DeviceFrames.audioInput(1).op()).isEqualTo("audp");
        assertThat(hex(DeviceFrames.audioInput(1))).isEqualTo("01");
    }

    @Test
    void theBoomsToneAlwaysBassAndTrebleTogether() {
        assertThat(hex(DeviceFrames.boomTone(0, 0, BOOM))).isEqualTo("04053700001717");
        assertThat(hex(DeviceFrames.boomTone(5, -7, BOOM))).isEqualTo("04053700001e12");
        assertThat(hex(DeviceFrames.boomTone(-23, 23, BOOM))).isEqualTo("0405370000002e");
        assertThat(DeviceFrames.boomTone(0, 0, BOOM).op()).isEqualTo("bdac");
    }

    @Test
    void theBoomsStereoXl() {
        assertThat(hex(DeviceFrames.boomStereoXl(0))).isEqualTo("04112900000000000000000000000000000000");
        assertThat(hex(DeviceFrames.boomStereoXl(1))).isEqualTo("041129004026e7ffbfd9190000000000000000");
        assertThat(hex(DeviceFrames.boomStereoXl(2))).isEqualTo("04112900800000ff8000000000000000000000");
        assertThat(hex(DeviceFrames.boomStereoXl(3))).isEqualTo("04112900ff64c1ff009b3f0000000000000000");
    }

    @Test
    void theSettingsThePlayerKeepsItself() {
        assertThat(hex(DeviceFrames.setd(FirmwareSetting.PLAYER_NAME, "Küche"))).isEqualTo("004bc3bc63686500");
        assertThat(hex(DeviceFrames.setd(FirmwareSetting.DIGITAL_OUTPUT, 1))).isEqualTo("0101");
        assertThat(hex(DeviceFrames.setdQuery(FirmwareSetting.DISABLE_DAC))).isEqualTo("04");
        assertThat(DeviceFrames.setdQuery(FirmwareSetting.DISABLE_DAC).op()).isEqualTo("setd");
    }

    @Test
    void transporterAndBoomHardware() {
        assertThat(hex(DeviceFrames.clockSource(PlayerSettings.ClockSource.values()[2]))).isEqualTo("02");
        assertThat(hex(DeviceFrames.effectsLoop(PlayerSettings.FxLoopSource.values()[1],
                PlayerSettings.FxLoopClock.ASYNCHRONOUS))).isEqualTo("0101");
        assertThat(hex(DeviceFrames.rolloff(true))).isEqualTo("01");
        assertThat(hex(DeviceFrames.analogOut(PlayerSettings.AnalogOut.ALWAYS_OFF))).isEqualTo("03");
        assertThat(List.of(DeviceFrames.clockSource(PlayerSettings.ClockSource.INTERNAL).op(),
                DeviceFrames.effectsLoop(PlayerSettings.FxLoopSource.DISABLED, PlayerSettings.FxLoopClock.SYNCHRONOUS).op(),
                DeviceFrames.rolloff(false).op(), DeviceFrames.analogOut(PlayerSettings.AnalogOut.HEADPHONES).op()))
                .containsExactly("audc", "audf", "audr", "audo");
    }

    @Test
    void theBoomsClock() {
        assertThat(DeviceFrames.rtcTime(false, LocalTime.of(19, 47, 5))).extracting(DeviceFramesTest::hex)
                .containsExactly("000e", "03194705");
        assertThat(hex(DeviceFrames.rtcTime(true, LocalTime.NOON).getFirst())).isEqualTo("000a");
    }

    @Test
    void theBrightnessByDisplay() {
        PlayerSettings.Display.Brightness boom = new PlayerSettings.Display.Brightness(6, 6, 6, 2, 10);
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.SQUEEZEBOX2, boom, 0)).hasValue(65535);
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.TRANSPORTER, boom, 4)).hasValue(4);
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.SQUEEZEBOX_G, boom, 3)).hasValue(16);
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.BOOM, boom, 5)).hasValue(5);
        // the light sensor: (21 - sensitivity) * 256 + least level
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.BOOM, boom, 6)).hasValue(11 * 256 + 2);
        // a level beyond the display is its brightest (the settings allow 7 for every display)
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.SQUEEZEBOX2, boom, 7)).hasValue(4);
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.TEXT, boom, 2)).isEmpty();
        assertThat(DeviceFrames.brightnessValue(DeviceProfile.Display.NONE, boom, 2)).isEmpty();

        assertThat(DeviceFrames.brightness(65535).op()).isEqualTo("grfb");
        assertThat(hex(DeviceFrames.brightness(65535))).isEqualTo("ffff");
        assertThat(hex(DeviceFrames.brightness(11 * 256 + 2))).isEqualTo("0b02");
    }

    @Test
    void theBoomsWooferTables() {
        assertThat(DeviceFrames.boomWooferTables()).extracting(DeviceFramesTest::hex).containsExactly(
                "060900000292000003d4000006c100000b0000001400000023008fffffff8fffffff8fffffff",
                "0709000000000000000000000000000000000000000000000000000000008fffffff8fffffff");
    }

    @Test
    void theKnobOfATransporter_aNewListAndTheAcknowledgement() {
        // Perl: Transporter::updateKnob — pack "NNCcncc", listIndex, listLen, knobSync, flags, width, height, backForce
        DeviceFrame knob = DeviceFrames.knob(3, 300, 7);
        assertThat(knob.op()).isEqualTo("knob");
        assertThat(hex(knob)).isEqualTo("00000003" + "0000012c" + "07" + "00" + "0000" + "00" + "00");
        // Perl: Slimproto::_knob_handler — sendFrame('knoa') without a body
        assertThat(DeviceFrames.knobAck().op()).isEqualTo("knoa");
        assertThat(DeviceFrames.knobAck().payload()).isEmpty();
    }

    @Test
    void theVersionOfTheServer() {
        assertThat(DeviceFrames.vers("8.3.0")).satisfies(frame -> {
            assertThat(frame.op()).isEqualTo("vers");
            assertThat(new String(frame.payload(), StandardCharsets.US_ASCII)).isEqualTo("8.3.0");
        });
    }

    @Test
    void streamStartAppliesBufferThresholdCombinedChannelsAndSmartTransition() {
        StreamFormat flac = new StreamFormat("flc", 44100, 16, 2, 10_000_000L, null);
        PlayerSettings.Audio audio = AUDIO
                .withTransition(PlayerSettings.Transition.CROSSFADE)
                .withOutputChannels(PlayerSettings.OutputChannels.COMBINED);

        DeviceFrames.StreamStart normal = DeviceFrames.streamStart(flac, audio, 128, false, false, false,
                PlayerId.of("00:04:20:05:00:01"), 9000, 0);
        assertThat(normal.bufferThreshold()).isEqualTo(128);
        assertThat(normal.frame().payload()[7] & 0xFF).isEqualTo(128);
        assertThat(normal.frame().payload()[10]).isEqualTo((byte) ('0' + PlayerSettings.Transition.CROSSFADE.ordinal()));
        assertThat(normal.frame().payload()[11] & 0xFF).isEqualTo(0x0c);

        DeviceFrames.StreamStart suppressed = DeviceFrames.streamStart(flac, audio, 128, false, false, true,
                PlayerId.of("00:04:20:05:00:01"), 9000, 0);
        assertThat(suppressed.frame().payload()[10]).isEqualTo((byte) '0');
    }
}
