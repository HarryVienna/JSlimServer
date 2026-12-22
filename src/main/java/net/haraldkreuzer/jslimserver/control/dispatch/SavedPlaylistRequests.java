package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylists;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylists.Edit;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.library.LibraryScan;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The LMS forms of the saved playlists: playlist save, playlists new|edit|delete|rename (Perl: Slim::Control::Commands
 * playlistSaveCommand, playlistsNewCommand, playlistsEditCommand, playlistsDeleteCommand, playlistsRenameCommand —
 * the parameters, results and popups; the library part is {@link SavedPlaylists}). The playlist loaded on a player
 * (currentPlaylist, shown as playlist_name in status) is kept by its Playback: the core sets it, MarkSaved through
 * {@link PlayerControl} for the player of the request, core.player LoadedPlaylists for a deleted or renamed one.
 */
@Component
public class SavedPlaylistRequests implements CommandRegistrar {

    private final SavedPlaylists savedPlaylists;
    private final LibraryScan libraryScan;
    private final RequestCommands commands;
    private final Translations translations;

    public SavedPlaylistRequests(SavedPlaylists savedPlaylists, LibraryScan libraryScan,
                                 RequestCommands commands, Translations translations) {
        this.translations = translations;
        this.savedPlaylists = savedPlaylists;
        this.libraryScan = libraryScan;
        this.commands = commands;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("playlist", "save", "_title"), 1, 0, 1, this::save);
        registry.addDispatch(List.of("playlists", "edit"), 0, 0, 1, this::edit);
        registry.addDispatch(List.of("playlists", "delete"), 0, 0, 1, this::delete);
        registry.addDispatch(List.of("playlists", "new"), 0, 0, 1, this::create);
        registry.addDispatch(List.of("playlists", "rename"), 0, 0, 1, this::rename);
        registry.addDispatch(List.of("jiveplaylists", "_cmd"), 1, 0, 1, this::jivePlaylistsCommand);
    }

    /** ['playlist', 'save', _title] — Perl: playlistSaveCommand */
    public void save(Request request) {
        // can't do much without playlistdir!
        if (savedPlaylists.playlistDir() == null) {
            request.setStatus(RequestStatus.BAD_LOGITECH_MEDIA_SERVER_CONFIG);
            return;
        }

        if (libraryScan.scanning()) {
            request.addResult("writeError", 1);
            request.setStatus(RequestStatus.DONE);
            return;
        }

        // get the parameters
        Player client = request.getPlayer();
        String title = request.getParam("_title");
        boolean silent = PerlUtils.isTrue(request.getParam("silent"));

        Playback playback = client.playback().orElse(null);
        SavedPlaylists.Saved saved = savedPlaylists.save(title, playback.tracksToSave(), playback.playingSongIndex());
        Track playlistObj = saved.playlist();

        if (!saved.written()) request.addResult("writeError", 1);

        request.addResult("__playlist_id", playlistObj.getId());

        commands.execute(request, new PlayerCommand.MarkSaved(playlistObj, false));

        if (!silent) {
            Display.showBriefly(client, DisplayParts.ofPopup(new Popup.Play(
                    List.of(translations.text("SAVED_THIS_PLAYLIST_AS", playlistObj.getTitle())))), 0);
        }

        request.setStatus(RequestStatus.DONE);
    }

    /** ['playlists', 'new'] name:… — Perl: playlistsNewCommand */
    public void create(Request request) {
        // can't do much without playlistdir!
        if (savedPlaylists.playlistDir() == null) {
            request.setStatus(RequestStatus.BAD_LOGITECH_MEDIA_SERVER_CONFIG);
            return;
        }

        SavedPlaylists.Created created = savedPlaylists.create(request.getParam("name"));
        if (created.existingId() != null) {
            // the name already exists!
            request.addResult("overwritten_playlist_id", created.existingId());
        } else {
            request.addResult("playlist_id", created.playlist().getId());
        }

        request.setStatus(RequestStatus.DONE);
    }

    /** ['playlists', 'edit'] playlist_id:… cmd:up|down|delete|add|move index:… toindex:… url:… title:… */
    public void edit(Request request) {
        // get the parameters
        String playlistId = request.getParam("playlist_id");
        String cmd = request.getParam("cmd");
        String itemPos = request.getParam("index");
        String newPos = request.getParam("toindex");

        if (cmd == null || !List.of("up", "down", "delete", "add", "move").contains(cmd)
                || !PerlUtils.isTrue(playlistId)
                || (itemPos == null && !cmd.equals("add"))
                || (newPos == null && cmd.equals("move"))) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        // transform the playlist id in a playlist obj
        Track playlist = PerlUtils.id(playlistId).flatMap(savedPlaylists::find).orElse(null);
        if (playlist == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        int pos = itemPos != null ? (int) PerlUtils.toNumber(itemPos) : 0;
        Edit edit = switch (cmd) {
            case "delete" -> new Edit.Delete(pos);
            case "up" -> new Edit.Up(pos);
            case "down" -> new Edit.Down(pos);
            case "move" -> new Edit.Move(pos, (int) PerlUtils.toNumber(newPos));
            default -> new Edit.Add(request.getParam("url"), request.getParam("title"));
        };
        savedPlaylists.edit(playlist, edit);

        request.setStatus(RequestStatus.DONE);
    }

    /** ['playlists', 'delete'] playlist_id:… — Perl: playlistsDeleteCommand */
    public void delete(Request request) {
        String playlistId = request.getParam("playlist_id");
        Track playlistObj = PerlUtils.isTrue(playlistId)
                ? PerlUtils.id(playlistId).flatMap(savedPlaylists::find).orElse(null) : null;

        if (playlistObj == null || !PlaylistService.isPlaylist(playlistObj)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        // show feedback if this action came from jive cometd session
        if (request.getSource() != null && request.getSource().matches(".*/slim/request.*") && request.getPlayer() != null) {
            Display.showBriefly(request.getPlayer(), DisplayParts.ofPopup(new Popup.Text(
                    List.of(translations.text("JIVE_DELETE_PLAYLIST").formatted(playlistObj.getTitle())))), 0);
        }

        savedPlaylists.delete(playlistObj);

        request.setStatus(RequestStatus.DONE);
    }

    /** ['playlists', 'rename'] playlist_id:… newname:… dry_run:… — Perl: playlistsRenameCommand */
    public void rename(Request request) {
        String playlistId = request.getParam("playlist_id");
        String newName = request.getParam("newname");
        boolean dryRun = PerlUtils.isTrue(request.getParam("dry_run"));

        if (!PerlUtils.isTrue(playlistId) || !PerlUtils.isTrue(newName)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        // transform the playlist id in a playlist obj
        Track playlistObj = PerlUtils.id(playlistId).flatMap(savedPlaylists::find).orElse(null);
        if (playlistObj == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        SavedPlaylists.Renamed renamed = savedPlaylists.rename(playlistObj, newName, dryRun);
        if (renamed.existingId() != null) request.addResult("overwritten_playlist_id", renamed.existingId());

        if (!dryRun) {
            // check whether we're saving the current player's track queue as a playlist
            if (request.getPlayer() != null) {
                commands.execute(request, new PlayerCommand.MarkSaved(renamed.playlist(), true));
            }

            if (!renamed.written()) request.addResult("writeError", 1);
        }

        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['jiveplaylists', _cmd] — Perl: Jive.pm jivePlaylistsCommand: [jiveplaylists delete playlist_id:… title:… url:…]
     * asks back: cancel, or delete the playlist (playlists delete)
     */
    public void jivePlaylistsCommand(Request request) {
        String command = request.getParam("_cmd");
        if (command == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String title = request.getParam("title");

        Map<String, Object> cancel = new LinkedHashMap<>();
        cancel.put("text", translations.lookup("CANCEL"));
        cancel.put("actions", map("go", map("player", 0, "cmd", List.of("jiveblankcommand"))));
        cancel.put("nextWindow", "parent");

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("playlist_id", request.getParams().get("playlist_id"));
        params.put("title", title);
        params.put("url", request.getParam("url"));
        Map<String, Object> action = new LinkedHashMap<>();
        // Perl: $client->string(uc $cmd) . ' ' . $title
        action.put("text", translations.lookup(command.toUpperCase(Locale.ROOT)) + " " + title);
        action.put("actions", map("go", map("player", 0, "cmd", List.of("playlists", "delete"), "params", params)));
        action.put("nextWindow", "grandparent");

        request.addResult("offset", 0);
        request.addResult("count", 2);
        request.addResult("item_loop", List.of(cancel, action));
        request.setStatus(RequestStatus.DONE);
    }

    /** Builds an insertion-ordered map from key/value pairs (a Perl hash literal) */
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
