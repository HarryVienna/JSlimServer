package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.CommandListener;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The alarm clock (Perl: Slim::Utils::Alarm): plans the next alarm of each player, sounds
 * it, snoozes and stops it, ends it when the user pauses, stops or switches the player, and sets the alarm clock of a
 * Boom. Works on the stored {@link AlarmSettings} and the {@link AlarmState} of the player, always in the player's
 * mailbox; what it does to the player goes through {@link PlayerControl} as {@link PlayerCommand.Internal} with the
 * source {@link PlayerCommand.Source#ALARM}, and it hears of the user's commands as a {@link CommandListener}.
 */
@Component
public class AlarmClock implements CommandListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(AlarmClock.class);

    /** Perl: setTimer($self, time + 90, \&_checkPlaying) after sounding, 20 after a snooze */
    private static final Duration CHECK_PLAYING = Duration.ofSeconds(90);
    private static final Duration CHECK_PLAYING_AFTER_SNOOZE = Duration.ofSeconds(20);
    /** Perl: $FADE_SECONDS — how long the volume of a sounding alarm fades in */
    static final double FADE_SECONDS = 20;
    /** Perl: the restore of volume, shuffle and power a second after the stop ("to allow any volume fades") */
    private static final Duration RESTORE_DELAY = Duration.ofSeconds(1);
    private static final Duration RTC_REFRESH = Duration.ofDays(1);
    private static final Duration CLOCK_CHECK = Duration.ofMinutes(1);

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final PlayerSettingsService settings;
    private final PlayerControl control;
    private final UrlItems urlItems;
    private final BackupAlarm backupAlarm;
    private final ApplicationEventPublisher events;

    public AlarmClock(Players players, PlayerMailboxes mailboxes, PlayerSettingsService settings, PlayerControl control,
                      UrlItems urlItems, BackupAlarm backupAlarm, ApplicationEventPublisher events) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.settings = settings;
        this.control = control;
        this.urlItems = urlItems;
        this.backupAlarm = backupAlarm;
        this.events = events;
    }

    // =================================================================================================================
    // Planning
    // =================================================================================================================

    /** Perl: loadAlarms at the client's init — plan the alarms of a player at its HELO, once its settings are open */
    public void connected(PlayerId id) {
        inMailbox(id, this::schedule);
    }

    /** Perl: the onchange of alarms, alarmsEnabled, alarmDefaultVolume — plan anew (and the Boom's alarm clock) */
    @EventListener
    public void onSettings(SettingsChanged.PerPlayer<?> change) {
        if (change.area().equals(AlarmSettings.AREA)) {
            inMailbox(change.playerId(), player -> {
                if (!AlarmState.of(player).sounding) schedule(player);
            });
        }
    }

    /** Perl: forgetClient → Alarm->forgetClient — client forget, or a player gone too long */
    @EventListener
    public void onForgotten(PlayerEvent.Forgotten forgotten) {
        forget(forgotten.playerId());
    }

    /** Perl: forgetClient — the player's alarms are no longer planned */
    public void forget(PlayerId id) {
        players.of(id).ifPresent(player -> mailboxes.of(id).run(() -> {
            AlarmState state = AlarmState.of(player);
            unschedule(state);
            AlarmState.cancel(state.rtcTimer);
            state.rtcTimer = null;
        }));
    }

    private void inMailbox(PlayerId id, Consumer<Player> task) {
        players.of(id).ifPresent(player -> mailboxes.of(id).run(() -> task.accept(player)));
    }

    /**
     * Perl: scheduleNext — a timer for the next alarm of the player at its time; an alarm due this minute or before
     * is left to the player's own fallback. Also the Boom's alarm clock, and the watch on the system time.
     */
    void schedule(Player player) {
        AlarmState state = AlarmState.of(player);
        unschedule(state);

        AlarmSettings alarms = alarmSettings(player);
        if (alarms.enabled()) {
            // the current time rounded down to the nearest minute
            ZonedDateTime base = ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES);
            AlarmSettings.Alarm next = null;
            Instant nextDue = null;
            for (AlarmSettings.Alarm alarm : alarms.alarms()) {
                Optional<Instant> due = nextTime(alarm, base, state.lastAlarmTime);
                if (due.isPresent() && (nextDue == null || due.get().isBefore(nextDue))) {
                    next = alarm;
                    nextDue = due.get();
                }
            }
            if (next == null) {
                LOGGER.debug("{}: no future alarms found", player.id());
            } else if (!nextDue.isAfter(base.toInstant())) {
                // expectation here is that a client-side fallback will handle this failure
                LOGGER.debug("{}: alarm time is now or in the past; let the player handle this failure", player.id());
            } else {
                LOGGER.info("{}: next alarm {} at {}", player.id(), next.id(), nextDue);
                String alarmId = next.id();
                Instant due = nextDue;
                state.soundTimer = mailboxes.of(player.id()).schedule(() -> sound(player, alarmId, due),
                        Duration.between(Instant.now(), due));
                state.next(alarmId, due);
                watchTheClock(player);
            }
        } else {
            LOGGER.debug("{}: alarms are disabled", player.id());
        }

        setRtcAlarm(player);
        // Bug 15755: make sure CLI-based notifications get triggered
        events.publishEvent(new PlayerEvent.AlarmsScheduled(player.id()));
    }

    private static void unschedule(AlarmState state) {
        AlarmState.cancel(state.soundTimer);
        AlarmState.cancel(state.clockTimer);
        state.soundTimer = null;
        state.clockTimer = null;
        state.next(null, null);
    }

    /**
     * Perl: findNextTime($baseTime) — when the alarm sounds next after the base time (rounded down to the minute):
     * a daily alarm on the first of its days at or after the base time, not the time that sounded last; an alarm for
     * one date at that date.
     * <p>
     * Unlike Perl: Perl adds days as 86400 seconds (an hour off on the day of a DST change, put right by _checkTime) and
     * looks at today and the six days after it — a weekly alarm whose time has passed today is found only on the next
     * planning. Here the days are calendar days and the same day of the next week counts too.
     */
    static Optional<Instant> nextTime(AlarmSettings.Alarm alarm, ZonedDateTime base, Instant lastAlarmTime) {
        if (!alarm.enabled()) return Optional.empty();
        ZoneId zone = base.getZone();
        if (alarm.date().isPresent()) return Optional.of(alarm.date().get().atTime(alarm.time()).atZone(zone).toInstant());

        for (int i = 0; i <= 7; i++) {
            LocalDate day = base.toLocalDate().plusDays(i);
            if (!alarm.days().contains(day.getDayOfWeek())) continue;
            if (i == 0 && base.toLocalTime().isAfter(alarm.time())) continue;
            Instant due = day.atTime(alarm.time()).atZone(zone).toInstant();
            if (!due.equals(lastAlarmTime)) return Optional.of(due);
            LOGGER.debug("Skipping the alarm that sounded last: {}", due);
        }
        return Optional.empty();
    }

    /**
     * Perl: _checkTime — while an alarm is planned, look every minute whether the system time jumped (more than
     * 10 s late, or back) or the DST changed, and plan anew then
     */
    private void watchTheClock(Player player) {
        AlarmState state = AlarmState.of(player);
        state.lastSeen = Instant.now();
        state.lastSeenDst = isDst(state.lastSeen);
        state.clockTimer = mailboxes.of(player.id()).schedule(() -> checkTheClock(player), CLOCK_CHECK);
    }

    private void checkTheClock(Player player) {
        AlarmState state = AlarmState.of(player);
        Instant now = Instant.now();
        long delta = Duration.between(state.lastSeen, now).toSeconds();
        if (delta < 60 || delta > 70 || isDst(now) != state.lastSeenDst) {
            LOGGER.info("{}: system time has changed (delta {} s) — rescheduling the alarms", player.id(), delta);
            schedule(player);
        } else {
            watchTheClock(player);
        }
    }

    private static boolean isDst(Instant time) {
        return ZoneId.systemDefault().getRules().isDaylightSavings(time);
    }

    /**
     * Perl: setRTCAlarm — a Boom gets the alarm due in the next 24 hours into its own alarm clock (it sounds when the
     * server is gone), else the clock is cleared; again in 24 hours
     */
    private void setRtcAlarm(Player player) {
        if (!player.profile().has(DeviceProfile.Feature.RTC_ALARM)) return;
        AlarmState state = AlarmState.of(player);
        AlarmState.cancel(state.rtcTimer);

        Optional<AlarmSettings.Alarm> next = state.next().flatMap(id -> alarm(player, id));
        Duration toAlarm = state.nextDue().map(due -> Duration.between(Instant.now(), due)).orElse(null);
        if (next.isPresent() && !toAlarm.isZero() && toAlarm.compareTo(Duration.ofDays(1)) < 0) {
            // alarm times are "floating", so no need to adjust for local time
            LOGGER.debug("{}: setting the RTC alarm to {}", player.id(), next.get().time());
            DeviceFrames.rtcAlarm(next.get().time(), volume(player, next.get())).forEach(player::send);
        } else {
            LOGGER.debug("{}: clearing the RTC alarm", player.id());
            player.send(DeviceFrames.rtcAlarmClear());
        }
        state.rtcTimer = mailboxes.of(player.id()).schedule(() -> setRtcAlarm(player), RTC_REFRESH);
    }

    // =================================================================================================================
    // Sounding, snoozing, stopping
    // =================================================================================================================

    /**
     * Perl: sound($alarmTime) — stop what plays, switch on, set the alarm's volume and shuffle, play its playlist (or
     * the current one), check after a while that it plays, and end it after the timeout. An alarm that does not repeat
     * is switched off; it fades in if the player's alarms fade in. An alarm with its own sound ends a Random Mix
     * first ("we need to disable randomplay or we can't change shuffle mode").
     */
    void sound(Player player, String alarmId, Instant due) {
        AlarmState state = AlarmState.of(player);
        state.soundTimer = null;
        AlarmSettings.Alarm alarm = alarm(player, alarmId).orElse(null);
        if (alarm == null) {
            schedule(player);
            return;
        }
        LOGGER.info("{}: alarm {} triggered", player.id(), alarmId);

        // Don't sound alarms that are very early or late (a server that slept, a changed time); early alarms are
        // rescheduled below
        long delta = Duration.between(due, Instant.now()).toSeconds();
        boolean sound = delta >= -10 && delta <= 60;
        if (!sound) LOGGER.info("{}: alarm is {} seconds early/late - ignoring", player.id(), delta);

        if (!alarm.repeat()) {
            LOGGER.debug("Alarm does not repeat so disabling for next time");
            // Perl: save(0) — do not reschedule via SettingsChanged before lastAlarmTime is set below
            state.sounding = true;
            try {
                updateAlarm(player, alarm.withEnabled(false));
            } finally {
                state.sounding = false;
            }
        }

        if (sound) {
            // An alarm that sounds while another sounds, or before the other's restore ran, finds the player as that
            // alarm left it: it keeps what was before the first alarm, and the old restore does not run. (Perl lets
            // it run a second later, with the values of the old alarm: the player goes off in the new alarm.)
            boolean takeOver = state.current().isPresent() || state.restoreTimer != null;
            state.current().ifPresent(other -> end(player, End.REPLACED));
            AlarmState.cancel(state.restoreTimer);
            state.restoreTimer = null;
            state.lastAlarmTime = due;
            state.current(alarmId);

            Playback playback = player.playback().orElseThrow();
            PlayerSettings before = playerSettings(player);
            // Bug 12760, 9569 - grab the power before the alarm to return to it later
            if (!takeOver) {
                state.before = new AlarmState.Before(before.power().on(), before.audio().volume(), playback.shuffle());
            }
            run(player, new PlayerCommand.Stop());
            run(player, new PlayerCommand.SetPower(true, false));
            // after the power on, so that the screens push the alarm screensaver on the switched on player
            events.publishEvent(new PlayerEvent.AlarmSounded(player.id(), alarmId));

            // If player has headphones connected, play alarm sound through main speakers as well
            if (player.profile().has(DeviceProfile.Feature.HEAD_SUB_OUT) && player.lineOutConnected()
                    && before.hardware().analogOut().equals(Optional.of(PlayerSettings.AnalogOut.HEADPHONES))) {
                LOGGER.debug("{}: setting analog out mode to always on", player.id());
                player.send(DeviceFrames.analogOut(PlayerSettings.AnalogOut.ALWAYS_ON));
            }

            state.alarmVolume = volume(player, alarm);
            if (before.audio().volume() != state.alarmVolume) {
                run(player, new PlayerCommand.SetVolume(state.alarmVolume, false));
            }

            alarm.shuffle().ifPresent(shuffle -> run(player, new PlayerCommand.SetShuffle(shuffle.ordinal())));

            // play the alarm playlist, falling back to the current playlist
            if (alarm.playlist().isPresent()) {
                List<QueueItem> items = urlItems.of(alarm.playlist().get(), alarm.title().orElse(null),
                        alarm.image().orElse(null));
                if (!items.isEmpty()) {
                    run(player, new PlayerCommand.Load(items, 0, null, false, PlayerCommand.Origin.ITEM,
                            fadeInSeconds(player)));
                } else {
                    playFallback(player);
                }
            } else if (playback.count() > 0) {
                run(player, new PlayerCommand.Play(fadeInSeconds(player)));
            } else {
                LOGGER.debug("{}: current playlist is empty", player.id());
                playFallback(player);
            }

            // a SqueezePlay sounds its own fallback, the others are checked
            if (!player.profile().has(DeviceProfile.Feature.ALARM_FALLBACK)) {
                state.checkPlayingTimer = mailboxes.of(player.id()).schedule(() -> checkPlaying(player, alarmId),
                        CHECK_PLAYING);
            }
            alarmSettings(player).timeout().ifPresent(timeout ->
                    state.timeoutTimer = mailboxes.of(player.id()).schedule(() -> timeout(player), timeout));
        }
        schedule(player);
    }

    /**
     * Perl: snooze — the sounding alarm pauses (a stream stops, to stay in real time) and sounds again after the snooze
     * time; its timeout moves on by the snooze time
     */
    public void snooze(PlayerId id) {
        players.of(id).ifPresent(player -> mailboxes.of(id).run(() -> snooze(player)));
    }

    private void snooze(Player player) {
        AlarmState state = AlarmState.of(player);
        String alarmId = state.current().orElse(null);
        if (alarmId == null) return;
        if (state.snoozing()) {
            LOGGER.debug("{}: already snoozing", player.id());
            return;
        }
        AlarmSettings alarms = alarmSettings(player);
        LOGGER.info("{}: snoozing for {}", player.id(), alarms.snooze());
        events.publishEvent(new PlayerEvent.AlarmSnoozed(player.id(), alarmId));

        AlarmState.cancel(state.checkPlayingTimer);
        if (state.timeoutTimer != null) {
            AlarmState.cancel(state.timeoutTimer);
            alarms.timeout().ifPresent(timeout -> state.timeoutTimer = mailboxes.of(player.id())
                    .schedule(() -> timeout(player), timeout.plus(alarms.snooze())));
        }

        Playback playback = player.playback().orElseThrow();
        Song playing = playback.playingSong();
        if (playing != null && playing.isRemote()) {
            // stop rather than pause a stream, in order to keep radio in real time after a snooze
            run(player, new PlayerCommand.Stop());
        } else if (playback.isPlaying() || playback.isBuffering()) {
            run(player, new PlayerCommand.Pause(true));
        }

        state.snoozing(true);
        state.snoozeTimer = mailboxes.of(player.id()).schedule(() -> endSnooze(player, true), alarms.snooze());
    }

    /** Perl: stopSnooze($unPause) — the snooze ends; at the end of its time the music goes on */
    private void endSnooze(Player player, boolean unPause) {
        AlarmState state = AlarmState.of(player);
        if (!state.snoozing()) return;
        state.snoozing(false);
        AlarmState.cancel(state.snoozeTimer);
        state.snoozeTimer = null;

        if (unPause) {
            run(player, new PlayerCommand.Pause(false, fadeInSeconds(player)));
            // an internet radio stream restarts at the end of a snooze and could fail
            String alarmId = state.current().orElse(null);
            state.checkPlayingTimer = mailboxes.of(player.id()).schedule(() -> checkPlaying(player, alarmId),
                    CHECK_PLAYING_AFTER_SNOOZE);
        }
        events.publishEvent(new PlayerEvent.AlarmSnoozeEnded(player.id(),state.current().orElse(null)));
    }

    /** Why a sounding alarm ends; the restore after it depends on it */
    enum End {
        /** the user's pause or stop, or the alarm's stop (Perl: stop, jivealarm stop:1) */
        STOPPED,
        /** the alarm's timeout (Perl: _timeout) */
        TIMEOUT,
        /** the user switched the player off (Perl: _alarmEnd on power) */
        POWER_OFF,
        /** another alarm sounds; it takes over what was before this one, there is no restore */
        REPLACED
    }

    /** Perl: stop — the sounding alarm stops; a second later volume, shuffle and power are as before the alarm */
    public void stop(PlayerId id) {
        players.of(id).ifPresent(player -> mailboxes.of(id).run(() -> end(player, End.STOPPED)));
    }

    /** Perl: stop — the end of the sounding alarm, for this reason */
    private void end(Player player, End reason) {
        AlarmState state = AlarmState.of(player);
        String alarmId = state.current().orElse(null);
        if (alarmId == null) return;
        LOGGER.info("{}: alarm {} ended ({})", player.id(), alarmId, reason);
        state.current(null);
        state.snoozing(false);
        AlarmState.cancel(state.checkPlayingTimer);
        AlarmState.cancel(state.timeoutTimer);
        AlarmState.cancel(state.snoozeTimer);
        state.timeoutTimer = null;
        state.snoozeTimer = null;
        if (reason != End.REPLACED) restoreLater(player, reason);
        events.publishEvent(new PlayerEvent.AlarmEnded(player.id(), alarmId));
    }

    /**
     * Perl: the timers of stop — a second after the end, "to allow any volume fades" and to avoid a blip of the line
     * out during a power off fade (Bug 9093): the line out mode, the volume (only if the music stopped and the user
     * did not change the alarm's volume), the shuffle and the power as before the alarm.
     */
    private void restoreLater(Player player, End reason) {
        AlarmState state = AlarmState.of(player);
        AlarmState.Before before = state.before;
        int alarmVolume = state.alarmVolume;
        boolean lineOut = player.profile().has(DeviceProfile.Feature.HEAD_SUB_OUT) && player.lineOutConnected();
        boolean playedAtEnd = player.playback().orElseThrow().isPlaying(false);
        state.restoreTimer = mailboxes.of(player.id()).schedule(() -> {
            state.restoreTimer = null;
            if (lineOut) {
                playerSettings(player).hardware().analogOut().ifPresent(mode -> {
                    LOGGER.debug("{}: restoring previous line out mode", player.id());
                    player.send(DeviceFrames.analogOut(mode));
                });
            }
            Playback playback = player.playback().orElseThrow();
            if (!playback.isPlaying() && playerSettings(player).audio().volume() == alarmVolume) {
                run(player, new PlayerCommand.SetVolume(before.volume(), false));
            }
            run(player, new PlayerCommand.SetShuffle(before.shuffle()));
            // Bug 12760, 9569 - return power state to that prior to the alarm.
            // Not if the user ended the alarm with the power (Perl switches the
            // player on again), nor if the user started the music again in this second (Perl switches it off)
            boolean restarted = !playedAtEnd && playback.isPlaying(false);
            if (reason != End.POWER_OFF && !restarted) {
                run(player, new PlayerCommand.SetPower(before.power(), false));
            }
        }, RESTORE_DELAY);
    }

    /** Perl: _timeout — the alarm ends by itself: the music pauses */
    private void timeout(Player player) {
        LOGGER.info("{}: alarm ending automatically due to timeout", player.id());
        AlarmState.of(player).timeoutTimer = null;
        run(player, new PlayerCommand.Pause(true));
        // Bug 15585: make sure CLI-based notifications get triggered when alarm times out
        events.publishEvent(new PlayerEvent.AlarmsScheduled(player.id()));
        end(player, End.TIMEOUT);
    }

    /** Perl: _checkPlaying — the alarm sounds, but nothing plays: the fallback */
    private void checkPlaying(Player player, String alarmId) {
        AlarmState state = AlarmState.of(player);
        state.checkPlayingTimer = null;
        if (!state.current().equals(Optional.ofNullable(alarmId)) || state.snoozing()) return;
        Playback playback = player.playback().orElseThrow();
        if (!playback.isPlaying()) {
            LOGGER.info("{}: alarm active but the player does not play", player.id());
            playFallback(player);
        }
    }

    /** Perl: _playFallback — playlist play of the backup alarm sound with the fade in, as the alarm's command */
    private void playFallback(Player player) {
        RemoteEntry sound = backupAlarm.entry();
        LOGGER.info("{}: starting the fallback alarm: {}", player.id(), sound.url());
        run(player, new PlayerCommand.Load(List.of(sound), 0, null, false, PlayerCommand.Origin.ITEM,
                fadeInSeconds(player)));
    }

    /** Perl: _fadeInSeconds — 20 s if the player's alarms fade in (alarmfadeseconds, "Boolean only"), else none */
    private Double fadeInSeconds(Player player) {
        return alarmSettings(player).fadeIn() ? FADE_SECONDS : null;
    }

    /**
     * Perl: _alarmEnd — the user's pause, stop or power ends the sounding alarm; while it snoozes, a pause, stop, jump
     * or load ends only the snooze, and power the alarm. "Don't respond to requests that we created ourselves": the
     * commands of the alarm and of Random Mix (a source) do not count.
     */
    @Override
    public void executed(Player player, PlayerCommand c, Optional<PlayerCommand.Source> source) {
        AlarmState state = AlarmState.of(player);
        if (state.current().isEmpty() || source.isPresent()) return;
        boolean power = c instanceof PlayerCommand.SetPower;
        boolean ends = power || c instanceof PlayerCommand.Pause || c instanceof PlayerCommand.Stop;
        if (state.snoozing() && !power) {
            if (ends || c instanceof PlayerCommand.Jump || c instanceof PlayerCommand.Load) {
                LOGGER.debug("{}: stopping the snooze on {}", player.id(), c);
                endSnooze(player, false);
            }
        } else if (ends) {
            LOGGER.debug("{}: stopping the alarm on {}", player.id(), c);
            end(player, power && !playerSettings(player).power().on() ? End.POWER_OFF : End.STOPPED);
        }
    }

    // =================================================================================================================
    // Helpers
    // =================================================================================================================

    private void run(Player player, PlayerCommand command) {
        control.execute(player.id(), new PlayerCommand.Internal(PlayerCommand.Source.ALARM, command));
    }

    private AlarmSettings alarmSettings(Player player) {
        return settings.get(AlarmSettings.AREA, player.id());
    }

    private PlayerSettings playerSettings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    private Optional<AlarmSettings.Alarm> alarm(Player player, String alarmId) {
        return alarmSettings(player).alarms().stream().filter(a -> a.id().equals(alarmId)).findFirst();
    }

    private void updateAlarm(Player player, AlarmSettings.Alarm changed) {
        settings.update(AlarmSettings.AREA, player.id(), s -> s.withAlarms(s.alarms().stream()
                .map(a -> a.id().equals(changed.id()) ? changed : a).toList()));
    }

    /** Perl: volume — the alarm's own, else the default volume of the player's alarms */
    private int volume(Player player, AlarmSettings.Alarm alarm) {
        return alarm.volume().orElse(alarmSettings(player).defaultVolume());
    }
}
