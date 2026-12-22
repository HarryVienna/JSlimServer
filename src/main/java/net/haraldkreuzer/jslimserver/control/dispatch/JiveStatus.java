package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Preset;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.control.settings.PlayerPrefTable;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedMap;

/**
 * The menu mode of status (status … menu:menu, SqueezePlay: Radio, Touch): the alarm state, the presets, the base
 * actions and the item_loop of the play queue with the Jive song entries and the playlist controls (Perl:
 * Slim::Control::Queries statusQuery "if ($menuMode)", _addJiveSong, _addJivePlaylistControls, _contextMenuBase).
 * <p>
 * The entries of the play queue come from the player's Playback, their data from {@link TrackTags} (one query for the
 * window), the alarm from its AlarmState and AlarmSettings.
 */
@Component
public class JiveStatus {

    /** Perl: statusQuery "Set required tags for menuMode", _addJiveSong — the tags needed for our entities */
    static final String TAGS = "aAlKNcxJ";

    private final PlayerSettingsService settings;
    private final TrackTags trackTags;
    private final Translations translations;

    public JiveStatus(PlayerSettingsService settings, TrackTags trackTags, Translations translations) {
        this.settings = settings;
        this.trackTags = trackTags;
        this.translations = translations;
    }

    /**
     * Perl: Slim::Utils::Alarm alarmInNextDay — the epoch secs of the next alarm if it is set to fire in the next 24h
     * (for the SqueezePlay fallback alarm), otherwise null
     */
    private static Long alarmInNextDay(AlarmState state) {
        return state.nextDue().map(Instant::getEpochSecond)
                .filter(then -> then - System.currentTimeMillis() / 1000 > 0
                        && then - System.currentTimeMillis() / 1000 <= 86400)
                .orElse(null);
    }

    /** Perl: statusQuery "if ($menuMode)" — alarm, presets, count (with save/clear), base */
    @SuppressWarnings("unchecked")
    public void addMenu(Request request, Player client, int songCount) {

        // send information about the alarm state to SP
        AlarmState state = AlarmState.of(client);
        Long alarmNext = state != null ? alarmInNextDay(state) : null;
        String alarmComing = alarmNext != null ? "set" : "none";
        // alarm_state
        // 'active': means alarm currently going off
        // 'set':    alarm set to go off in next 24h on this player
        // 'none':   alarm set to go off in next 24h on this player
        // 'snooze': alarm is active but currently snoozing
        if (state != null && state.current().isPresent()) {
            request.addResult("alarm_state", state.snoozing() ? "snooze" : "active");
            request.addResult("alarm_next", 0);
        } else {
            request.addResult("alarm_state", alarmComing);
            request.addResult("alarm_next", alarmNext != null ? (Object) alarmNext : 0);
        }

        // NEW ALARM CODE
        // Add alarm version so a player can do the right thing
        request.addResult("alarm_version", 2);

        // The alarm_state and alarm_next are only good for an alarm in the next 24 hours
        //  but we need the next alarm (which could be further away than 24 hours)
        AlarmSettings alarms = settings.get(AlarmSettings.AREA, client.id());
        AlarmSettings.Alarm alarmNextAlarm = state == null ? null : state.next().flatMap(alarms::alarm).orElse(null);

        if (alarmNextAlarm != null && alarmNextAlarm.enabled()) {
            // Get epoch seconds
            request.addResult("alarm_next2", state.nextDue().map(Instant::getEpochSecond).orElse(null));
            // Get repeat status
            request.addResult("alarm_repeat", alarmNextAlarm.repeat() ? 1 : 0);
            // Get days alarm is active
            StringBuilder alarmDays = new StringBuilder();
            for (int i = 0; i <= 6; i++) {
                alarmDays.append(alarmNextAlarm.days().contains(AlarmRequests.dayOfWeek(i)) ? "1" : "0");
            }
            request.addResult("alarm_days", alarmDays.toString());
        }

        // send client pref for alarm snooze
        request.addResult("alarm_snooze_seconds", (int) alarms.snooze().toSeconds());

        // send client pref for alarm timeout — 0: the alarm never ends by itself
        request.addResult("alarm_timeout_seconds", alarms.timeout().map(Duration::toSeconds).orElse(0L).intValue());

        // send which presets are defined
        PlayerSettings playerSettings = settings.get(PlayerSettings.AREA, client.id());
        List<Integer> presetLoop = new ArrayList<>();
        List<Map<String, Object>> presetData = new ArrayList<>();
        for (int slot = 1; slot <= 10; slot++) {
            Optional<Preset> preset = playerSettings.preset(slot);
            presetLoop.add(preset.isPresent() ? 1 : 0);
            presetData.add(preset.map(PlayerPrefTable::presetHash).orElseGet(LinkedHashMap::new));
        }
        request.addResult("preset_loop", presetLoop);
        request.addResult("preset_data", presetData);

        // add two for playlist save/clear to the count if the playlist is non-empty
        request.addResult("count", songCount > 0 ? songCount + 2 : 0);

        Map<String, Object> base = new LinkedHashMap<>();
        if (PerlUtils.isTrue(request.getParam("useContextMenu"))) {
            // context menu for 'more' action
            Map<String, Object> more = contextMenuBase("track");
            // this is the current playlist, so tell SC the context of this menu
            ((Map<String, Object>) more.get("params")).put("context", "playlist");
            base.put("actions", mapOf("more", more));
        } else {
            base.put("actions", mapOf("go", mapOf(
                    "cmd", List.of("trackinfo", "items"),
                    "params", mapOf("menu", "nowhere", "useContextMenu", 1, "context", "playlist"),
                    "itemsParams", "params")));
        }
        request.addResult("base", base);
    }

