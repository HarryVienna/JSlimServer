package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Feature;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Mixer;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Range;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.VolumeCurve;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;

import static net.haraldkreuzer.jslimserver.core.device.DeviceProfile.Feature.*;

/**
 * The profile of a player from its HELO (Perl: the subs of Slim::Player::Player, Squeezebox, Squeezebox1,
 * Squeezebox2, Boom, Transporter, Receiver, SoftSqueeze, SqueezeSlave and SqueezePlay, following their inheritance:
 * Squeezebox → Squeezebox1 | Squeezebox2 | SqueezeSlave; Squeezebox2 → Boom | Transporter | Receiver | SqueezePlay;
 * Transporter → SoftSqueeze).
 */
public final class DeviceProfiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(DeviceProfiles.class);

    /** Perl: SqueezePlay::updateCapabilities — "if ($cap =~ /^[a-z][a-z0-9]{1,4}$/)" is a codec name */
    private static final Pattern FORMAT = Pattern.compile("^[a-z][a-z0-9]{1,4}$");

    /** Perl: Squeezebox2::model($wantRealName) — 00:04:20 MACs above 06:00:00 are a Squeezebox 3 */
    private static final Pattern SQUEEZEBOX3_MAC = Pattern.compile("^00:04:20:(\\w\\w):(\\w\\w):(\\w\\w)");

    private DeviceProfiles() {
    }

    public static DeviceProfile of(ClientFrame.Helo helo) {
        return of(helo.deviceId(), helo.revision(), helo.id(), helo.capabilities(), helo.bitmapped());
    }

    /**
     * Perl: $client->revision — the revision of the HELO; a SqueezePlay tells its firmware in the capabilities
     * (Firmware=9.0.1-r17084, Perl: SqueezePlay::revision returns $client->firmware)
     */
    public static String revision(ClientFrame.Helo helo) {
        for (String capability : helo.capabilities().split(",")) {
            if (capability.startsWith("Firmware=")) return capability.substring("Firmware=".length());
        }
        return String.valueOf(helo.revision());
    }

    /** Device ids of the HELO (Perl: Slimproto.pm %deviceids); null for an unknown id */
    public static DeviceProfile of(int deviceId, int revision, PlayerId id, String capabilities) {
        return of(deviceId, revision, id, capabilities, false);
    }

    /** With the display: an SB1 has a graphic one if its HELO says bitmapped */
    public static DeviceProfile of(int deviceId, int revision, PlayerId id, String capabilities, boolean bitmapped) {
        DeviceProfile profile = device(deviceId, revision, id, capabilities);
        return profile != null ? profile.withDisplay(display(deviceId, bitmapped)) : null;
    }

    /**
     * Perl: the display class Slimproto gives the client (in the port PlayerType.getDisplayClass): the SoftSqueeze of
     * deviceid 3 a Squeezebox2 one, SoftSqueeze3 a Transporter one; SqueezePlay and the Receiver none
     */
    private static DeviceProfile.Display display(int deviceId, boolean bitmapped) {
        return switch (deviceId) {
            case 2 -> bitmapped ? DeviceProfile.Display.SQUEEZEBOX_G : DeviceProfile.Display.TEXT;
            case 3, 4 -> DeviceProfile.Display.SQUEEZEBOX2;
            case 5, 6 -> DeviceProfile.Display.TRANSPORTER;
            case 8 -> DeviceProfile.Display.TEXT;
            case 10, 11 -> DeviceProfile.Display.BOOM;
            default -> DeviceProfile.Display.NONE;
        };
    }

    private static DeviceProfile device(int deviceId, int revision, PlayerId id, String capabilities) {
        return switch (deviceId) {
            case 2 -> squeezebox1(revision);
            case 3, 6, 11 -> softSqueeze(revision);   // SoftSqueeze, SoftSqueeze3, SoftBoom
            case 4 -> squeezebox2(revision, id);
            case 5 -> transporter(revision);
            case 7 -> receiver(revision);
            case 8 -> squeezeSlave();
            case 9, 12 -> squeezePlay(capabilities);  // Controller, SqueezePlay
            case 10 -> boom(revision);
            default -> null;
        };
    }

    /** Perl: Player.pm — volume control, mixer 0…100 for volume, bass and treble */
    private static Builder player() {
        Builder b = new Builder();
        b.features.add(VOLUME_CONTROL);
        b.mixer = Mixer.CLIENT.withBass(new Range(0, 100)).withTreble(new Range(0, 100));
        return b;
    }

    /** Perl: Squeezebox.pm — IR, digital out, the signal strength of the STAT, modelName "Squeezebox" */
    private static Builder squeezebox() {
        Builder b = player();
        b.model = "squeezebox";
        b.modelName = "Squeezebox";
        b.features.addAll(List.of(IR, DIGITAL_OUT, SIGNAL_STRENGTH, FIRMWARE_UPGRADE, HOLD_BRIGHTNESS_TO_UPGRADE));
        return b;
    }

    /** Perl: Squeezebox1.pm — its own status request and STAT events; before revision 20 the buffer's pointers */
    private static DeviceProfile squeezebox1(int revision) {
        Builder b = squeezebox();
        b.formats = List.of("aif", "pcm", "mp3");
        b.features.addAll(List.of(STATUS_BY_I2C, SQUEEZEBOX1_EVENTS));
        if (revision > 0 && revision < 20) b.features.add(READ_WRITE_POINTERS);
        b.mixer = b.mixer.withPitch(new Range(80, 110));
        return b.build();
    }

    private static DeviceProfile squeezeSlave() {
        Builder b = squeezebox();
        b.model = "squeezeslave";
        b.modelName = "Squeezeslave";
        b.formats = List.of("ogg", "flc", "pcm", "mp3");
        b.features.add(PRE_AMP);
        b.features.removeAll(List.of(DIGITAL_OUT, FIRMWARE_UPGRADE));
        b.mixer = b.mixer.withBass(new Range(50, 50)).withTreble(new Range(50, 50));
        return b.build();
    }

    /** Perl: Squeezebox2.pm */
    private static Builder squeezebox2Base(int revision) {
        Builder b = squeezebox();
        b.model = "squeezebox2";
        b.modelName = "Squeezebox2";
        b.formats = List.of("wma", "ogg", "flc", "aif", "pcm", "mp3");
        b.features.addAll(List.of(PRE_AMP, DISABLE_DAC, SERV, OUTPUT_CHANNELS, BALANCE, PLAYER_SETTINGS, TRANSITIONS,
                REPLAY_GAIN, STOP_ON_PSEUDO_RECONNECT, AUDIO_OUTPUTS, UNLIMITED_BITRATE));
        if (revision >= 80) b.features.add(COMPRESSION);
        if (revision >= 135) b.features.add(SCROLLING);
        b.mixer = b.mixer.withBass(new Range(50, 50)).withTreble(new Range(50, 50));
        return b;
    }

    private static DeviceProfile squeezebox2(int revision, PlayerId id) {
        Builder b = squeezebox2Base(revision);
        var m = SQUEEZEBOX3_MAC.matcher(id.value());
        if (m.find() && (m.group(1) + m.group(2) + m.group(3)).compareTo("060000") > 0) {
            b.exactModel = "squeezebox3";
            b.modelName = "Squeezebox Classic";
        }
        return b.build();
    }

    private static DeviceProfile boom(int revision) {
        Builder b = squeezebox2Base(revision);
        b.model = "boom";
        b.modelName = "Squeezebox Boom";
        b.features.removeAll(List.of(DISABLE_DAC, DIGITAL_OUT, BALANCE, SCROLLING, HOLD_BRIGHTNESS_TO_UPGRADE));
        b.features.addAll(List.of(FRONT_PANEL, HEAD_SUB_OUT, RTC_ALARM, LINE_IN, COMPRESSION, AMBIENT_LIGHT, BOOM_DAC,
                WELCOME_LOGO));
        b.home = DeviceProfile.Home.BOOM;
        if (revision >= 55) b.features.add(SCROLLING);
        b.mixer = b.mixer.withBass(new Range(-23, 23)).withTreble(new Range(-23, 23)).withXl(new Range(0, 3));
        b.volumeCurve = VolumeCurve.BOOM;
        return b.build();
    }

    /** Perl: Transporter.pm */
    private static Builder transporterBase(int revision) {
        Builder b = squeezebox2Base(revision);
        b.model = "transporter";
        b.modelName = "Transporter";
        b.maxSampleRate = 96000;
        b.features.removeAll(List.of(DISABLE_DAC, PRE_AMP, COMPRESSION, SCROLLING));
        b.features.addAll(List.of(DIGITAL_IN, EXTERNAL_CLOCK, EFFECTS_LOOP, AESBEU, POWER_CONTROL, POLARITY_INVERSION,
                FRONT_PANEL, ROLLOFF, KNOB));
        b.home = DeviceProfile.Home.TRANSPORTER;
        if (revision >= 30) b.features.add(COMPRESSION);
        if (revision >= 85) b.features.add(SCROLLING);
        return b;
    }

    private static DeviceProfile transporter(int revision) {
        return transporterBase(revision).build();
    }

    /** Perl: SoftSqueeze.pm — a Transporter without its hardware; revision 2 decodes Ogg Vorbis as well */
    private static DeviceProfile softSqueeze(int revision) {
        Builder b = transporterBase(revision);
        b.model = "softsqueeze";
        b.modelName = "SoftSqueeze";
        b.formats = revision == 2 ? List.of("ogg", "flc", "aif", "pcm", "mp3") : List.of("flc", "aif", "pcm", "mp3");
        b.features.removeAll(List.of(DIGITAL_OUT, DIGITAL_IN, EXTERNAL_CLOCK, AESBEU, POWER_CONTROL,
                POLARITY_INVERSION, RTC_ALARM, LINE_IN, SCROLLING, SIGNAL_STRENGTH, FIRMWARE_UPGRADE));
        b.features.add(SERVER_VERSION);
        b.home = DeviceProfile.Home.SOFTSQUEEZE;
        // Not Perl (the LMS sends the Transporter's 96 kHz and any depth): the Java sound output of the SoftSqueeze
        // plays no 24 bit, and it takes FLAC, MP3 and Ogg as 44.1 kHz whatever the stream says (softsqueeze3
        // audio/Player.java initStream) — 48 or 96 kHz play too slowly; only PCM has
        // its rate in strm
        b.maxSampleSize = 16;
        b.maxSampleRate = 44100;
        return b.build();
    }

    private static DeviceProfile receiver(int revision) {
        Builder b = squeezebox2Base(revision);
        b.model = "receiver";
        b.modelName = "Squeezebox Receiver";
        b.features.removeAll(List.of(IR, PRE_AMP));
        return b.build();
    }

    /**
     * Perl: SqueezePlay.pm — model, name, formats and features from the capabilities of the HELO, e.g.
     * "Model=baby,ModelName=Squeezebox Radio,Firmware=9.0.1-r17084,ogg,flc,pcm,mp3,MaxSampleRate=48000". Perl's
     * revision is the firmware string, so the revision checks of Squeezebox2 (scrolling ≥ 135, compression ≥ 80)
     * never pass.
     */
    private static DeviceProfile squeezePlay(String capabilities) {
        Builder b = squeezebox2Base(0);
        b.model = "squeezeplay";
        b.modelName = "SqueezePlay";
        b.formats = List.of("ogg", "flc", "aif", "pcm", "mp3");
        b.features.removeAll(List.of(IR, DIGITAL_OUT, PRE_AMP, DISABLE_DAC, BALANCE, FIRMWARE_UPGRADE));
        b.features.addAll(List.of(ALARM_FALLBACK, SEQUENCE_NUMBERS));
        b.volumeCurve = VolumeCurve.BOOM;
        boolean balance = false;

        if (capabilities != null && !capabilities.isEmpty()) {
            // Perl: if we have capabilities then all CODECs must be declared that way
            List<String> formats = new ArrayList<>();
            for (String cap : capabilities.split(",")) {
                if (FORMAT.matcher(cap).matches()) {
                    formats.add(cap);
                    continue;
                }
                String value = "1";
                int eq = cap.indexOf('=');
                if (eq >= 0) {
                    value = cap.substring(eq + 1);
                    cap = cap.substring(0, eq);
                }
                switch (cap) {
                    case "Model", "model" -> b.model = value;
                    case "ModelName", "modelName" -> b.modelName = value;
                    case "MaxSampleRate" -> b.maxSampleRate = parse(value, 48000);
                    case "HasDigitalOut" -> b.set(DIGITAL_OUT, value);
                    case "HasPreAmp" -> b.set(PRE_AMP, value);
                    case "HasDisableDac" -> b.set(DISABLE_DAC, value);
                    case "HasPolarityInversion" -> b.set(POLARITY_INVERSION, value);
                    case "CanHTTPS" -> b.set(HTTPS, value);
                    case "Balance" -> balance = enabled(value);
                    default -> { }   // the rest is the player's state, not its profile (SqueezePlay.updateCapabilities)
                }
            }
            b.formats = formats;
        }

        // Perl: hasBalance { $client->balance || $client->model =~ /controller|fab4|baby/ }
        if (balance || b.model.matches(".*(controller|fab4|baby).*")) b.features.add(BALANCE);
        // Perl: playerManagesTZ { $_[0]->model =~ /^(?:controller|fab4|baby)$/ }
        if (b.model.matches("controller|fab4|baby")) b.features.add(MANAGES_TIME_ZONE);
        // Perl: SqueezePlay::fade_volume { $client->model !~ /baby|fab4/ } — the others fade on the server
        if (b.model.matches(".*(baby|fab4).*")) b.features.add(LOCAL_AUDIO_CONTROL);
        return b.build();
    }

    private static int parse(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            LOGGER.warn("Invalid capability value {}, using {}", value, fallback);
            return fallback;
        }
    }

    private static boolean enabled(String value) {
        return value != null && !value.isEmpty() && !value.equals("0");
    }

    private static final class Builder {
        String model = "unknown";
        /** Perl: model(1); the model unless set */
        String exactModel;
        String modelName;
        List<String> formats = List.of("mp3");
        int maxSampleRate = 48000;
        int maxSampleSize = 24;
        final EnumSet<Feature> features = EnumSet.noneOf(Feature.class);
        Mixer mixer = Mixer.CLIENT;
        VolumeCurve volumeCurve = VolumeCurve.SQUEEZEBOX2;
        DeviceProfile.Home home = DeviceProfile.Home.SQUEEZEBOX;

        void set(Feature feature, String value) {
            if (enabled(value)) features.add(feature); else features.remove(feature);
        }

        DeviceProfile build() {
            return new DeviceProfile(model, exactModel != null ? exactModel : model, modelName, formats, maxSampleRate,
                    maxSampleSize, features, mixer, volumeCurve, DeviceProfile.Display.NONE, home);
        }
    }
}
