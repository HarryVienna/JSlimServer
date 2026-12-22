package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Range;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.VolumeCurve;
import org.junit.jupiter.api.Test;

import static net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Feature.*;
import static org.assertj.core.api.Assertions.assertThat;

/** The has…/max…/model subs of the Perl player classes, resolved along their inheritance. */
class DeviceProfilesTest {

    private static final String RADIO = "Model=baby,ModelName=Squeezebox Radio,Firmware=8.0.1-r16907,Balance=1,"
            + "alc,aac,ogg,ops,wma,wmap,wmal,flc,pcm,mp3,MaxSampleRate=48000,HasPreAmp=1";
    private static final String TOUCH = "Model=fab4,ModelName=Squeezebox Touch,Firmware=8.0.1-r16907,"
            + "aac,ogg,flc,pcm,mp3,MaxSampleRate=96000,HasDigitalOut=1,HasPolarityInversion=1,CanHTTPS=1";

    @Test
    void radioFromItsCapabilities() {
        DeviceProfile p = DeviceProfiles.of(12, 0, PlayerId.of("00:04:20:2B:05:91"), RADIO);
        assertThat(p.model()).isEqualTo("baby");
        assertThat(p.modelName()).isEqualTo("Squeezebox Radio");
        assertThat(p.formats()).containsExactly("alc", "aac", "ogg", "ops", "wma", "wmap", "wmal", "flc", "pcm", "mp3");
        assertThat(p.maxSampleRate()).isEqualTo(48000);
        assertThat(p.features()).contains(VOLUME_CONTROL, PRE_AMP, BALANCE, MANAGES_TIME_ZONE, SERV, LOCAL_AUDIO_CONTROL)
                .doesNotContain(IR, DIGITAL_OUT, SCROLLING, HTTPS, COMPRESSION);
        assertThat(p.volumeCurve()).isEqualTo(VolumeCurve.BOOM);
    }

    @Test
    void touchFromItsCapabilities() {
        DeviceProfile p = DeviceProfiles.of(12, 0, PlayerId.of("00:04:20:23:1A:4B"), TOUCH);
        assertThat(p.maxSampleRate()).isEqualTo(96000);
        // Perl: hasPolarityInversion is an accessor of SqueezePlay (the port answered 0)
        assertThat(p.features()).contains(DIGITAL_OUT, POLARITY_INVERSION, HTTPS, BALANCE, LOCAL_AUDIO_CONTROL)
                .doesNotContain(PRE_AMP);
    }

    @Test
    void squeezePlayWithoutCapabilitiesKeepsItsDefaults() {
        DeviceProfile p = DeviceProfiles.of(12, 0, PlayerId.of("AA:BB:CC:DD:EE:FF"), "");
        assertThat(p.model()).isEqualTo("squeezeplay");
        assertThat(p.formats()).containsExactly("ogg", "flc", "aif", "pcm", "mp3");
        assertThat(p.features()).doesNotContain(BALANCE, MANAGES_TIME_ZONE, LOCAL_AUDIO_CONTROL);
    }

    @Test
    void softSqueezeIsATransporterWithoutItsHardware() {
        DeviceProfile p = DeviceProfiles.of(3, 7, PlayerId.of("8F:A6:61:1A:0E:39"), "");
        assertThat(p.model()).isEqualTo("softsqueeze");
        assertThat(p.formats()).containsExactly("flc", "aif", "pcm", "mp3");
        // Perl 96000; the SoftSqueeze takes FLAC, MP3 and Ogg as 44.1 kHz, anything above plays too slowly
        assertThat(p.maxSampleRate()).isEqualTo(44100);
        assertThat(p.maxSampleSize()).isEqualTo(16);
        assertThat(p.features()).contains(IR, EFFECTS_LOOP, FRONT_PANEL, ROLLOFF)
                .doesNotContain(DIGITAL_OUT, DIGITAL_IN, POWER_CONTROL, LINE_IN, SCROLLING, PRE_AMP);
        assertThat(DeviceProfiles.of(3, 2, PlayerId.of("8F:A6:61:1A:0E:39"), "").formats()).startsWith("ogg");
    }

    @Test
    void boom() {
        DeviceProfile p = DeviceProfiles.of(10, 60, PlayerId.of("00:04:20:12:34:56"), "");
        assertThat(p.modelName()).isEqualTo("Squeezebox Boom");
        assertThat(p.features()).contains(FRONT_PANEL, HEAD_SUB_OUT, RTC_ALARM, LINE_IN, COMPRESSION, SCROLLING, IR)
                .doesNotContain(BALANCE, DIGITAL_OUT, DISABLE_DAC);
        assertThat(p.mixer().bass()).isEqualTo(new Range(-23, 23));
        assertThat(p.mixer().xl()).isEqualTo(new Range(0, 3));
        assertThat(DeviceProfiles.of(10, 50, PlayerId.of("00:04:20:12:34:56"), "").features()).doesNotContain(SCROLLING);
    }