    /**
     * Perl: statusQuery from "if ($songCount > 0)" in menu mode — the item_loop (tags aAlKNcxJ); remoteMeta comes
     * from {@link PlayerQueryRequests#addRemoteMeta}. A library track the library does not find is left out (Perl,
     * bug 17352).
     */
    public void addItemLoop(Request request, Playback playback, int playlistCurIndex, int songCount, int repeat) {
        Object index    = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");
        String loop = "item_loop";

        // which mode are we in?
        boolean modecurrent = index != null && "-".equals(String.valueOf(index));

        // if repeat is 1 (song) and modecurrent, then show the current song
        if (modecurrent && repeat == 1 && PerlUtils.isTrue(quantity)) {
            request.addResult("offset", String.valueOf(playlistCurIndex));
            Map<String, Object> current = songData(playback, playlistCurIndex, playlistCurIndex).get(playlistCurIndex);
            if (current != null) addSong(request, loop, 0, playlistCurIndex, current);
            return;
        }

        Request.Normalized n = modecurrent
                ? request.normalize(playlistCurIndex, quantity, songCount)
                : request.normalize(index, quantity, songCount);
        if (!n.valid()) return;

        request.addResult("offset", index);
        int count = 0;
        SequencedMap<Integer, Map<String, Object>> window =
                songData(playback, n.startIndex(), Math.min(n.end(), songCount - 1));
        for (Map.Entry<Integer, Map<String, Object>> entry : window.entrySet()) {
            int idx = entry.getKey();
            addSong(request, loop, count, idx, entry.getValue());
            // add clear and save playlist items at the bottom
            if (idx + 1 == songCount) addPlaylistControls(request, loop, count);
            count++;
        }
    }

    /**
     * Perl: statusQuery "get hash of tagged data for all tracks" — the data of the entries from..to by position: the
     * library tracks with one query (_getTagDataForTracks), a remote entry from the queue (_songData of the
     * RemoteTrack). Without the positions of library tracks the library does not find (Perl, bug 17352).
     */
    private SequencedMap<Integer, Map<String, Object>> songData(Playback playback, int from, int to) {
        List<Long> trackIds = new ArrayList<>();
        for (int idx = from; idx <= to; idx++) {
            if (playback.item(idx) instanceof LibraryTrack track) trackIds.add(track.trackId());
        }
        Map<Long, TrackList.Track> tracks = trackTags.tracks(trackIds, TAGS);

        SequencedMap<Integer, Map<String, Object>> songData = new LinkedHashMap<>();
        for (int idx = from; idx <= to; idx++) {
            if (playback.item(idx) instanceof RemoteEntry remote) {
                songData.put(idx, trackTags.remoteSongData(remote, TAGS));
            } else if (playback.item(idx) instanceof LibraryTrack track && tracks.get(track.trackId()) != null) {
                songData.put(idx, trackTags.songData(tracks.get(track.trackId()), TAGS));
            }
        }
        return songData;
    }

