package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.LibraryNames;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.queue.LibraryPlayback;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.Shuffles;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.control.dispatch.QueueItemResolver.Found;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.queue.SearchShuffle;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The LMS forms of loading, adding and inserting (group B2): playlistcontrol, playlist loadtracks/addtracks/…
 * and playlist play/load/add/insert … with an item. Their parameters are resolved to queue entries
 * ({@link QueueItemResolver}) and become a {@link PlayerCommand} for the core; here are also the Jive popups, the
 * results and the LMS notifications (Perl: Slim::Control::Commands playlistcontrolCommand, playlistXtracksCommand,
 * playlistXitemCommand — the parameter handling; the logic is in {@link PlayerControl}).
 */
@Component
public class PlaylistRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaylistRequests.class);

    private static final Random RANDOM = new Random();

    private final RequestCommands commands;
    private final QueueItemResolver resolver;
    private final LibraryPlayback libraryPlayback;
    private final LibraryNames names;
    private final SearchShuffle searchShuffle;
    private final LibraryScan libraryScan;
    private final RequestNotifier notifier;
    private final UrlItems urlItems;
    private final Translations translations;
    private final PlaylistPopups popups;

    public PlaylistRequests(RequestCommands commands, QueueItemResolver resolver, UrlItems urlItems,
                            LibraryPlayback libraryPlayback, LibraryNames names, SearchShuffle searchShuffle,
                            LibraryScan libraryScan, RequestNotifier notifier, Translations translations,
                            PlaylistPopups popups) {
        this.popups = popups;
        this.translations = translations;
        this.commands = commands;
        this.resolver = resolver;
        this.urlItems = urlItems;
        this.libraryPlayback = libraryPlayback;
        this.names = names;
        this.searchShuffle = searchShuffle;
        this.libraryScan = libraryScan;
        this.notifier = notifier;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("playlist", "add", "_item", "_title"), 1, 0, 0, this::playlistItem);
        registry.addDispatch(List.of("playlist", "append", "_item", "_title"), 1, 0, 0, this::playlistItem);
        registry.addDispatch(List.of("playlist", "insert", "_item", "_title"), 1, 0, 0, this::playlistItem);
        registry.addDispatch(List.of("playlist", "insertlist", "_item"), 1, 0, 0, this::playlistItem);
        registry.addDispatch(List.of("playlist", "load", "_item"), 1, 0, 1, this::playlistItem);
        registry.addDispatch(List.of("playlist", "play", "_item", "_title", "_fadein"), 1, 0, 0, this::playlistItem);
        registry.addDispatch(List.of("playlist", "resume", "_item"), 1, 0, 1, this::playlistItem);
        registry.addDispatch(List.of("playlist", "addtracks", "_what", "_listref"), 1, 0, 0, this::playlistTracks);
        registry.addDispatch(List.of("playlist", "deletetracks", "_what", "_listref"), 1, 0, 0, this::playlistTracks);
        registry.addDispatch(List.of("playlist", "inserttracks", "_what", "_listref"), 1, 0, 0, this::playlistTracks);
        registry.addDispatch(List.of("playlist", "loadtracks", "_what", "_listref", "_fadein", "_index"), 1, 0, 0, this::playlistTracks);
        registry.addDispatch(List.of("playlist", "playtracks", "_what", "_listref", "_fadein", "_index"), 1, 0, 0, this::playlistTracks);
        registry.addDispatch(List.of("playlistcontrol"), 1, 0, 1, this::playlistcontrol);
        for (String cmd : List.of("addalbum", "deletealbum", "insertalbum", "loadalbum", "playalbum"))
            registry.addDispatch(List.of("playlist", cmd, "_genre", "_artist", "_album", "_title"), 1, 0, 0, this::playlistXalbum);
        registry.addDispatch(List.of("playlist", "deleteitem", "_item"), 1, 0, 0, this::playlistDeleteitem);
    }

    /** What a command does with the found tracks — Perl: $load, $add, $insert, $delete */
    private enum Change {
        LOAD, ADD, INSERT, DELETE;

        /** load/play…, add…, insert…, delete… (playlistcontrol cmd: and playlist …tracks) */
        static Change of(String cmd) {
            if (cmd.startsWith("load") || cmd.startsWith("play")) return LOAD;
            if (cmd.startsWith("add")) return ADD;
            if (cmd.startsWith("insert")) return INSERT;
            return DELETE;
        }
    }

    // -------------------------------------------------------------------------
    // playlistcontrol
    // -------------------------------------------------------------------------

    /**
     * Perl: playlistcontrolCommand — ['playlistcontrol', cmd:load|insert|add|delete, …] with folder_id,
     * playlist_name/playlist_id, track_id or genre_id/artist_id/album_id/year (a search).
     */
    public void playlistcontrol(Request request) {
        Player client    = request.getPlayer();
        String cmd       = request.getParam("cmd");
        Object jumpIndex = request.getParams().get("play_index");

        if (libraryScan.scanning()) {
            request.addResult("rescan", "1");
        }

        if (cmd == null || !List.of("load", "insert", "add", "delete").contains(cmd)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        Change change = Change.of(cmd);

        // shortcut to playlist $cmd url if given a folder_id...
        // the acrobatics it does are too risky to replicate
        String folderId = request.getParam("folder_id");
        if (folderId != null) {

            // unfortunately playlist delete is not supported
            if (change == Change.DELETE) {
                request.setStatus(RequestStatus.BAD_PARAMS);
                return;
            }

            LibraryItem folder = libraryPlayback.folder((long) PerlUtils.toNumber(folderId)).orElse(null);

            // make sure it's a folder
            if (folder == null) {
                request.setStatus(RequestStatus.BAD_PARAMS);
                return;
            }

            if (change != Change.LOAD) {
                String token = change == Change.ADD ? "JIVE_POPUP_ADDING_TO_PLAYLIST" : "JIVE_POPUP_ADDING_TO_PLAY_NEXT";
                popup(client, translations.text(token, folder.title()));
            }

            // Perl: executeRequest(['playlist', $cmd, $folder->url, 'play_index:…'])
            item(request, cmd, folder.url(), null,
                    change == Change.LOAD && PerlUtils.isTrue(jumpIndex) ? jumpIndex : null, false, null);

            request.addResult("count", 1);
            request.setStatus(RequestStatus.DONE);
            return;
        }

        // find the songs
        LibraryPlayback.Resolved resolved = LibraryPlayback.Resolved.EMPTY;

        // info line and artwork to display if successful
        List<String> info = new ArrayList<>();
        // Perl: $album->artwork || 0 — the coverid of the album, "0" for one without (Perl sends the number 0, here
        // the text "0": SqueezePlay asks for the same image); null without a single album or track
        String artwork = null;

        // Bug: 2373 - allow the user to specify a playlist name
        String playlistName = request.getParam("playlist_name");
        String playlistIdParam = request.getParam("playlist_id");
        Long playlistId = PerlUtils.isTrue(playlistIdParam) ? PerlUtils.id(playlistIdParam).orElse(null) : null;

        String trackIdList = request.getParam("track_id");

        if (playlistName != null || playlistId != null) {
            LibraryPlayback.Resolved playlistResolved = libraryPlayback.resolve(
                    new LibraryPlayback.Target.SavedPlaylist(playlistId, playlistName));
            Track playlistObj = playlistResolved.savedPlaylist();

            if (playlistObj != null) {
                if (change != Change.DELETE) {
                    String token = switch (change) {
                        case ADD -> "JIVE_POPUP_ADDING_TO_PLAYLIST";
                        case INSERT -> "JIVE_POPUP_ADDING_TO_PLAY_NEXT";
                        default -> "JIVE_POPUP_NOW_PLAYING";
                    };
                    popup(client, translations.text(token, playlistObj.getTitle()));
                }

                // Perl: executeRequest(['playlist', $cmd . 'tracks', "playlist.id=$playlistId", undef, undef, $jumpIndex])
                changeQueueItems(request, change, playlistResolved.items(),
                        change == Change.LOAD ? integer(jumpIndex) : null,
                        change == Change.LOAD ? playlistObj : null, null);

                request.addResult("count", playlistResolved.tracks().size());
                request.setStatus(RequestStatus.DONE);
                return;
            }
        }

        if (trackIdList != null) {
            List<Long> trackIds = new ArrayList<>();
            for (String id : trackIdList.split(",")) PerlUtils.id(id).ifPresent(trackIds::add);
            resolved = libraryPlayback.resolve(new LibraryPlayback.Target.Tracks(trackIds));

            if (resolved.tracks().size() == 1 && resolved.tracks().getFirst() instanceof Track t && t.getAlbum() != null) {
                artwork = PerlUtils.isTrue(t.getAlbum().getArtwork()) ? t.getAlbum().getArtwork() : "0";
            }

        } else if (playlistName == null && playlistId == null) {

            // Perl: the parameters become search terms (_playlistXtracksCommand_parseSearchTerms); here the choice of
            // the library directly through LibraryPlayback
            LibrarySelection selection = LibrarySelection.ALL;

            String genreId = request.getParam("genre_id");
            if (genreId != null) {
                selection = selection.withGenres(Arrays.stream(genreId.split(","))
                        .map(id -> (long) PerlUtils.toNumber(id)).toList());
                List<Long> ids = new ArrayList<>();
                for (String id : genreId.split(",")) PerlUtils.id(id).ifPresent(ids::add);
                setInfo(info, 0, String.join(", ", names.genres(ids)));
            }

            String artistId = request.getParam("artist_id");
            if (artistId != null) {
                selection = selection.withArtist((long) PerlUtils.toNumber(artistId));
                PerlUtils.id(artistId).flatMap(names::artist).ifPresent(name -> setInfo(info, 0, name));
            }

            List<ContributorRole> roles = QueryParams.roles(request.getParam("role_id"));
            if (roles != null && !roles.isEmpty()) {
                selection = selection.withRoles(roles);
            }

            String albumId = request.getParam("album_id");
            if (albumId != null) {
                selection = selection.withAlbum((long) PerlUtils.toNumber(albumId));
                LibraryNames.AlbumCaption album = PerlUtils.id(albumId).flatMap(names::album).orElse(null);
                if (album != null) {
                    info.clear();
                    info.add(album.title());
                    // Perl: $album->contributors->first->name
                    info.add(album.artist());
                    artwork = PerlUtils.isTrue(album.artwork()) ? album.artwork() : "0";
                }
            }

            String year = request.getParam("year");
            if (year != null) {
                selection = selection.withYear((int) PerlUtils.toNumber(year));
                setInfo(info, 0, year);
            }

            // Perl: the form year_id is deprecated since 7.0
            String yearId = request.getParam("year_id");
            if (yearId != null) {
                selection = selection.withYear((int) PerlUtils.toNumber(yearId));
            }

            selection = selection.withOrder(LibraryPlayback.sortOrder(request.getParam("sort")));

            resolved = libraryPlayback.resolve(new LibraryPlayback.Target.Selection(selection));
        }

        List<TrackItem> tracks = resolved.tracks();

        // don't call Xtracks if we got no songs
        if (!tracks.isEmpty()) {

            if (change != Change.DELETE) {

                if (info.isEmpty() || !PerlUtils.isTrue(info.get(0))) {
                    setInfo(info, 0, tracks.get(0) instanceof Track t ? t.getTitle() : null);
                }

                // not to be shown for now playing, as we're pushing to now playing screen now and no need for showBriefly
                if (change != Change.LOAD) {
                    String string = translations.text(change == Change.ADD ? "JIVE_POPUP_ADDING" : "JIVE_POPUP_TO_PLAY_NEXT");
                    Display.showBriefly(client, DisplayParts.ofPopup(
                            new Popup.Added(string, info.get(0), Popup.Badge.PLAYLIST, artwork)), 0);
                }
            }

            // Perl: executeRequest(['playlist', $cmd . 'tracks', 'listRef', \@tracks, undef, $jumpIndex])
            changeQueueItems(request, change, resolved.items(), change == Change.LOAD ? integer(jumpIndex) : null,
                    null, null);

        } else if (change == Change.LOAD) {
            // Perl: if loading, first stop & clear everything
            commands.execute(request, new PlayerCommand.Clear());
        }

        request.addResult("count", tracks.size());
        request.setStatus(RequestStatus.DONE);
    }

    private static void setInfo(List<String> info, int i, String value) {
        while (info.size() <= i) info.add(null);
        info.set(i, value);
    }

    // -------------------------------------------------------------------------
    // playlist loadtracks/playtracks/addtracks/inserttracks/deletetracks
    // -------------------------------------------------------------------------

    /**
     * Perl: playlistXtracksCommand — ['playlist', 'loadtracks'|…, _what, _listref, _fadein, _index]: a search term list
     * ("album.id=5"), "listRef" with a list of tracks or "urllist" with comma separated URLs; a load fades in over
     * _fadein seconds.
     */
    public void playlistTracks(Request request) {
        Player client      = request.getPlayer();
        String cmd         = request.getRequest(1);              // p1
        Object what        = request.getParams().get("_what");   // p2
        Object listref     = request.getParams().get("_listref");// p3
        Object jumpToIndex = request.getParams().get("_index");  // p5, by default undef - see bug 2085

        if (what == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        Change change = Change.of(cmd);
        Playback playback = client.playback().orElse(null);

        // parse the param (Perl clears the playlist first if loading — the core's Load does it)
        List<TrackItem> tracks;
        Track savedPlaylist = null;
        String whatString = what instanceof String s ? s : null;

        if (whatString == null) {
            // Unlike Perl: Perl also takes a hash of search terms; only its playlistcontrol passed one, and that
            // chooses from the library directly here
            LOGGER.warn("playlist {}: a search as hash is not ported", cmd);
            tracks = new ArrayList<>();

        } else if (whatString.toLowerCase(Locale.ROOT).contains("urllist")) {
            tracks = resolver.urlList(listref);

        } else if (whatString.toLowerCase(Locale.ROOT).contains("listref")) {
            tracks = resolver.objects(resolver.listRef(whatString, listref));

        } else if (whatString.toLowerCase(Locale.ROOT).contains("searchref")) {
            // TODO Perl: _playlistXtracksCommand_parseSearchRef (a DBIx condition hash from the modes of a player's display)
            LOGGER.warn("playlist {}: searchRef is not ported", cmd);
            tracks = new ArrayList<>();

        } else {
            Found found = resolver.search(whatString);
            tracks = new ArrayList<>(found.tracks());
            // Perl: $client->currentPlaylist($playlist) if $cmd =~ /^(?:play|load)/
            if (change == Change.LOAD) savedPlaylist = found.playlist();
            if (!tracks.isEmpty() && found.shuffle().isPresent()) {
                tracks = searchShuffle.shuffled(tracks, found.shuffle().get());
            }
        }

        // the index of the first added entry: what was in the queue before (Perl: count - size)
        int firstAdded = change == Change.LOAD ? 0 : playback.count();

        changeQueue(request, change, tracks, change == Change.LOAD ? integer(jumpToIndex) : null, savedPlaylist,
                PlayerCommandRequests.fadeIn(request));

        if (change == Change.INSERT) {
            request.addResult("index", playback.streamingSongIndex() + 1);
        }
        if (change == Change.LOAD || change == Change.ADD) {
            request.addResult("index", firstAdded);  // does not mean much if shuffled
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: playlistXtracksCommand from "add or remove the found songs" on — the command for the core, and the
     * notifications of the LMS (_insert_done: playlist load_done).
     */
    private void changeQueue(Request request, Change change, List<TrackItem> tracks, Integer start,
                             Track savedPlaylist) {
        changeQueue(request, change, tracks, start, savedPlaylist, null);
    }

    private void changeQueue(Request request, Change change, List<TrackItem> tracks, Integer start,
                             Track savedPlaylist, Double fadeIn) {
        changeQueueItems(request, change, resolver.itemsOf(tracks), start, savedPlaylist, fadeIn);
    }

    /** @param fadeIn seconds a load fades in (Perl: _fadein of the jump), null if not */
    private void changeQueueItems(Request request, Change change, List<QueueItem> items, Integer start,
                                  Track savedPlaylist, Double fadeIn) {
        Player client = request.getPlayer();
        Origin origin = Origin.LIBRARY;
        PlayerCommand command = switch (change) {
            case LOAD -> new PlayerCommand.Load(items, start, savedPlaylist, false, origin, fadeIn);
            case ADD -> new PlayerCommand.Add(items, origin);
            case INSERT -> new PlayerCommand.Insert(items, origin);
            case DELETE -> new PlayerCommand.Remove(items);
        };
        commands.execute(request, command);

        if (change == Change.INSERT) notify(client, "load_done");
        if (change == Change.LOAD) notifyJump(client);
    }

    /**
     * Perl: playlistXalbumCommand — ['playlist', 'playalbum'|'loadalbum'|'addalbum'|'insertalbum'|'deletealbum',
     * _genre, _artist, _album, _title]: the tracks with these names, then as playlist …tracks.
     */
    public void playlistXalbum(Request request) {
        Player client = request.getPlayer();
        String cmd = request.getRequest(1);
        List<TrackItem> tracks = resolver.byNames(request.getParam("_genre"), request.getParam("_artist"),
                request.getParam("_album"), request.getParam("_title"));
        changeQueue(request, Change.of(cmd.replace("album", "tracks")), tracks, null, null);
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: playlistDeleteitemCommand — ['playlist', 'deleteitem', _item]: removes every entry of the play queue that
     * the item stands for (a song or stream, a saved playlist, a folder).
     */
    public void playlistDeleteitem(Request request) {
        String item = request.getParam("_item");
        if (!PerlUtils.isTrue(item)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        commands.execute(request, new PlayerCommand.Remove(urlItems.toRemove(item)));
        request.setStatus(RequestStatus.DONE);
    }

    // -------------------------------------------------------------------------
    // playlist play/load/resume/add/append/insert/insertlist with an item
    // -------------------------------------------------------------------------

    /**
     * Perl: playlistXitemCommand — ['playlist', 'play'|…, _item, _title, _fadein] with an item (URL or path of a song,
     * folder, playlist file or stream, or a list of them from XMLBrowser), tagged play_index, noplay, wipePlaylist; a
     * load fades in over _fadein seconds.
     */
    public void playlistItem(Request request) {
        Player client = request.getPlayer();
        String cmd    = request.getRequest(1);                // p1
        Object item   = request.getParams().get("_item");     // p2
        String title  = PerlUtils.isTrue(request.getParam("_title")) ? request.getParam("_title") : null;    // p3
        boolean noPlay = PerlUtils.isTrue(request.getParam("noplay"));  // optional tagged param, used for resuming playlist after preview

        if (item == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        if (PerlUtils.isTrue(request.getParam("wipePlaylist"))) {
            // TODO Perl: _wipePlaylist($playlistObj) — delete the saved playlist after loading it (SavedPlaylists.delete
            // could do it). Perl sends it only itself, when the alarm sound preview ends (playlistPreviewCommand); here
            // the preview restores a snapshot instead (core.alarm AlarmSoundPreview), no client is known to send it.
            LOGGER.warn("playlist {}: wipePlaylist is not ported", cmd);
        }

        String path = item(request, cmd, item, title, request.getParams().get("play_index"), noPlay,
                PlayerCommandRequests.fadeIn(request));

        // Perl: playlistXitemCommand_done — update the parameter item with the correct path
        // Not sure anyone depends on this behaviour...
        request.addParam("_item", path);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: playlistXitemCommand with _playlistXitem_load_done and _insert_done; returns the corrected path */
    private String item(Request request, String cmd, Object item, String title, Object jumpToIndex, boolean noPlay,
                        Double fadeIn) {
        Player client = request.getPlayer();
        LOGGER.info("cmd: {}, item: {}, title: {}", cmd, item, title);

        // If we're playing a list of URLs (from XMLBrowser), only work on the first item
        List<Object> list = null;
        if (item instanceof List<?> l) {

            list = new ArrayList<>(l);

            // If in shuffle mode, we need to shuffle the list of items as
            // soon as we get it
            if (client.playback().orElse(null).shuffle() == 1) {
                Shuffles.fisherYates(list, RANDOM);
            }

            item = list.isEmpty() ? null : list.remove(0);
        }

        String url = item instanceof Track t ? t.getUrl() : String.valueOf(item);

        // check whether url is potentially for some sort of db entry, if so pass to playlistXtracksCommand
        // (iTunes and MusicIP playlists are not planned: only db: URLs name something)
        if (DbUrls.isDbUrl(url.strip())) {
            List<QueueItem> tracks = urlItems.ofDbUrl(url.strip());
            if (!tracks.isEmpty()) {
                dbTracks(request, cmd, tracks, fadeIn);
                return url;
            }
        }

        // TODO Perl: if we have a single item, we might need to expand it to some list (protocol handler
        // explodePlaylist, eg. Spotify Album -> track list) — no Java handler has it

        boolean insert = cmd.matches("^(insert|insertlist)$");
        // the title names a stream (Perl: setTitle); the path as corrected
        UrlItems.Item found = urlItems.ofItem(url, title, insert);
        String path = found.path();

        boolean load = cmd.matches("^(play|load|resume)$");

        if (cmd.matches("^(play|load)$")) {
            if (jumpToIndex == null) jumpToIndex = 0;
        } else if (cmd.equals("resume")) {
            // TODO Perl: Slim::Formats::Playlists::M3U->readCurTrackForM3U($path) for an m3u — not ported
        }

        LOGGER.info("jumpToIndex: {}", jumpToIndex != null ? jumpToIndex : "undef");

        Origin origin = Origin.ITEM;

        if (insert) {

            commands.execute(request, new PlayerCommand.Insert(found.entries(), origin));

            // Perl: _insert_done
            notify(client, "load_done");

            if (cmd.equals("insert")) popups.insertingStream(client, path, title);

        } else {

            // Display some feedback for the player on remote URLs
            if (cmd.equals("add")) popups.addingStream(client, path, title);

            // what the item stands for, then the other entries of a list as the client gave them (URLs or library
            // objects)
            List<QueueItem> items = new ArrayList<>(found.entries());

            // If we are playing a list of URLs, add the other items now
            if (list != null) {
                items.addAll(resolver.toItems(list));
            }

            Integer start = integer(jumpToIndex);
            if (load) {
                commands.execute(request, new PlayerCommand.Load(items, start, null, noPlay, origin, fadeIn));
            } else {
                commands.execute(request, new PlayerCommand.Add(items, origin));
                if (start != null) commands.execute(request, new PlayerCommand.Jump(start, false, noPlay));
            }
            if (start != null) notifyJump(client);

            notify(client, "load_done");
        }

        LOGGER.debug("done.");
        return path;
    }

    /**
     * Perl: $client->execute(['playlist', $cmd . 'tracks', 'listRef', \@tracks, $fadeIn]) — play/load, add and insert;
     * resumetracks, appendtracks and insertlisttracks are no commands of the LMS, so nothing happens
     */
    private void dbTracks(Request request, String cmd, List<QueueItem> tracks, Double fadeIn) {
        Change change = switch (cmd) {
            case "play", "load" -> Change.LOAD;
            case "add" -> Change.ADD;
            case "insert" -> Change.INSERT;
            default -> null;
        };
        if (change == null) {
            LOGGER.debug("playlist {}tracks is no command", cmd);
            return;
        }
        changeQueueItems(request, change, tracks, null, null, fadeIn);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Perl: notifyFromArray($client, ['playlist', $what]) */
    private void notify(Player client, String what) {
        notifier.notify(client, Operation.of("playlist", what, false), null);
    }

    /**
     * Perl loads with $client->execute(['playlist', 'jump']), so its subscribers see 'playlist jump'; the core's Load
     * jumps itself, so it is notified here
     */
    private void notifyJump(Player client) {
        notify(client, "jump");
    }

    private void popup(Player client, String text) {
        Display.showBriefly(client, DisplayParts.ofPopup(new Popup.Play(List.of(text))), 0);
    }

    /** A Perl index given as number or string, null if missing or not a number */
    private static Integer integer(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                // not a number
            }
        }
        return null;
    }
}