    @Test
    void squeezebox2DependsOnRevisionAndMac() {
        DeviceProfile old = DeviceProfiles.of(4, 79, PlayerId.of("00:04:20:05:00:01"), "");
        assertThat(old.modelName()).isEqualTo("Squeezebox2");
        assertThat(old.features()).doesNotContain(COMPRESSION, SCROLLING).contains(BALANCE, PRE_AMP, IR, DIGITAL_OUT);
        assertThat(old.mixer().treble()).isEqualTo(new Range(50, 50));

        DeviceProfile classic = DeviceProfiles.of(4, 137, PlayerId.of("00:04:20:0A:00:01"), "");
        assertThat(classic.modelName()).isEqualTo("Squeezebox Classic");
        assertThat(classic.exactModel()).isEqualTo("squeezebox3");
        assertThat(classic.model()).isEqualTo("squeezebox2");
        assertThat(old.exactModel()).isEqualTo("squeezebox2");
        assertThat(classic.features()).contains(COMPRESSION, SCROLLING);
    }

    @Test
    void transporterAndReceiver() {
        DeviceProfile t = DeviceProfiles.of(5, 90, PlayerId.of("00:04:20:10:00:01"), "");
        assertThat(t.maxSampleRate()).isEqualTo(96000);
        assertThat(t.features()).contains(DIGITAL_IN, AESBEU, POWER_CONTROL, ROLLOFF, SCROLLING, COMPRESSION)
                .doesNotContain(PRE_AMP, DISABLE_DAC);

        DeviceProfile r = DeviceProfiles.of(7, 50, PlayerId.of("00:04:20:10:00:02"), "");
        assertThat(r.modelName()).isEqualTo("Squeezebox Receiver");
        assertThat(r.features()).doesNotContain(IR, PRE_AMP).contains(DISABLE_DAC);
    }

    @Test
    void squeezebox1HasToneControlAndPitch() {
        DeviceProfile p = DeviceProfiles.of(2, 40, PlayerId.of("00:04:20:00:00:01"), "");
        assertThat(p.formats()).containsExactly("aif", "pcm", "mp3");
        assertThat(p.mixer().bass()).isEqualTo(new Range(0, 100));
        assertThat(p.mixer().pitch()).isEqualTo(new Range(80, 110));
        assertThat(p.modelName()).isEqualTo("Squeezebox");
    }

    @Test
    void unknownDevice() {
        assertThat(DeviceProfiles.of(99, 0, PlayerId.of("00:00:00:00:00:00"), "")).isNull();
    }

    private static DeviceProfile device(int deviceId, int revision) {
        return DeviceProfiles.of(deviceId, revision, PlayerId.of("00:04:20:00:00:01"), "Model=baby");
    }

    @Test
    void whatTheSqueezebox2AndItsDescendantsDo_alongPerlsClasses() {
        // Perl: isa Slim::Player::Squeezebox2 — SB2/3, Transporter, SoftSqueeze, Boom, Receiver, SqueezePlay
        for (int id : new int[]{4, 5, 3, 10, 7, 12}) {
            assertThat(device(id, 137).features()).as("device %d", id)
                    .contains(STOP_ON_PSEUDO_RECONNECT, AUDIO_OUTPUTS, UNLIMITED_BITRATE)
                    .doesNotContain(STATUS_BY_I2C, SQUEEZEBOX1_EVENTS);
        }
        // Squeezebox1 and SqueezeSlave are a Squeezebox, not a Squeezebox2
        for (int id : new int[]{2, 8}) {
            assertThat(device(id, 40).features()).as("device %d", id)
                    .doesNotContain(STOP_ON_PSEUDO_RECONNECT, AUDIO_OUTPUTS, UNLIMITED_BITRATE);
        }
        assertThat(device(2, 40).features()).contains(STATUS_BY_I2C, SQUEEZEBOX1_EVENTS).doesNotContain(
                READ_WRITE_POINTERS);
        assertThat(device(2, 10).features()).contains(READ_WRITE_POINTERS);
        assertThat(device(8, 0).features()).doesNotContain(STATUS_BY_I2C, SQUEEZEBOX1_EVENTS);
    }

    @Test
    void theClassSpecificsOfTheOthers() {
        assertThat(device(3, 2).features()).contains(SERVER_VERSION).doesNotContain(SIGNAL_STRENGTH);
        assertThat(device(5, 87).features()).contains(SIGNAL_STRENGTH).doesNotContain(SERVER_VERSION);
        assertThat(device(12, 0).features()).contains(SEQUENCE_NUMBERS);
        assertThat(device(10, 57).features()).contains(BOOM_DAC, WELCOME_LOGO);
        assertThat(device(4, 137).features()).doesNotContain(BOOM_DAC, WELCOME_LOGO, SEQUENCE_NUMBERS);
    }

    @Test
    void theHomeMenuByTheClass() {
        // Perl: homeheader, menuItem
        assertThat(device(4, 137).home()).isEqualTo(DeviceProfile.Home.SQUEEZEBOX);
        assertThat(device(10, 57).home()).isEqualTo(DeviceProfile.Home.BOOM);
        assertThat(device(5, 87).home()).isEqualTo(DeviceProfile.Home.TRANSPORTER);
        assertThat(device(3, 2).home()).isEqualTo(DeviceProfile.Home.SOFTSQUEEZE);
        assertThat(DeviceProfile.Home.SOFTSQUEEZE.menu()).contains("PLUGIN_DIGITAL_INPUT");
        assertThat(DeviceProfile.Home.BOOM.menu()).contains("PLUGIN_LINE_IN", "ALARM");
    }
}