    /**
     * Perl: Queries.pm _addJiveSong($request, $loop, $count, $index, $track) — the entry from its songData (tags
     * aAlKNcxJ), the same for a library track and a remote entry
     */
    private void addSong(Request request, String loop, int count, int index, Map<String, Object> songData) {
        boolean isRemote = PerlUtils.isTrue(songData.get("remote"));
        request.addResultLoop(loop, count, "trackType", isRemote ? "radio" : "local");

        String title = (String) songData.get("title");
        String text = title;
        String album = (String) songData.get("album");

        // Bug 15779, include other role data
        LinkedHashSet<String> artists = new LinkedHashSet<>();
        for (String role : List.of("albumartist", "trackartist", "artist")) {
            Object names = songData.get(role);
            if (!PerlUtils.isTrue(names)) continue;
            for (String a : String.valueOf(names).split(", ")) {
                if (PerlUtils.isTrue(a)) artists.add(a);
            }
        }
        String artist = String.join(", ", artists);

        // Perl: $request->addResult('current_title') — the key without a value
        if (isRemote && PerlUtils.isTrue(text) && PerlUtils.isTrue(album) && PerlUtils.isTrue(artist)) {
            request.addResult("current_title", null);
        }

        List<String> secondLine = new ArrayList<>();
        // Perl: if (defined $artist) — always defined after the join, possibly ""
        secondLine.add(artist);
        if (album != null) secondLine.add(album);

        // Special case for Internet Radio streams, if the track is remote, has no duration, has title metadata, and
        // has no album metadata, display the station title as line 1 of the text (Perl also asks !$track->secs:
        // TrackTags gives remote_title only for a stream without duration)
        Object remoteTitle = songData.get("remote_title");
        if (PerlUtils.isTrue(remoteTitle) && !remoteTitle.equals(title) && !PerlUtils.isTrue(album) && isRemote) {
            secondLine.add(String.valueOf(remoteTitle));
            album = String.valueOf(remoteTitle);
            request.addResult("current_title", null);
        }

        text = Objects.toString(text, "") + "\n" + String.join(" - ", secondLine);

        // Bug 7443, check for a track cover before using the album cover
        Object iconId = PerlUtils.isTrue(songData.get("coverid")) ? songData.get("coverid")
                : songData.get("artwork_track_id");

        // Perl: proxiedImage($songData->{artwork_url}) — songData has it through the proxy already (TrackTags, K)
        if (songData.get("artwork_url") != null) {
            request.addResultLoop(loop, count, "icon", songData.get("artwork_url"));
        } else if (iconId != null) {
            // Perl: proxiedImage($iconId) — a coverid is returned unchanged
            request.addResultLoop(loop, count, "icon-id", iconId);
        } else if (isRemote) {
            // send radio placeholder art for remote tracks with no art
            request.addResultLoop(loop, count, "icon-id", "/html/images/radio.png");
        }

        // split to three discrete elements for NP screen
        request.addResultLoop(loop, count, "track", title != null ? title : "");
        request.addResultLoop(loop, count, "album", album != null ? album : "");
        request.addResultLoop(loop, count, "artist", artist);
        // deliver as one formatted multi-line string for NP playlist screen
        request.addResultLoop(loop, count, "text", text);

        Map<String, Object> params = new LinkedHashMap<>();
        // Perl: $songData->{'id'} + 0 — a number, also the negative id of a remote entry
        params.put("track_id", (long) PerlUtils.toNumber(songData.get("id")));
        params.put("playlist_index", index);
        request.addResultLoop(loop, count, "params", params);
        request.addResultLoop(loop, count, "style", "itemplay");
    }

    /** Perl: Queries.pm _addJivePlaylistControls */
    private void addPlaylistControls(Request request, String loop, int count) {
        if (request.getPlayer() == null) return;

        // clear playlist
        String text = translations.lookup("CLEAR_PLAYLIST");
        count++;
        List<Map<String, Object>> clearPlaylist = List.of(
                mapOf("text", translations.lookup("CANCEL"),
                      "actions", mapOf("go", mapOf("player", 0, "cmd", List.of("jiveblankcommand"))),
                      "nextWindow", "parent"),
                mapOf("text", translations.lookup("CLEAR_PLAYLIST"),
                      "actions", mapOf("do", mapOf("player", 0, "cmd", List.of("playlist", "clear"))),
                      "nextWindow", "home"));

        request.addResultLoop(loop, count, "text", text);
        request.addResultLoop(loop, count, "icon-id", "/html/images/playlistclear.png");
        request.addResultLoop(loop, count, "offset", 0);
        request.addResultLoop(loop, count, "count", 2);
        request.addResultLoop(loop, count, "item_loop", clearPlaylist);

        // save playlist
        Map<String, Object> input = mapOf(
                "len", 1,
                "allowedChars", translations.lookup("JIVE_ALLOWEDCHARS_WITHCAPS"),
                "help", mapOf("text", translations.lookup("JIVE_SAVEPLAYLIST_HELP")));
        Map<String, Object> actions = mapOf("do", mapOf(
                "player", 0,
                "cmd", List.of("playlist", "save"),
                "params", mapOf("playlistName", "__INPUT__"),
                "itemsParams", "params"));
        count++;

        // Save Playlist item
        request.addResultLoop(loop, count, "text", translations.lookup("SAVE_PLAYLIST"));
        request.addResultLoop(loop, count, "icon-id", "/html/images/playlistsave.png");
        request.addResultLoop(loop, count, "input", input);
        request.addResultLoop(loop, count, "actions", actions);
    }

    /** Perl: Queries.pm _contextMenuBase($menu) */
    private static Map<String, Object> contextMenuBase(String menu) {
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("player", 0);
        base.put("cmd", List.of("contextmenu"));
        base.put("params", mapOf("menu", menu));
        base.put("itemsParams", "params");
        base.put("window", mapOf("isContextMenu", 1));
        return base;
    }

    /** Builds an insertion-ordered map from key/value pairs (a Perl hash literal). */
    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
