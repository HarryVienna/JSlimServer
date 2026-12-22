package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

/**
 * The alarm of one running player (Perl: $client->alarmData — currentAlarm, nextAlarm, lastAlarmTime, and the
 * _originalPower/_originalVolume/_originalShuffleMode and timers of the sounding alarm), and the queue kept during the
 * preview of an alarm sound. Kept by the player, changed only by the {@link AlarmClock} and the
 * {@link AlarmSoundPreview} in the player's mailbox; what the queries read is volatile. What is stored is in
 * {@link AlarmSettings}.
 */
public final class AlarmState implements AutoCloseable {

    private static final Player.Key<AlarmState> KEY = Player.Key.perPlayer("alarm", player -> new AlarmState());

    /** The alarm of the running player: which sounds, which is next */
    public static AlarmState of(Player player) {
        return player.get(KEY);
    }

    /** The alarm that sounds now, null if none (Perl: currentAlarm) */
    private volatile String current;
    private volatile boolean snoozing;
    /** The alarm planned next and when (Perl: nextAlarm, its _nextDue) */
    private volatile String next;
    private volatile Instant nextDue;

    /** Perl: lastAlarmTime — the time of the alarm that sounded last, so that it does not sound again at once */
    Instant lastAlarmTime;
    /** Suppresses reentrant rescheduling while {@link AlarmClock#sound} disables a non-repeating alarm */
    boolean sounding;
    /** The volume the alarm set (to restore the old one only if the user did not change it) */
    int alarmVolume;
    /** How the player was before the alarm, restored at its end */
    Before before;
    /**
     * The restore a second after the end of the alarm, null once it ran. An alarm that sounds before it runs takes
     * over {@link #before}: the player is still as the ended alarm left it.
     */
    ScheduledFuture<?> restoreTimer;

    ScheduledFuture<?> soundTimer;
    ScheduledFuture<?> timeoutTimer;
    ScheduledFuture<?> checkPlayingTimer;
    ScheduledFuture<?> snoozeTimer;
    ScheduledFuture<?> rtcTimer;
    ScheduledFuture<?> clockTimer;
    /** Perl: $lastSeenTime, $lastSeenDST of _checkTime */
    Instant lastSeen;
    boolean lastSeenDst;

    /** The queue before the preview of an alarm sound, null if none plays ({@link AlarmSoundPreview}) */
    Playback.Snapshot beforePreview;

    /** The id of the alarm that sounds now (Perl: getCurrentAlarm) */
    public Optional<String> current() {
        return Optional.ofNullable(current);
    }

    void current(String alarmId) {
        current = alarmId;
    }

    /** Perl: snoozeActive of the current alarm */
    public boolean snoozing() {
        return snoozing;
    }

    void snoozing(boolean snoozing) {
        this.snoozing = snoozing;
    }

    /** The id of the alarm that sounds next (Perl: getNextAlarm) */
    public Optional<String> next() {
        return Optional.ofNullable(next);
    }

    /** When the next alarm sounds (Perl: nextDue of the next alarm) */
    public Optional<Instant> nextDue() {
        return Optional.ofNullable(nextDue);
    }

    void next(String alarmId, Instant due) {
        next = alarmId;
        nextDue = due;
    }

    /** Perl: _originalPower, _originalVolume, _originalShuffleMode */
    record Before(boolean power, int volume, int shuffle) {
    }

    static void cancel(ScheduledFuture<?> timer) {
        if (timer != null) timer.cancel(false);
    }

    @Override
    public void close() {
        cancel(restoreTimer);
        cancel(soundTimer);
        cancel(timeoutTimer);
        cancel(checkPlayingTimer);
        cancel(snoozeTimer);
        cancel(rtcTimer);
        cancel(clockTimer);
        restoreTimer = soundTimer = timeoutTimer = checkPlayingTimer = snoozeTimer = rtcTimer = clockTimer = null;
        current = null;
        next = null;
        nextDue = null;
    }
}
