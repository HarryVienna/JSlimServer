package net.haraldkreuzer.jslimserver.core.alarm;

import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PathContents;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.playback.Song;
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
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The alarm clock (Perl: Slim::Utils::Alarm): when an alarm sounds next, sounding, snoozing and ending it. */
class AlarmClockTest {

    private static final ZoneId VIENNA = ZoneId.of("Europe/Vienna");
    /** The base time of findNextTime: Thursday, 2026-10-29 06:30:20 */
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 10, 29, 6, 30, 20, 0, VIENNA);
    private static final PlayerId ID = PlayerId.of("00:04:20:12:34:56");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final List<Object> events = new ArrayList<>();
    private final List<PlayerCommand> commands = new ArrayList<>();
    private final List<DeviceFrame> frames = new ArrayList<>();
    private final AlarmClock clock = new AlarmClock(players, mailboxes, settings, control,
            new UrlItems(catalog, null, mock(PlaylistService.class), mock(DbUrls.class), mock(LibraryTracks.class),
                    mock(PathContents.class), null, null, null, TestProtocols.HANDLERS),
            backupAlarm(), events::add);

    private AlarmSettings alarms;
    private PlayerSettings playerSettings = PlayerSettings.defaults(DeviceProfile.CLIENT);
    private final Playback playback = mock(Playback.class);
    private Player player;

    @AfterEach
    void stopMailboxes() {
        mailboxes.shutdown();
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        player = players.connect(ID, TestDevice.to(frames::add), DeviceProfile.CLIENT, "0");
        mailboxes.of(ID).run(() -> player.playback(playback));
        alarms = AlarmSettings.DEFAULTS.withAlarms(List.of(daily("a", LocalTime.of(7, 0), DayOfWeek.values())));
        when(settings.get(AlarmSettings.AREA, ID)).thenAnswer(call -> alarms);
        when(settings.get(PlayerSettings.AREA, ID)).thenAnswer(call -> playerSettings);
        when(settings.update(eq(AlarmSettings.AREA), eq(ID), any())).thenAnswer(call -> {
            alarms = ((UnaryOperator<AlarmSettings>) call.getArgument(2)).apply(alarms);
            return alarms;
        });
        when(control.execute(any(PlayerId.class), any())).thenAnswer(call -> {
            PlayerCommand.Internal internal = call.getArgument(1);
            assertThat(internal.source()).isEqualTo(PlayerCommand.Source.ALARM);
            commands.add(internal.command());
            return true;
        });
        when(catalog.trackByUrl(anyString())).thenReturn(Optional.empty());
    }

    private static BackupAlarm backupAlarm() {
        return new BackupAlarm(TestTexts.TRANSLATIONS);
    }

    private static AlarmSettings.Alarm daily(String id, LocalTime time, DayOfWeek... days) {
        return new AlarmSettings.Alarm(id, time, Set.of(days), Optional.empty(), true, true, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(), Optional.empty(), Instant.EPOCH);
    }

    private static Instant at(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, VIENNA).toInstant();
    }

    private static Optional<Instant> next(AlarmSettings.Alarm alarm, Instant last) {
        return AlarmClock.nextTime(alarm, NOW.truncatedTo(ChronoUnit.MINUTES), last);
    }

    // =================================================================================================================
    // findNextTime
    // =================================================================================================================

    @Test
    void aDailyAlarmLaterToday() {
        assertThat(next(daily("a", LocalTime.of(7, 0), DayOfWeek.values()), null)).hasValue(at(29, 7, 0));
    }

    @Test
    void aDailyAlarmThatPassedTodaySoundsOnItsNextDay() {
        AlarmSettings.Alarm alarm = daily("a", LocalTime.of(6, 0), DayOfWeek.THURSDAY, DayOfWeek.SATURDAY);
        assertThat(next(alarm, null)).hasValue(at(31, 6, 0));
    }

    @Test
    void aWeeklyAlarmThatPassedTodaySoundsNextWeek() {
        // Unlike Perl: Perl looks at the six days after today only
        AlarmSettings.Alarm alarm = daily("a", LocalTime.of(6, 0), DayOfWeek.THURSDAY);
        assertThat(next(alarm, null)).hasValue(ZonedDateTime.of(2026, 11, 5, 6, 0, 0, 0, VIENNA).toInstant());
    }

    @Test
    void theAlarmOfThisMinuteCounts_butNotTheOneThatSoundedLast() {
        AlarmSettings.Alarm alarm = daily("a", LocalTime.of(6, 30), DayOfWeek.values());
        assertThat(next(alarm, null)).hasValue(at(29, 6, 30));
        assertThat(next(alarm, at(29, 6, 30))).hasValue(at(30, 6, 30));
    }

    @Test
    void anAlarmOnTheDayOfTheDstChangeKeepsItsLocalTime() {
        // 2026-10-25: back from CEST to CET at 03:00
        ZonedDateTime saturday = ZonedDateTime.of(2026, 10, 24, 8, 0, 0, 0, VIENNA);
        AlarmSettings.Alarm alarm = daily("a", LocalTime.of(7, 0), DayOfWeek.SUNDAY);
        assertThat(AlarmClock.nextTime(alarm, saturday, null))
                .hasValue(ZonedDateTime.of(2026, 10, 25, 7, 0, 0, 0, VIENNA).toInstant());
    }

    @Test
    void aCalendarAlarmSoundsAtItsDate_aDisabledOneNever() {
        AlarmSettings.Alarm alarm = daily("a", LocalTime.of(8, 15)).withDays(Set.of())
                .withDate(Optional.of(LocalDate.of(2026, 12, 24)));
        assertThat(next(alarm, null)).hasValue(ZonedDateTime.of(2026, 12, 24, 8, 15, 0, 0, VIENNA).toInstant());
        assertThat(next(alarm.withEnabled(false), null)).isEmpty();
    }

    // =================================================================================================================
    // Planning
    // =================================================================================================================

    /** A daily alarm two hours from now: due within the next day, not in this minute */
    private AlarmSettings.Alarm inTwoHours() {
        return daily("a", LocalTime.now().plusHours(2).truncatedTo(ChronoUnit.MINUTES), DayOfWeek.values());
    }

    @Test
    void theNextAlarmIsPlanned_disabledAlarmsAreNot() {
        AlarmSettings.Alarm alarm = inTwoHours();
        alarms = alarms.withAlarms(List.of(alarm));

        mailboxes.of(ID).run(() -> clock.schedule(player));
        assertThat(AlarmState.of(player).next()).hasValue("a");
        assertThat(AlarmState.of(player).nextDue())
                .isEqualTo(AlarmClock.nextTime(alarm, ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES), null));
        assertThat(events).contains(new PlayerEvent.AlarmsScheduled(ID));

        alarms = alarms.withEnabled(false);
        mailboxes.of(ID).run(() -> clock.schedule(player));
        assertThat(AlarmState.of(player).next()).isEmpty();
    }

    /** Perl: forgetClient → Alarm->forgetClient — a forgotten player (client forget) has no alarm planned */
    @Test
    void aForgottenPlayerHasNoAlarmPlanned() {
        alarms = alarms.withAlarms(List.of(inTwoHours()));
        mailboxes.of(ID).run(() -> clock.schedule(player));
        assertThat(AlarmState.of(player).next()).hasValue("a");

        clock.onForgotten(new PlayerEvent.Forgotten(ID));
        mailboxes.of(ID).run(() -> { });
        assertThat(AlarmState.of(player).next()).isEmpty();
    }

    @Test
    void aBoomGetsTheAlarmIntoItsOwnClock() {
        AlarmSettings.Alarm alarm = inTwoHours();
        alarms = alarms.withAlarms(List.of(alarm));
        player = players.connect(ID, TestDevice.to(frames::add), DeviceProfiles.of(10, 60, ID, ""), "60");
        mailboxes.of(ID).run(() -> clock.schedule(player));

        assertThat(frames).extracting(AlarmClockTest::hex)
                .containsExactlyElementsOf(DeviceFrames.rtcAlarm(alarm.time(), 50).stream().map(AlarmClockTest::hex)
                        .toList());
    }

    private static String hex(DeviceFrame frame) {
        return frame.op() + " " + HexFormat.of().formatHex(frame.payload());
    }

    // =================================================================================================================
    // Sounding, snoozing, ending
    // =================================================================================================================

    /** The alarm sounds at its time: due now */
    private void sound() {
        mailboxes.of(ID).run(() -> clock.sound(player, "a", Instant.now()));
    }

    @Test
    void soundingStopsSwitchesOnSetsTheVolumeAndPlays() {
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(20));
        when(playback.count()).thenReturn(3);

        sound();

        assertThat(commands).containsExactly(new PlayerCommand.Stop(), new PlayerCommand.SetPower(true, false),
                new PlayerCommand.SetVolume(50, false), new PlayerCommand.Play(20.0));
        assertThat(AlarmState.of(player).current()).hasValue("a");
        assertThat(events).contains(new PlayerEvent.AlarmSounded(ID, "a"));
    }

    @Test
    void anEmptyCurrentPlaylistPlaysTheBackupAlarm() {
        // Perl: _playFallback — playlist play of the backup sound (loop://…/html/slim-backup-alarm.mp3) BACKUP_ALARM
        when(playback.count()).thenReturn(0);

        sound();

        assertThat(commands.getLast()).isEqualTo(new PlayerCommand.Load(List.of(new RemoteEntry(
                "tone://backup", "Backup Alarm", null, 0)), 0, null, false,
                PlayerCommand.Origin.ITEM, 20.0));
    }

    @Test
    void theAlarmsPlaylistIsLoaded() {
        alarms = alarms.withAlarms(List.of(alarms.alarms().getFirst()
                .withPlaylist(Optional.of("http://example.com/radio.mp3"))));

        sound();

        assertThat(commands).contains(new PlayerCommand.Load(List.of(RemoteEntry.of("http://example.com/radio.mp3")),
                0, null, false, PlayerCommand.Origin.ITEM, 20.0));
    }

    @Test
    void aStationPlaysWithTheTitleAndLogoOfItsSound() {
        alarms = alarms.withAlarms(List.of(alarms.alarms().getFirst().withSound(
                new AlarmSounds.Sound("SWR3", Optional.of("http://swr3/stream"), Optional.of("http://swr3/logo.png")))));

        sound();

        assertThat(commands).contains(new PlayerCommand.Load(List.of(new RemoteEntry("http://swr3/stream", "SWR3",
                "http://swr3/logo.png", 0)), 0, null, false, PlayerCommand.Origin.ITEM, 20.0));
    }

    @Test
    void withoutFadeInTheAlarmPlaysAtOnce() {
        // Perl: _fadeInSeconds — undef unless alarmfadeseconds
        alarms = alarms.withFadeIn(false);
        when(playback.count()).thenReturn(3);

        sound();

        assertThat(commands.getLast()).isEqualTo(new PlayerCommand.Play());
    }

    @Test
    void theEndOfTheSnoozeResumesWithTheFadeIn() throws InterruptedException {
        // Perl: stopSnooze — pause 0 with _fadeInSeconds
        alarms = alarms.withSnooze(Duration.ofSeconds(1));
        sound();
        when(playback.isPlaying()).thenReturn(true);
        clock.snooze(ID);
        commands.clear();

        Thread.sleep(Duration.ofMillis(1500));
        mailboxes.of(ID).run(() -> { });

        assertThat(commands).containsExactly(new PlayerCommand.Pause(false, 20.0));
        assertThat(AlarmState.of(player).snoozing()).isFalse();
    }

    @Test
    void anAlarmThatDoesNotRepeatIsSwitchedOff() {
        alarms = alarms.withAlarms(List.of(alarms.alarms().getFirst().withRepeat(false)));
        sound();
        assertThat(alarms.alarms().getFirst().enabled()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void disablingANonRepeatingAlarmDoesNotRescheduleTwice() {
        alarms = alarms.withAlarms(List.of(alarms.alarms().getFirst().withRepeat(false)));
        when(settings.update(eq(AlarmSettings.AREA), eq(ID), any())).thenAnswer(call -> {
            AlarmSettings before = alarms;
            alarms = ((UnaryOperator<AlarmSettings>) call.getArgument(2)).apply(alarms);
            clock.onSettings(new SettingsChanged.PerPlayer<>(ID, AlarmSettings.AREA, before, alarms));
            return alarms;
        });

        sound();

        assertThat(events.stream().filter(PlayerEvent.AlarmsScheduled.class::isInstance)).hasSize(1);
    }

    @Test
    void aLateAlarmDoesNotSound() {
        mailboxes.of(ID).run(() -> clock.sound(player, "a", Instant.now().minus(Duration.ofMinutes(2))));
        assertThat(commands).isEmpty();
        assertThat(AlarmState.of(player).current()).isEmpty();
    }

    @Test
    void theUsersPauseEndsTheAlarm() {
        sound();
        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.Pause(true), Optional.empty()));

        assertThat(AlarmState.of(player).current()).isEmpty();
        assertThat(events).contains(new PlayerEvent.AlarmEnded(ID, "a"));
    }

    @Test
    void theCommandsOfTheServerItselfDoNotEndTheAlarm() {
        // Perl: _alarmEnd — "Don't respond to requests that we created ourselves" (source ALARM, PLUGIN_RANDOMPLAY)
        sound();
        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.Stop(),
                Optional.of(PlayerCommand.Source.RANDOM_MIX)));
        assertThat(AlarmState.of(player).current()).hasValue("a");
    }

    @Test
    void aJumpDoesNotEndTheAlarm() {
        sound();
        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.Jump(1, true, false), Optional.empty()));
        assertThat(AlarmState.of(player).current()).hasValue("a");
    }

    @Test
    void snoozingPausesAndAJumpEndsOnlyTheSnooze_powerTheAlarm() {
        sound();
        when(playback.isPlaying()).thenReturn(true);
        commands.clear();

        clock.snooze(ID);
        assertThat(commands).containsExactly(new PlayerCommand.Pause(true));
        assertThat(AlarmState.of(player).snoozing()).isTrue();

        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.Jump(1, true, false), Optional.empty()));
        assertThat(AlarmState.of(player).snoozing()).isFalse();
        assertThat(AlarmState.of(player).current()).hasValue("a");
        assertThat(events).contains(new PlayerEvent.AlarmSnoozeEnded(ID, "a"));

        clock.snooze(ID);
        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty()));
        assertThat(AlarmState.of(player).current()).isEmpty();
    }

    @Test
    void aStreamIsStoppedRatherThanPausedOnSnooze() {
        sound();
        Song stream = mock(Song.class);
        when(stream.isRemote()).thenReturn(true);
        when(playback.playingSong()).thenReturn(stream);
        commands.clear();

        clock.snooze(ID);

        assertThat(commands).containsExactly(new PlayerCommand.Stop());
    }

    @Test
    void afterTheStopVolumeShuffleAndPowerAreAsBefore() throws InterruptedException {
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(20))
                .withPower(playerSettings.power().withOn(false));
        sound();
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(50));
        commands.clear();

        clock.stop(ID);
        Thread.sleep(Duration.ofMillis(1500));

        assertThat(commands).containsExactly(new PlayerCommand.SetVolume(20, false), new PlayerCommand.SetShuffle(0),
                new PlayerCommand.SetPower(false, false));
    }

    private void afterTheRestore() throws InterruptedException {
        Thread.sleep(Duration.ofMillis(1500));
        mailboxes.of(ID).run(() -> { });
    }

    @Test
    void aSecondAlarmWithinTheSecondKeepsThePlayerOn_andRestoresWhatWasBeforeTheFirst() throws InterruptedException {
        // the restore of the first alarm must not switch the player off in the second one
        alarms = alarms.withAlarms(List.of(alarms.alarms().getFirst(), daily("b", LocalTime.of(6, 30))));
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(20))
                .withPower(playerSettings.power().withOn(false));
        sound();
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(50))
                .withPower(playerSettings.power().withOn(true));
        clock.stop(ID);
        mailboxes.of(ID).run(() -> clock.sound(player, "b", Instant.now()));
        commands.clear();

        afterTheRestore();
        assertThat(commands).isEmpty();
        assertThat(AlarmState.of(player).current()).hasValue("b");

        clock.stop(ID);
        afterTheRestore();
        assertThat(commands).containsExactly(new PlayerCommand.SetVolume(20, false), new PlayerCommand.SetShuffle(0),
                new PlayerCommand.SetPower(false, false));
    }

    @Test
    void anAlarmThatSoundsDuringAnotherReplacesIt() throws InterruptedException {
        alarms = alarms.withAlarms(List.of(alarms.alarms().getFirst(), daily("b", LocalTime.of(6, 30))));
        playerSettings = playerSettings.withPower(playerSettings.power().withOn(false));
        sound();
        playerSettings = playerSettings.withPower(playerSettings.power().withOn(true));
        mailboxes.of(ID).run(() -> clock.sound(player, "b", Instant.now()));
        commands.clear();

        afterTheRestore();
        assertThat(commands).isEmpty();
        assertThat(events).contains(new PlayerEvent.AlarmEnded(ID, "a"));

        clock.stop(ID);
        afterTheRestore();
        assertThat(commands).contains(new PlayerCommand.SetPower(false, false));
    }

    @Test
    void anAlarmEndedWithThePowerRestoresVolumeAndShuffle_notThePower() throws InterruptedException {
        // Unlike Perl: Perl switches the player on again; a player switched off stays off
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(20))
                .withPower(playerSettings.power().withOn(true));
        sound();
        playerSettings = playerSettings.withAudio(playerSettings.audio().withVolume(50))
                .withPower(playerSettings.power().withOn(false));
        commands.clear();

        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.SetPower(false, false), Optional.empty()));
        afterTheRestore();

        assertThat(AlarmState.of(player).current()).isEmpty();
        assertThat(commands).containsExactly(new PlayerCommand.SetVolume(20, false), new PlayerCommand.SetShuffle(0));
    }

    @Test
    void aPlayWithinTheSecondAfterTheEndKeepsThePlayerOn() throws InterruptedException {
        // Perl switches the player off that was off before the alarm
        playerSettings = playerSettings.withPower(playerSettings.power().withOn(false));
        sound();
        mailboxes.of(ID).run(() -> clock.executed(player, new PlayerCommand.Pause(true), Optional.empty()));
        when(playback.isPlaying(false)).thenReturn(true);
        commands.clear();

        afterTheRestore();

        assertThat(commands).containsExactly(new PlayerCommand.SetShuffle(0));
    }

    @Test
    void theAlarmsStopWithTheMusicGoingOnRestoresThePower() throws InterruptedException {
        // Perl: jivealarm stop:1 — the music plays on, a second later the player is off as before the alarm
        playerSettings = playerSettings.withPower(playerSettings.power().withOn(false));
        sound();
        when(playback.isPlaying(false)).thenReturn(true);
        when(playback.isPlaying()).thenReturn(true);
        commands.clear();

        clock.stop(ID);
        afterTheRestore();

        assertThat(commands).containsExactly(new PlayerCommand.SetShuffle(0), new PlayerCommand.SetPower(false, false));
    }
}
