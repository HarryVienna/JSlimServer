package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings.Alarm;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSoundPreview;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Shuffle;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The LMS commands and queries of the alarms (Perl: Commands.pm alarmCommand, Queries.pm alarmsQuery,
 * alarmPlaylistsQuery): what they do to the player's alarms and what they answer
 */
class AlarmRequestsTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:12:34:56");

    private final Player player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final AlarmSounds sounds = mock(AlarmSounds.class);
    private final AlarmSoundPreview preview = mock(AlarmSoundPreview.class);
    private final AlarmClock clock = mock(AlarmClock.class);
    private final AlarmRequests requests = new AlarmRequests(settings, sounds, clock,
            preview);
    private AlarmSettings alarms = AlarmSettings.DEFAULTS;

    @SuppressWarnings("unchecked")
    AlarmRequestsTest() {
        when(settings.get(AlarmSettings.AREA, ID)).thenAnswer(call -> alarms);
        when(settings.update(eq(AlarmSettings.AREA), eq(ID), any())).thenAnswer(call -> {
            alarms = ((UnaryOperator<AlarmSettings>) call.getArgument(2)).apply(alarms);
            return alarms;
        });
    }

    private Request request(Operation operation, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(player, operation, map);
    }

    private Request alarm(Object... params) {
        Request request = request(Operation.of("alarm", false), params);
        requests.alarm(request);
        return request;
    }

    private static Alarm daily(String id, LocalTime time, boolean enabled, DayOfWeek... days) {
        return Alarm.newDaily(id, time, Instant.EPOCH).withEnabled(enabled).withDays(Set.of(days));
    }

    /** Perl: fade is the client pref alarmfadeseconds, "Boolean only, despite the name" */
    @Test
    void theAlarmsQueryGivesWhetherAlarmsFadeIn() {
        Request on = request(Operation.of("alarms", true), "_index", "0", "_quantity", "10");
        requests.alarms(on);
        assertThat(on.getResults()).containsEntry("fade", 1);

        alarms = alarms.withFadeIn(false);
        Request off = request(Operation.of("alarms", true), "_index", "0", "_quantity", "10");
        requests.alarms(off);
        assertThat(off.getResults()).containsEntry("fade", 0);
    }

    @Test
    void addMakesADailyAlarmWithTheGivenTags() {
        Request request = alarm("_cmd", "add", "time", "25200", "dow", "1,2", "volume", "120", "shufflemode", "1",
                "enabled", "1", "url", "file:///music/wake.mp3");

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        Alarm added = alarms.daily().getFirst();
        assertThat(request.getResults()).containsEntry("id", added.id());
        assertThat(added.time()).isEqualTo(LocalTime.of(7, 0));
        assertThat(added.days()).containsExactlyInAnyOrder(DayOfWeek.MONDAY, DayOfWeek.TUESDAY);
        assertThat(added.volume()).isEqualTo(OptionalInt.of(100));
        assertThat(added.shuffle()).contains(Shuffle.values()[1]);
        assertThat(added.enabled()).isTrue();
        assertThat(added.playlist()).contains("file:///music/wake.mp3");
    }

    @Test
    void theAlarmKeepsTheTitleAndLogoOfItsSound_url0ForgetsThem() {
        when(sounds.find("http://swr3")).thenReturn(Optional.of(
                new AlarmSounds.Sound("SWR3", Optional.of("http://swr3"), Optional.of("http://swr3/logo.png"))));
        alarms = alarms.save(daily("a", LocalTime.of(6, 30), true, DayOfWeek.MONDAY));

        alarm("_cmd", "update", "id", "a", "playlisturl", "http://swr3");
        Alarm updated = alarms.alarm("a").orElseThrow();
        assertThat(updated.playlist()).contains("http://swr3");
        assertThat(updated.title()).contains("SWR3");
        assertThat(updated.image()).contains("http://swr3/logo.png");

        alarm("_cmd", "update", "id", "a", "url", "0");
        updated = alarms.alarm("a").orElseThrow();
        assertThat(updated.playlist()).isEmpty();
        assertThat(updated.title()).isEmpty();
        assertThat(updated.image()).isEmpty();
    }

    @Test
    void aUrlNoSoundOffersHasNoTitleAndNoLogo() {
        alarms = alarms.save(daily("a", LocalTime.of(6, 30), true, DayOfWeek.MONDAY));

        alarm("_cmd", "update", "id", "a", "url", "http://elsewhere/stream");

        Alarm updated = alarms.alarm("a").orElseThrow();
        assertThat(updated.playlist()).contains("http://elsewhere/stream");
        assertThat(updated.title()).isEmpty();
        assertThat(updated.image()).isEmpty();
    }

    @Test
    void updateChangesOnlyItsTags_dowAddAndDowDelAfterDow_url0IsTheCurrentPlaylist() {
        alarms = alarms.save(daily("a", LocalTime.of(6, 30), true, DayOfWeek.MONDAY)
                .withPlaylist(Optional.of("file:///music/wake.mp3")));

        alarm("_cmd", "update", "id", "a", "dow", "1,3", "dowAdd", "0", "dowDel", "3", "url", "0", "repeat", "0");

        Alarm updated = alarms.alarm("a").orElseThrow();
        assertThat(updated.time()).isEqualTo(LocalTime.of(6, 30));
        assertThat(updated.days()).containsExactlyInAnyOrder(DayOfWeek.MONDAY, DayOfWeek.SUNDAY);
        assertThat(updated.playlist()).isEmpty();
        assertThat(updated.repeat()).isFalse();
        assertThat(updated.enabled()).isTrue();
    }

    @Test
    void anEpochTimeMakesAnAlarmForOneDate() {
        // Perl: time($time) — a time beyond a day is an epoch value
        alarms = alarms.save(daily("a", LocalTime.of(6, 30), true, DayOfWeek.MONDAY));
        LocalDateTime at = LocalDateTime.of(2026, 12, 24, 8, 15);

        alarm("_cmd", "update", "id", "a", "time", String.valueOf(at.atZone(ZoneId.systemDefault()).toEpochSecond()));

        Alarm updated = alarms.alarm("a").orElseThrow();
        assertThat(updated.date()).contains(at.toLocalDate());
        assertThat(updated.time()).isEqualTo(at.toLocalTime());
        assertThat(updated.days()).isEmpty();
    }

    @Test
    void deleteAndTheSwitchesOfAllAlarms() {
        alarms = alarms.save(daily("a", LocalTime.of(6, 30), true));

        alarm("_cmd", "disableall");
        assertThat(alarms.enabled()).isFalse();
        alarm("_cmd", "enableall");
        assertThat(alarms.enabled()).isTrue();
        alarm("_cmd", "defaultvolume", "volume", "-5");
        assertThat(alarms.defaultVolume()).isZero();
        Request deleted = alarm("_cmd", "delete", "id", "a");
        assertThat(deleted.getResults()).containsEntry("id", "a");
        assertThat(alarms.daily()).isEmpty();
        // an unknown alarm: done, nothing changed, no id
        assertThat(alarm("_cmd", "delete", "id", "gone").getResults()).doesNotContainKey("id");
    }

    @Test
    void whatIsMissingOrMalformedIsRefused() {
        assertThat(alarm("_cmd", "snooze").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(alarm("_cmd", "add").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(alarm("_cmd", "add", "time", "7:00").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(alarm("_cmd", "add", "time", "25200", "dow", "1,7").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(alarm("_cmd", "update").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(alarm("_cmd", "defaultvolume").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(alarms).isEqualTo(AlarmSettings.DEFAULTS);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theAlarmsQueryGivesTheEnabledOnesByDefault_allWithTheFilter() {
        alarms = alarms.withDefaultVolume(40)
                .save(daily("on", LocalTime.of(7, 0), true, DayOfWeek.MONDAY, DayOfWeek.FRIDAY)
                        .withShuffle(Optional.of(Shuffle.TRACKS)))
                .save(daily("off", LocalTime.of(8, 0), false, DayOfWeek.SUNDAY).withVolume(OptionalInt.of(70)));

        Request enabled = request(Operation.of("alarms", true), "_index", "0", "_quantity", "10");
        requests.alarms(enabled);
        assertThat(enabled.getResults()).containsEntry("count", 1).containsEntry("fade", 1);
        Map<String, Object> on = ((List<Map<String, Object>>) enabled.getResults().get("alarms_loop")).getFirst();
        assertThat(on).containsEntry("id", "on").containsEntry("dow", "1,5").containsEntry("enabled", 1)
                .containsEntry("shufflemode", 1).containsEntry("volume", 40).containsEntry("url", "CURRENT_PLAYLIST")
                .containsEntry("time", AlarmTexts.time(alarms.alarm("on").orElseThrow()));

        Request all = request(Operation.of("alarms", true), "_index", "0", "_quantity", "10", "filter", "all");
        requests.alarms(all);
        assertThat((List<Map<String, Object>>) all.getResults().get("alarms_loop"))
                .extracting(alarm -> alarm.get("volume")).containsExactly(40, 70);
        assertThat((List<Map<String, Object>>) all.getResults().get("alarms_loop"))
                .extracting(alarm -> alarm.get("shufflemode")).containsExactly(1, 0);

        Request wrong = request(Operation.of("alarms", true), "_index", "0", "_quantity", "10", "filter", "some");
        requests.alarms(wrong);
        assertThat(wrong.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theAlarmSoundsByKind() {
        when(sounds.all()).thenReturn(List.of(
                new AlarmSounds.Kind("Current Playlist", List.of(new AlarmSounds.Sound("Current Playlist", Optional.empty(), Optional.empty())), true),
                new AlarmSounds.Kind("Favorites", List.of(new AlarmSounds.Sound("SWR3", Optional.of("http://swr3"), Optional.empty()),
                        new AlarmSounds.Sound("FM4", Optional.of("http://fm4"), Optional.empty())), false)));
        Request request = request(Operation.of("alarm", "playlists", true), "_index", "0", "_quantity", "10");

        requests.alarmPlaylists(request);

        List<Map<String, Object>> loop = (List<Map<String, Object>>) request.getResults().get("item_loop");
        assertThat(loop).extracting(row -> row.get("title")).containsExactly("Current Playlist", "SWR3", "FM4");
        assertThat(loop.get(1)).containsEntry("category", "Favorites").containsEntry("url", "http://swr3")
                .containsEntry("singleton", "0");
        assertThat(request.getResults()).containsEntry("count", 3);
    }

    @Test
    void thePreviewOfASound_andItsStop() {
        Request play = request(Operation.of("playlist", "preview", false), "url", "http://swr3", "title", "SWR3",
                "fadein", "3");
        requests.preview(play);
        verify(preview).play(ID, "http://swr3", "SWR3", 3.0);

        requests.preview(request(Operation.of("playlist", "preview", false), "cmd", "stop"));
        verify(preview).stop(ID);

        Request withoutUrl = request(Operation.of("playlist", "preview", false), "title", "x");
        requests.preview(withoutUrl);
        assertThat(withoutUrl.getStatus()).isEqualTo(RequestStatus.BAD_DISPATCH);
    }

    // =================================================================================================================
    // jivealarm — Perl: Jive.pm jiveAlarmCommand
    // =================================================================================================================

    private Request jivealarm(Object... params) {
        Request request = request(Operation.of("jivealarm", false), params);
        requests.jiveAlarmCommand(request);
        return request;
    }

    /** Perl: a fadein:1 tag sets the client pref alarmfadeseconds — whether alarms fade in */
    @Test
    void jivealarm_fadeInOffAndOnAgain() {
        assertThat(jivealarm("fadein", 0).getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(alarms.fadeIn()).isFalse();
        jivealarm("fadein", "1");
        assertThat(alarms.fadeIn()).isTrue();
    }

    @Test
    void jivealarm_snoozeOrStopWithoutTouchingTheSettings() {
        jivealarm("snooze", 1);
        verify(clock).snooze(ID);
        jivealarm("stop", 1);
        verify(clock).stop(ID);
        verify(settings, never()).update(eq(AlarmSettings.AREA), eq(ID), any());
    }
}
