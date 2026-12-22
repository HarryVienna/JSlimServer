package net.haraldkreuzer.jslimserver.core.alarm;

import java.time.Instant;

/** Sets the alarm state of a player for the tests of other packages (AlarmClock sets it in the running server) */
public final class AlarmStates {

    private AlarmStates() {
    }

    public static void next(AlarmState state, String alarmId, Instant due) {
        state.next(alarmId, due);
    }

    public static void sounding(AlarmState state, String alarmId, boolean snoozing) {
        state.current(alarmId);
        state.snoozing(snoozing);
    }
}
