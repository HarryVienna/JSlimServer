package net.haraldkreuzer.jslimserver.core.slimproto;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.DigitalOutput;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.FxLoopClock;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.FxLoopSource;

import java.util.Arrays;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The settings a player of the Squeezebox2 family keeps itself and exchanges with the server by setd/SETD (Perl:
 * $pref_settings in Squeezebox2.pm). The name is a text, the others a byte.
 */
enum FirmwareSetting {

    PLAYER_NAME(0, PlayerSettings::name, (s, v) -> s.withName((String) v)),
    DIGITAL_OUTPUT(1, s -> s.hardware().digitalOutput().ordinal(),
            (s, v) -> s.withHardware(s.hardware().withDigitalOutput(constant(DigitalOutput.class, v)))),
    WORD_CLOCK_OUTPUT(2, s -> flag(s.hardware().wordClockOutput()),
            (s, v) -> s.withHardware(s.hardware().withWordClockOutput((int) v != 0))),
    /** Transporter only */
    POWER_OFF_DAC(3, s -> flag(s.hardware().powerOffDac()),
            (s, v) -> s.withHardware(s.hardware().withPowerOffDac((int) v != 0))),
    /** Squeezebox2/3 only */
    DISABLE_DAC(4, s -> flag(s.hardware().disableDac()),
            (s, v) -> s.withHardware(s.hardware().withDisableDac((int) v != 0))),
    /** Transporter only */
    FX_LOOP_SOURCE(5, s -> s.hardware().fxLoopSource().ordinal(),
            (s, v) -> s.withHardware(s.hardware().withFxLoopSource(constant(FxLoopSource.class, v)))),
    /** Transporter only */
    FX_LOOP_CLOCK(6, s -> s.hardware().fxLoopClock().ordinal(),
            (s, v) -> s.withHardware(s.hardware().withFxLoopClock(constant(FxLoopClock.class, v))));

    /** Perl: firmwareid */
    final int id;
    private final Function<PlayerSettings, Object> value;
    private final BiFunction<PlayerSettings, Object, PlayerSettings> with;

    FirmwareSetting(int id, Function<PlayerSettings, Object> value,
                    BiFunction<PlayerSettings, Object, PlayerSettings> with) {
        this.id = id;
        this.value = value;
        this.with = with;
    }

    static Optional<FirmwareSetting> of(int id) {
        return Arrays.stream(values()).filter(s -> s.id == id).findFirst();
    }

    /** The value as the player keeps it: the name as text, the others as a number */
    Object value(PlayerSettings settings) {
        return value.apply(settings);
    }

    /** The settings with the player's value; IllegalArgumentException for a value the setting does not have */
    PlayerSettings with(PlayerSettings settings, Object value) {
        return with.apply(settings, value);
    }

    boolean isText() {
        return this == PLAYER_NAME;
    }

    private static int flag(boolean value) {
        return value ? 1 : 0;
    }

    private static <E extends Enum<E>> E constant(Class<E> type, Object code) {
        E[] constants = type.getEnumConstants();
        int index = (int) code;
        if (index < 0 || index >= constants.length) throw new IllegalArgumentException("unknown value: " + code);
        return constants[index];
    }
}
