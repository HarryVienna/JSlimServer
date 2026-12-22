package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The LMS form of what a player is doing (Perl: Slim::Control::Queries statusQuery, mixerQuery, timeQuery,
 * sleepQuery, nameQuery, powerQuery, modeQuery): the keys and the Perl types (numbers, strings) of the answers, from
 * the core's {@link PlayerStatus}; the playlist_loop of status with {@link TrackTags}, the menu mode of status
 * (SqueezePlay) in {@link JiveStatus}.
 * <p>
 * The entries of the play queue come from the player's Playback.
 */
@Component
public class PlayerQueryRequests implements CommandRegistrar {

    private final PlayerQueries queries;
    private final TrackTags trackTags;
    private final JiveStatus jiveStatus;
    private final LibraryScan libraryScan;

    public PlayerQueryRequests(PlayerQueries queries, TrackTags trackTags, JiveStatus jiveStatus,
                               LibraryScan libraryScan) {
        this.queries = queries;
        this.trackTags = trackTags;
        this.jiveStatus = jiveStatus;
        this.libraryScan = libraryScan;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("mixer", "bass", "?"), 1, 1, 0, this::mixer);
        registry.addDispatch(List.of("mixer", "muting", "?"), 1, 1, 0, this::mixer);
        registry.addDispatch(List.of("mixer", "stereoxl", "?"), 1, 1, 0, this::mixer);
        registry.addDispatch(List.of("mixer", "pitch", "?"), 1, 1, 0, this::mixer);
        registry.addDispatch(List.of("mixer", "treble", "?"), 1, 1, 0, this::mixer);
        registry.addDispatch(List.of("mixer", "volume", "?"), 1, 1, 0, this::mixer);
        registry.addDispatch(List.of("name", "?"), 1, 1, 0, this::name);
        registry.addDispatch(List.of("playlist", "index", "?"), 1, 1, 0, this::playlistX);
        registry.addDispatch(List.of("playlist", "jump", "?"), 1, 1, 0, this::playlistX);
        registry.addDispatch(List.of("playlist", "repeat", "?"), 1, 1, 0, this::playlistX);
        registry.addDispatch(List.of("playlist", "shuffle", "?"), 1, 1, 0, this::playlistX);
        registry.addDispatch(List.of("playlist", "tracks", "?"), 1, 1, 0, this::playlistX);
        registry.addDispatch(List.of("playlist", "playlistsinfo"), 1, 1, 1, this::playlistsinfo);
        registry.addDispatch(List.of("sleep", "?"), 1, 1, 0, this::sleep);
        registry.addDispatch(List.of("connected", "?"), 1, 1, 0, this::connected);
        registry.addDispatch(List.of("signalstrength", "?"), 1, 1, 0, this::signalstrength);
        registry.addDispatch(List.of("sync", "?"), 1, 1, 0, this::sync);
        for (String entity : List.of("album", "artist", "current_title", "duration", "genre", "path", "remote", "title"))
            registry.addDispatch(List.of(entity, "?"), 1, 1, 0, this::cursonginfo);
        for (String entity : List.of("album", "artist", "duration", "genre", "path", "remote", "title"))
            registry.addDispatch(List.of("playlist", entity, "_index", "?"), 1, 1, 0, this::playlistX);
        for (String entity : List.of("modified", "name", "url"))
            registry.addDispatch(List.of("playlist", entity, "?"), 1, 1, 0, this::playlistX);
        registry.addDispatch(List.of("status", "_index", "_quantity"), 1, 1, 1, true, this::status);
        registry.addDispatch(List.of("time", "?"), 1, 1, 0, this::time);
        registry.addDispatch(List.of("gototime", "?"), 1, 1, 0, this::time);
        registry.addDispatch(List.of("power", "?"), 1, 1, 0, this::power);
        registry.addDispatch(List.of("mode", "?"), 1, 1, 0, this::mode);
    }

    private PlayerStatus playerStatus(Request request) {
        return queries.status(request.getPlayer().id());
    }

    /** Perl: Queries.pm statusQuery */
    public void status(Request request) {
        // get the initial parameters
        Player client = request.getPlayer();

        // menu/jive mgmt
        boolean menuMode = request.getParam("menu") != null;

        // accomodate the fact we can be called automatically when the client is gone
        Playback playback = client != null ? client.playback().orElse(null) : null;
        if (playback == null) {
            request.addResult("error", "invalid player");
            request.setStatus(RequestStatus.DONE);
            return;
        }

        if (libraryScan.scanning()) {
            request.addResult("rescan", "1");
        }

        PlayerStatus status = playerStatus(request);
        addStatus(request, status);
        int songCount = status.playlistTracks();

        // give a count in menu mode no matter what
        if (menuMode) jiveStatus.addMenu(request, client, songCount);

        if (songCount > 0 && !menuMode) {
            addPlaylistLoop(request, status, playback);
        } else if (songCount > 0) {
            // Set required tags for menuMode
            addRemoteMeta(request, playback, status.currentIndex(), JiveStatus.TAGS);
            jiveStatus.addItemLoop(request, playback, status.currentIndex(), songCount, status.repeat());
        }

        // Perl: manage the subscription — registerAutoExecute is done by CometdHandler (case "status")

        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: statusQuery from the upgrade flags to digital_volume_control — the player part of the answer.
     * Unlike Perl: playlist_cur_index is always a number. Perl gives the type of $song->index, a string after play and
     * jump, a number after the songs moved on or were renumbered; SqueezePlay compares it with a number (Player.lua
     * isCurrent), so the paused current song in the playlist resumed or started again by how it came to play.
     */
    public void addStatus(Request request, PlayerStatus s) {
        if (s.needsUpgrade()) request.addResult("player_needs_upgrade", "1");
        if (s.upgrading()) request.addResult("player_is_upgrading", "1");

        if (s.name() != null) request.addResult("player_name", s.name());
        request.addResult("player_connected", s.connected() ? 1 : 0);
        if (s.connected()) request.addResult("player_ip", s.ip());

        // TODO Perl: showBriefly from the render cache

        if (s.isPlayer()) request.addResult("power", s.power() ? 1 : 0);
        request.addResult("signalstrength", s.signalStrength() != null ? s.signalStrength() : 0);

        request.addResult("mode", s.mode().name().toLowerCase(Locale.ROOT));
        if (s.waitingToPlay()) request.addResult("waitingToPlay", 1);

        if (s.song() != null) {
            PlayerStatus.Song song = s.song();
            if (song.remote()) {
                request.addResult("remote", 1);
                request.addResult("current_title", song.currentTitle());
            }
            request.addResult("time", song.time());
            // This is just here for backward compatibility with older SBC firmware
            request.addResult("rate", 1);
            if (song.duration() > 0) request.addResult("duration", song.duration());
            if (song.canSeek()) request.addResult("can_seek", 1);
        }

        if (s.sleep() != null) {
            request.addResult("sleep", s.sleep().minutes() * 60);
            request.addResult("will_sleep_in", s.sleep().secondsLeft());
        }

        PlayerStatus.Mixer mixer = s.mixer();
        if (mixer.volumeControl()) request.addResult("mixer volume", mixer.volume() != null ? mixer.volume() : 0);
        if (mixer.adjustsBass()) request.addResult("mixer bass", mixer.bass());
        if (mixer.adjustsTreble()) request.addResult("mixer treble", mixer.treble());
        if (mixer.adjustsPitch()) request.addResult("mixer pitch", mixer.pitch());

        request.addResult("playlist repeat", s.repeat());
        request.addResult("playlist shuffle", s.shuffle());
        // Backwards compatibility - now obsolete
        request.addResult("playlist mode", "off");

        // Perl keeps seq_no as the string received in the command
        if (s.sequenceNumber() != null) request.addResult("seq_no", String.valueOf(s.sequenceNumber()));

        if (s.savedPlaylist() != null) {
            request.addResult("playlist_id", s.savedPlaylist().id());
            request.addResult("playlist_name", s.savedPlaylist().title());
            request.addResult("playlist_modified", s.savedPlaylist().modified() ? 1 : 0);
        }

        if (s.playlistTracks() > 0) {
            request.addResult("playlist_cur_index", s.currentIndex());
            request.addResult("playlist_timestamp", s.playlistTimestamp());
        }
        request.addResult("playlist_tracks", s.playlistTracks());

        // send client pref for digital volume control
        if (s.digitalVolumeControl() != null) request.addResult("digital_volume_control", s.digitalVolumeControl());
    }

    /**
     * Perl: statusQuery from "if ($songCount > 0)" without menu mode — the playlist_loop (tags DD: only the playlist
     * duration) and remoteMeta. The item_loop of menu mode is in {@link JiveStatus}. The playlist index is a number, as
     * playlist_cur_index ({@link #addStatus}).
     */
    public void addPlaylistLoop(Request request, PlayerStatus status, Playback playback) {
        int songCount = status.playlistTracks();
        if (songCount == 0) return;
        int playlistCurIndex = status.currentIndex();

        // get the other parameters
        String tags = PerlUtils.isTrue(request.getParam("tags")) ? request.getParam("tags") : "";
        Object index    = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");

        String loop = "playlist_loop";
        boolean totalOnly = false;

        // DD - total playtime for the current playlist, nothing else returned
        if (tags.contains("DD")) {
            totalOnly = true;
            tags = "d";
            index = 0;
            quantity = songCount;
        }
        // Perl: $tags = 'gald' if !defined $tags; — never applies, $tags is '' at least

        // we can return playlist data.
        // which mode are we in?
        boolean modecurrent = index != null && "-".equals(String.valueOf(index));

        if (!totalOnly) tags = addRemoteMeta(request, playback, playlistCurIndex, tags);

        // if repeat is 1 (song) and modecurrent, then show the current song
        if (modecurrent && status.repeat() == 1 && PerlUtils.isTrue(quantity) && !totalOnly) {
            // Perl: 'playlist index', $playlist_cur_index
            addEntry(request, loop, 0, playback, playlistCurIndex, tags, playlistCurIndex,
                    songData(playback, List.of(playlistCurIndex), tags));
            return;
        }

        Request.Normalized n = modecurrent
                ? request.normalize(playlistCurIndex, quantity, songCount)
                : request.normalize(index, quantity, songCount);
        if (!n.valid()) return;

        int count = 0;
        int start = n.startIndex();

        // the entries of the range: library tracks get their data from the library, remote entries
        // are used directly (Perl: _songData of the RemoteTrack object)
        List<Integer> positions = new ArrayList<>();
        for (int pos = start; pos <= n.end() && pos < songCount; pos++) {
            if (playback.item(pos) instanceof RemoteEntry || playback.track(pos, true) != null) positions.add(pos);
        }

        // get hash of tagged data for all tracks
        Map<Long, TrackList.Track> songData = songData(playback, positions, tags);

        // Slice and map playlist to get only the requested IDs
        double totalDuration = 0;

        for (int idx : positions) {
            if (playback.item(idx) instanceof RemoteEntry remote) {
                if (totalOnly) {
                    totalDuration += remote.duration();
                } else {
                    trackTags.add(request, loop, count, trackTags.remoteSongData(remote, tags), "playlist index", idx);
                }
                count++;
                continue;
            }
            Track t = playback.track(idx, true);
            TrackList.Track data = songData.get(t.getId());

            // 17352 - when the db is not fully populated yet, and a stored player playlist
            // references a track not in the db yet, we can fail; a remote track has no data of the library
            if (data == null || Boolean.TRUE.equals(t.getRemote())) continue;

            if (totalOnly) {
                // Perl: the duration of the song data — its seconds, nothing without them
                if (data.row().secs() != null) totalDuration += data.row().secs();
            } else {
                trackTags.addSong(request, loop, count, data, tags, "playlist index", idx);
            }
            count++;
        }

        if (totalOnly) {
            request.addResult("playlist duration", totalDuration);
            return;
        }

        if (modecurrent && playback.canPredictFuture() && count < PerlUtils.toNumber(quantity)) {

            // wrap around the playlist...
            Request.Normalized w = request.normalize(0, (int) (PerlUtils.toNumber(quantity) - count), songCount);

            if (w.valid()) {
                List<Integer> wrapped = new ArrayList<>();
                for (int idx = w.startIndex(); idx <= w.end(); idx++) wrapped.add(idx);
                Map<Long, TrackList.Track> wrappedData = songData(playback, wrapped, tags);
                for (int idx : wrapped) {
                    addEntry(request, loop, count, playback, idx, tags, idx, wrappedData);
                    count++;
                }
            }
        }
    }

    /**
     * Perl: statusQuery — if the current entry is remote, include button remapping (tag B) and its data as
     * remoteMeta (SqueezePlay shows a station's Now Playing with it). Returns the tags with B for a remote entry.
     */
    public String addRemoteMeta(Request request, Playback playback, int playlistCurIndex, String tags) {
        if (!(playback.item(playlistCurIndex) instanceof RemoteEntry remote)) return tags;
        tags += "B";
        request.addResult("remoteMeta", trackTags.remoteSongData(remote, tags));
        return tags;
    }

    /** The data of the tracks at these positions of the queue, in one query; none for a remote entry */
    private Map<Long, TrackList.Track> songData(Playback playback, List<Integer> positions, String tags) {
        List<Long> trackIds = new ArrayList<>();
        for (int position : positions) {
            Track track = playback.track(position, true);
            if (!(playback.item(position) instanceof RemoteEntry) && track != null) trackIds.add(track.getId());
        }
        return trackTags.tracks(trackIds, tags);
    }

    /**
     * Perl: _addSong for an entry given as object (Slim::Player::Playlist::track): a library track from its data
     * (tag x only if remote, Perl: _songData), a remote entry from the queue
     */
    private void addEntry(Request request, String loop, int index, Playback playback, int position, String tags,
                          Object playlistIndex, Map<Long, TrackList.Track> songData) {
        if (playback.item(position) instanceof RemoteEntry remote) {
            trackTags.add(request, loop, index, trackTags.remoteSongData(remote, tags), "playlist index",
                    playlistIndex);
            return;
        }
        Track track = playback.track(position, true);
        TrackList.Track data = track != null ? songData.get(track.getId()) : null;
        if (data == null) return;
        trackTags.addSong(request, loop, index, data, TrackTags.objectTags(tags, track), "playlist index",
                playlistIndex);
    }

    /** Perl: Queries.pm playlistPlaylistsinfoQuery — the saved playlist loaded on the player */
    public void playlistsinfo(Request request) {
        Playback playback = request.getPlayer().playback().orElse(null);
        Track playlist = playback != null ? playback.loaded() : null;
        if (playlist != null) {
            request.addResult("id", playlist.getId());
            request.addResult("name", playlist.getTitle());
            request.addResult("modified", playback.modified() ? 1 : 0);
            request.addResult("url", playlist.getUrl());
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['mixer', entity, '?'] — Perl: the client pref (mute for muting), as the prefs file holds it: a string.
     * Perl: mixerQuery — stereoxl is dispatched but not accepted.
     */
    public void mixer(Request request) {
        String entity = request.getRequest(1);
        PlayerStatus.Mixer mixer = playerStatus(request).mixer();
        Object value = switch (entity) {
            case "volume" -> mixer.volume();
            case "muting" -> mixer.muted() != null ? (mixer.muted() ? 1 : 0) : null;
            case "bass" -> mixer.bass();
            case "treble" -> mixer.treble();
            case "pitch" -> mixer.pitch();
            default -> {
                request.setStatus(RequestStatus.BAD_DISPATCH);
                yield null;
            }
        };
        if (request.isStatusError()) return;
        request.addResult("_" + entity, value != null ? PerlUtils.stringify(value) : null);
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['playlist', entity, ('_index',) '?'] — Perl: playlistXQuery. repeat and shuffle as the prefs file holds them
     * (a string), index and tracks as numbers; name, url and modified of the loaded saved playlist; path, remote and
     * the song data (duration, artist, album, title, genre) of the entry at _index.
     */
    public void playlistX(Request request) {
        String entity = request.getRequest(1);
        PlayerStatus s = playerStatus(request);
        Playback playback = request.getPlayer().playback().orElse(null);
        Integer index = playback != null ? position(playback, request.getParam("_index")) : null;
        String key = "_" + entity;
        switch (entity) {
            case "repeat" -> request.addResult("_repeat", String.valueOf(s.repeat()));
            case "shuffle" -> request.addResult("_shuffle", String.valueOf(s.shuffle()));
            case "index", "jump" -> request.addResult(key, s.currentIndex());
            case "tracks" -> request.addResult("_tracks", s.playlistTracks());
            case "name" -> {
                if (s.savedPlaylist() != null) request.addResult(key, s.savedPlaylist().title());
            }
            case "url" -> request.addResult(key, playback != null && playback.loaded() != null
                    ? playback.loaded().getUrl() : null);
            case "modified" -> request.addResult(key, playback != null && playback.modified() ? 1 : 0);
            // Perl: url($client, $index) || 0
            case "path" -> request.addResult(key, index != null ? playback.item(index).url() : 0);
            case "remote" -> {
                if (index != null) request.addResult(key, playback.item(index).isRemote() ? 1 : 0);
            }
            default -> {
                if (index != null) {
                    Object value = songData(playback, index, "dalgN").get(entity);
                    if (value != null) request.addResult(key, value);
                }
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['title'|'artist'|'album'|'genre'|'duration'|'path'|'remote'|'current_title', '?'] — Perl: cursonginfoQuery,
     * of the entry that plays (or would play). Nothing for an empty play queue.
     */
    public void cursonginfo(Request request) {
        String method = request.getRequest(0);
        Playback playback = request.getPlayer().playback().orElse(null);
        if (playback != null && playback.count() > 0) {
            int index = playback.currentIndex();
            QueueItem item = playback.item(index);
            String key = "_" + method;
            switch (method) {
                case "path" -> request.addResult(key, item.url());
                case "remote" -> request.addResult(key, item.isRemote() ? 1 : 0);
                // Perl: getCurrentTitle — the stream's title for a remote entry, else the track as the player shows it
                case "current_title" -> request.addResult(key, playback.currentTitle(index));
                default -> {
                    Object value = songData(playback, index, "dalg").get(method);
                    if (value != null) request.addResult(key, value);
                }
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** ['connected', '?'] — Perl: connectedQuery */
    public void connected(Request request) {
        request.addResult("_connected", playerStatus(request).connected() ? 1 : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /** ['signalstrength', '?'] — Perl: signalstrengthQuery */
    public void signalstrength(Request request) {
        Integer strength = playerStatus(request).signalStrength();
        request.addResult("_signalstrength", strength != null ? strength : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /** ['sync', '?'] — Perl: syncQuery; without sync no player is synced ('-') */
    public void sync(Request request) {
        request.addResult("_sync", "-");
        request.setStatus(RequestStatus.DONE);
    }

    /** A position of the play queue given as a term, null if it is none or outside */
    private static Integer position(Playback playback, String term) {
        if (term == null || !term.matches("\\d+")) return null;
        int index = Integer.parseInt(term);
        return index < playback.count() ? index : null;
    }

    /** Perl: _songData of the entry at a position — a library track from the library, a remote entry as it is */
    private Map<String, Object> songData(Playback playback, int position, String tags) {
        if (playback.item(position) instanceof RemoteEntry remote) {
            return trackTags.remoteSongData(remote, tags);
        }
        Track track = playback.track(position, true);
        if (track == null) return Map.of();
        TrackList.Track data = trackTags.tracks(List.of(track.getId()), tags).get(track.getId());
        return data != null ? trackTags.songData(data, tags) : Map.of();
    }

    /** ['time', '?'] — Perl: Slim::Player::Source::songTime */
    public void time(Request request) {
        PlayerStatus s = playerStatus(request);
        request.addResult("_time", s.song() != null ? s.song().time() : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /** ['sleep', '?'] — Perl: sleepTime - now, at least 0 */
    public void sleep(Request request) {
        PlayerStatus s = playerStatus(request);
        request.addResult("_sleep", s.sleep() != null ? s.sleep().secondsLeft() : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /** ['name', '?'] */
    public void name(Request request) {
        request.addResult("_value", playerStatus(request).name());
        request.setStatus(RequestStatus.DONE);
    }

    /** ['power', '?'] — Perl: powerQuery, the power state as 0/1 */
    public void power(Request request) {
        request.addResult("_power", playerStatus(request).power() ? 1 : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /** ['mode', '?'] — Perl: modeQuery, Slim::Player::Source::playmode (stop while the player is off) */
    public void mode(Request request) {
        request.addResult("_mode", playerStatus(request).mode().name().toLowerCase(Locale.ROOT));
        request.setStatus(RequestStatus.DONE);
    }
}
