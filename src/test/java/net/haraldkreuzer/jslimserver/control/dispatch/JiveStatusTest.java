package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings.Alarm;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Preset;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The menu mode of status for SqueezePlay (Perl: Queries.pm statusQuery "if ($menuMode)"). */
class JiveStatusTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    private final Player player = mock(Player.class);
    private final AlarmState alarm = mock(AlarmState.class);
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final JiveStatus jiveStatus;
    private AlarmSettings alarms = AlarmSettings.DEFAULTS;
    private PlayerSettings playerSettings = PlayerSettings.defaults(DeviceProfile.CLIENT);

    JiveStatusTest() {
        when(player.id()).thenReturn(ID);
        when(settings.get(AlarmSettings.AREA, ID)).thenAnswer(call -> alarms);
        when(settings.get(PlayerSettings.AREA, ID)).thenAnswer(call -> playerSettings);
        // the alarm is the player's only attachment JiveStatus reads (AlarmState.of)
        when(player.get(any())).thenReturn(alarm);
        when(alarm.current()).thenReturn(Optional.empty());
        when(alarm.next()).thenReturn(Optional.empty());
        when(alarm.nextDue()).thenReturn(Optional.empty());
        TrackTags trackTags = new TrackTags(trackList, TestTexts.TRANSLATIONS, remoteTitles);
        jiveStatus = new JiveStatus(settings, trackTags, TestTexts.TRANSLATIONS);
    }

    private final TrackList trackList = mock(TrackList.class);
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final RemoteTitles remoteTitles = new RemoteTitles(remoteTracks, TestProtocols.HANDLERS, event -> { });
    private final Playback playback = mock(Playback.class);

    /** A library track of album 30 by Placebo; cover: its own coverid, null if none; artwork: album.artwork */
    private static TrackList.Track track(long id, String title, String coverid, String artwork) {
        TrackTagRow row = new TrackTagRow(id, title, title, 30L, 200.0, 1, 2006, "flc", null, null, 1000L,
                coverid != null ? "1" : null, null, null, null, 44100, 2, 16, "file:///" + id + ".flac", null, false,
                coverid, null, null, 528L, null, null, "Placebo", 528L, "Meds", "meds", null, artwork, false, null,
                null, null);
        return new TrackList.Track(row, Map.of(ContributorRole.ARTIST, List.of(new Named(528, "Placebo"))),
                List.of(), List.of());
    }

    /** The play queue: library tracks by id, remote entries as given */
    private void queue(Object... items) {
        for (int i = 0; i < items.length; i++) {
            QueueItem item = items[i] instanceof Long id ? new LibraryTrack(id, "file:///" + id + ".flac") : (RemoteEntry) items[i];
            when(playback.item(i)).thenReturn(item);
            if (item instanceof RemoteEntry remote) when(playback.currentTitle(i)).thenReturn(remote.title());
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> itemLoop(Request request, int songCount) {
        jiveStatus.addItemLoop(request, playback, 0, songCount, 0);
        return (List<Map<String, Object>>) request.getResults().get("item_loop");
    }

    private Request statusRequest() {
        Map<String, Object> params = new HashMap<>();
        params.put("_index", 0);
        params.put("_quantity", 10);
        return new Request(player, Operation.of("status", true), params);
    }

    private Map<String, Object> menu(Map<String, Object> params, int songCount) {
        Request request = new Request(player, Operation.of("status", true), params);
        jiveStatus.addMenu(request, player, songCount);
        return request.getResults();
    }

    /** Perl: Client initPrefs — snooze 9 minutes, the alarm ends after an hour (alarmTimeoutSeconds 3600) */
    @Test
    void withoutAlarmTheDefaultsAndTwoMoreEntriesForSaveAndClear() {
        Map<String, Object> r = menu(Map.of(), 11);

        assertThat(r).containsEntry("alarm_state", "none").containsEntry("alarm_next", 0)
                .containsEntry("alarm_version", 2).containsEntry("alarm_snooze_seconds", 540)
                .containsEntry("alarm_timeout_seconds", 3600).containsEntry("count", 13)
                .doesNotContainKey("alarm_next2");
        assertThat(r.get("preset_loop")).isEqualTo(List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
    }

    /** Perl: 0 — an alarm that never ends by itself */
    @Test
    void theSnoozeAndTimeoutOfThePlayer_noTimeoutIsZero() {
        alarms = alarms.withSnooze(Duration.ofMinutes(5)).withTimeout(Optional.empty());
        assertThat(menu(Map.of(), 1)).containsEntry("alarm_snooze_seconds", 300).containsEntry("alarm_timeout_seconds", 0);
    }

    /** the next alarm, also further away than a day: its repeat and days (Sunday first) */
    @Test
    void theNextAlarmWithItsRepeatAndDays() {
        alarms = alarms.save(Alarm.newDaily("a", LocalTime.of(7, 0), Instant.EPOCH)
                .withEnabled(true).withDays(Set.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)));
        when(alarm.next()).thenReturn(Optional.of("a"));
        when(alarm.nextDue()).thenReturn(Optional.of(Instant.ofEpochSecond(1_900_000_000L)));

        assertThat(menu(Map.of(), 1)).containsEntry("alarm_next2", 1_900_000_000L)
                .containsEntry("alarm_repeat", 1).containsEntry("alarm_days", "0100010");
    }

    @Test
    void anEmptyQueueHasNoEntries() {
        assertThat(menu(Map.of(), 0)).containsEntry("count", 0);
    }

    @Test
    void aSnoozingAlarm() {
        when(alarm.current()).thenReturn(Optional.of("a"));
        when(alarm.snoozing()).thenReturn(true);

        assertThat(menu(Map.of(), 1)).containsEntry("alarm_state", "snooze").containsEntry("alarm_next", 0);
    }

    @Test
    void theDefinedPresetsWithTheirData() {
        playerSettings = playerSettings.withPreset(new Preset(2, "http://swr3.example/live", "SWR3", UrlKind.AUDIO,
                Optional.empty(), Optional.of("http://swr3.example/logo.png")));

        Map<String, Object> r = menu(Map.of(), 1);

        assertThat(r.get("preset_loop")).isEqualTo(List.of(0, 1, 0, 0, 0, 0, 0, 0, 0, 0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> data = (List<Map<String, Object>>) r.get("preset_data");
        assertThat(data.get(0)).isEmpty();
        // the LMS hash of the preset: no picture (the LMS keeps none), no parser without one
        assertThat(data.get(1)).isEqualTo(Map.of("URL", "http://swr3.example/live", "text", "SWR3", "type", "audio"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theBaseActionIsTheContextMenuOfThePlaylist() {
        Map<String, Object> actions = (Map<String, Object>) ((Map<String, Object>)
                menu(Map.of("useContextMenu", "1"), 1).get("base")).get("actions");
        Map<String, Object> more = (Map<String, Object>) actions.get("more");

        assertThat(more.get("cmd")).isEqualTo(List.of("contextmenu"));
        assertThat((Map<String, Object>) more.get("params")).containsEntry("menu", "track").containsEntry("context", "playlist");
    }

    @Test
    void aTrackWithoutCoverShowsTheAlbumCoverWithOneQueryForTheWindow() {
        // Perl _addJiveSong — $songData->{coverid} || $songData->{artwork_track_id}
        queue(7L, 8L);
        when(trackList.all(any(), any(), any())).thenReturn(List.of(
                track(7, "Meds", "ab9d3250", "ab9d3250"), track(8, "Infra-Red", null, "ab9d3250")));

        List<Map<String, Object>> loop = itemLoop(statusRequest(), 2);

        assertThat(loop.get(0)).containsEntry("icon-id", "ab9d3250").containsEntry("trackType", "local")
                .containsEntry("track", "Meds").containsEntry("artist", "Placebo").containsEntry("album", "Meds")
                .containsEntry("text", "Meds\nPlacebo - Meds");
        assertThat(loop.get(1)).containsEntry("icon-id", "ab9d3250").containsEntry("track", "Infra-Red")
                .containsEntry("params", Map.of("track_id", 8L, "playlist_index", 1));
        // the save and clear entries after the last track
        assertThat(loop).hasSize(4);
        // one query for the window, not one per track
        verify(trackList, times(1)).all(any(), any(), any());
    }

    @Test
    void aTrackTheLibraryDoesNotFindIsLeftOut() {
        queue(7L, 9L);
        when(trackList.all(any(), any(), any())).thenReturn(List.of(track(7, "Meds", "ab9d3250", null)));

        List<Map<String, Object>> loop = itemLoop(statusRequest(), 2);

        assertThat(loop.getFirst()).containsEntry("track", "Meds");
        // Perl bug 17352: no entry for the missing track, so the save and clear entries are not added either
        assertThat(loop).hasSize(1);
    }

    @Test
    void aStationShowsArtistAndTitleOfTheStreamAndItsNameAsAlbum() {
        // LMS 8.3.0 with SWR3 (WP12b): the ICY title split, album = remote_title, current_title null (Perl:
        // $request->addResult('current_title'))
        String swr3 = "https://liveradio.swr.de/sw282p3/swr3/play.mp3";
        remoteTitles.streamOpened(swr3, "SWR3", "mp3", 128_000);
        remoteTitles.titleChanged(PlayerId.of("00:04:20:2b:05:91"), swr3, "Felix Jaehn & Shouse - Walk with me");
        queue(RemoteEntry.of(swr3));
        Request request = statusRequest();
        request.addResult("current_title", "Felix Jaehn & Shouse - Walk with me");

        List<Map<String, Object>> loop = itemLoop(request, 1);

        assertThat(loop.getFirst()).containsEntry("trackType", "radio").containsEntry("icon", "html/images/radio.png")
                .containsEntry("track", "Walk with me").containsEntry("album", "SWR3")
                .containsEntry("artist", "Felix Jaehn & Shouse")
                .containsEntry("text", "Walk with me\nFelix Jaehn & Shouse - SWR3")
                .doesNotContainKey("icon-id");
        assertThat(request.getResults()).containsEntry("current_title", null);
        assertThat(((Map<?, ?>) loop.getFirst().get("params")).get("track_id")).isInstanceOf(Long.class);
    }

    @Test
    void theLineInShowsTheImageOfItsRemoteTrack() {
        // LMS 8.3.0 (linein_check.py): no artwork_url, the icon-id is the coverid = the id of the RemoteTrack
        queue(new RemoteEntry("linein:1", "Line In", null, 0));

        Map<String, Object> entry = itemLoop(statusRequest(), 1).getFirst();

        long id = (Long) ((Map<?, ?>) entry.get("params")).get("track_id");
        assertThat(id).isNegative();
        assertThat(entry).containsEntry("icon-id", String.valueOf(id)).containsEntry("text", "Line In\n")
                .doesNotContainKey("icon");
    }
}
