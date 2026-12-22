package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;

import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.PlaylistFiles;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The saved playlists of the library: playlist files (.m3u) in the playlist folder with their tracks in the database.
 * Save a play queue, create, edit, delete and rename (Perl: Slim::Control::Commands playlistSaveCommand,
 * playlistsNewCommand, playlistsEditCommand, playlistsDeleteCommand, _wipePlaylist, playlistsRenameCommand;
 * Slim::Player::Playlist scheduleWriteOfPlaylist, removePlaylistFromDisk). A deleted or renamed playlist is published
 * as a {@link LibraryEvent}; the players that have it loaded follow in their mailboxes (core.player LoadedPlaylists).
 * Popups are up to the adapters.
 */
@Service
public class SavedPlaylists {

    private static final Logger LOGGER = LoggerFactory.getLogger(SavedPlaylists.class);

    private final TrackService trackService;
    private final PlaylistService playlistService;
    private final SavedPlaylistPosition savedPlaylistPosition;
    private final LibraryFolders libraryFolders;
    private final PlaylistFiles playlistFiles;
    private final Translations translations;
    private final ApplicationEventPublisher events;
    private final SortText sortText;

    public SavedPlaylists(TrackService trackService, PlaylistService playlistService,
                          SavedPlaylistPosition savedPlaylistPosition, LibraryFolders libraryFolders,
                          PlaylistFiles playlistFiles, Translations translations, ApplicationEventPublisher events,
                          SortText sortText) {
        this.events = events;
        this.sortText = sortText;
        this.translations = translations;
        this.trackService = trackService;
        this.playlistService = playlistService;
        this.savedPlaylistPosition = savedPlaylistPosition;
        this.libraryFolders = libraryFolders;
        this.playlistFiles = playlistFiles;
    }

    /** A saved playlist and whether its file could be written */
    public record Saved(Track playlist, boolean written) {
    }

    /** A new playlist, or the one of that name that exists already (nothing created) */
    public record Created(Track playlist, Long existingId) {
    }

    /** A renamed playlist (null for a dry run), the id of a playlist of the new name, whether the file was written */
    public record Renamed(Track playlist, Long existingId, boolean written) {
    }

    /** An edit of the tracks of a saved playlist (positions from 0) */
    public sealed interface Edit {
        record Delete(int position) implements Edit { }
        record Up(int position) implements Edit { }
        record Down(int position) implements Edit { }
        record Move(int from, int to) implements Edit { }
        /** a track by URL, if it is not in the playlist yet, with the title if given */
        record Add(String url, String title) implements Edit { }
    }

    /** The playlist folder, null if none is set (nothing can be saved then) */
    public String playlistDir() {
        return libraryFolders.playlistDir();
    }

    public Optional<Track> find(long id) {
        return playlistService.find(id);
    }

    /**
     * Perl: playlistSaveCommand — the play queue as the playlist of this title (the name cleaned up for a file name),
     * written with #CURTRACK of the playing entry.
     *
     * @param tracks the play queue's tracks in the order to save
     */
    @Transactional
    public Saved save(String title, List<Track> tracks, int playingIndex) {
        String playlistDir = playlistDir();
        if (playlistDir == null) return new Saved(null, false);
        String titlesort = sortText.ignoreCaseArticles(title);

        title = cleanupFilename(title);

        Track playlistObj = trackService.updateOrCreatePlaylist(
                FileUrls.fileURLFromPath(Path.of(playlistDir, title + ".m3u")), title, "ssp");

        // Perl: titlesearch gets the titlesort value
        playlistObj = trackService.setSortAndSearch(playlistObj, titlesort, titlesort);
        playlistService.setTracks(playlistObj, tracks);

        return new Saved(playlistObj, write(playlistObj, playingIndex));
    }

    /** Perl: playlistsNewCommand — an empty playlist of this name, unless one exists */
    @Transactional
    public Created create(String name) {
        String playlistDir = playlistDir();
        if (playlistDir == null) return new Created(null, null);
        String title = cleanupFilename(name != null ? name : "");
        String titlesort = sortText.ignoreCaseArticles(title);

        // create the playlist URL
        String newUrl = FileUrls.fileURLFromPath(Path.of(playlistDir, title + ".m3u"));

        TrackItem existingPlaylist = trackService.findTrack(newUrl);
        if (existingPlaylist != null) {
            // the name already exists!
            return new Created(null, existingPlaylist.id());
        }

        Track playlistObj = trackService.updateOrCreatePlaylist(newUrl, title, "ssp");
        playlistObj = trackService.setSortAndSearch(playlistObj, titlesort, null);
        write(playlistObj, 0);
        return new Created(playlistObj, null);
    }

    /**
     * Perl: playlistZapCommand — the entry of this URL (a track or a stream) appended to the playlist of this title,
     * which is created if there is none, and its file written with #CURTRACK; nothing without a playlist folder
     */
    @Transactional
    public void append(String title, String url, int curTrack) {
        if (playlistDir() == null) return;
        LibraryItem entry = trackService.updateOrCreate(url);
        if (entry == null) {
            LOGGER.warn("no track for {}, not appended to {}", url, title);
            return;
        }
        Track playlistObj = trackService.updateOrCreatePlaylist(
                FileUrls.fileURLFromPath(Path.of(playlistDir(), title + ".m3u")), title, "ssp");
        List<LibraryItem> items = new ArrayList<>(playlistService.tracks(playlistObj));
        items.add(entry);
        playlistService.setTracks(playlistObj, items);
        write(playlistObj, curTrack);
    }

    /**
     * Perl: playlistsEditCommand — changes the tracks and writes the file of a playlist of the server (ssp).
     * Unlike Perl: an added URL without a track leaves the playlist unchanged (Perl dies on it), and #CURTRACK stays at
     * its track (the LMS 8.3.0 drops it; as in the LMS 9.2, #1761).
     */
    @Transactional
    public void edit(Track playlist, Edit edit) {
        List<LibraryItem> items = new ArrayList<>(playlistService.tracks(playlist));
        boolean changed = false;

        // Once we move to using DBIx::Class::Ordered, most of this code can go away.
        switch (edit) {
            case Edit.Delete d -> {
                // Unlike Perl: Perl's splice beyond the end removes nothing (with a warning)
                if (d.position() >= 0 && d.position() < items.size()) items.remove(d.position());
                changed = true;
            }
            case Edit.Up u -> {
                // Up function - Move entry up in list
                int pos = u.position();
                if (pos > 0 && pos < items.size()) {
                    items.set(pos, items.set(pos - 1, items.get(pos)));
                    changed = true;
                }
            }
            case Edit.Down d -> {
                // Down function - Move entry down in list
                int pos = d.position();
                if (pos >= 0 && pos < items.size() - 1) {
                    items.set(pos, items.set(pos + 1, items.get(pos)));
                    changed = true;
                }
            }
            case Edit.Move m -> {
                int pos = m.from(), to = m.to();
                if (pos != to && pos >= 0 && pos < items.size() && to >= 0 && to < items.size()) {
                    // extract the item to be moved and put it in front of the one at the new position
                    LibraryItem item = items.remove(pos);
                    items.add(to, item);
                    changed = true;
                }
            }
            case Edit.Add a -> {
                if (a.url() == null || a.url().isEmpty()) break;
                LibraryItem playlistTrack = trackService.updateOrCreate(a.url());
                if (playlistTrack == null) {
                    LOGGER.warn("playlists edit add: no track for {}", a.url());
                    return;
                }
                // Add function - Add entry it not already in list
                boolean found = items.stream().anyMatch(item -> Objects.equals(item.id(), playlistTrack.id()));
                if (!found) items.add(playlistTrack);
                if (a.title() != null && !a.title().isEmpty()) trackService.setTitle(playlistTrack, a.title());
                changed = true;
            }
        }

        if (changed) {
            LOGGER.info("Playlist has changed via editing - saving new list of tracks.");
            playlistService.setTracks(playlist, items);
            if ("ssp".equals(playlist.getContent_type())) {
                LOGGER.info("Writing out playlist to disk..");
                int position = positionAfter(edit, savedPlaylistPosition.read(playlist));
                playlistFiles.writeList(items, playlist.getUrl(), Math.clamp(position, 0, Math.max(0, items.size() - 1)));
            }
            // an entry added at the end moves none
            if (!(edit instanceof Edit.Add)) {
                events.publishEvent(new LibraryEvent.SavedPlaylistReordered(playlist.getId()));
            }
        }
    }

    /** Where the entry at the position is after the edit; of a deleted entry the one that takes its place */
    private static int positionAfter(Edit edit, int position) {
        return switch (edit) {
            case Edit.Delete d -> d.position() >= 0 && d.position() < position ? position - 1 : position;
            case Edit.Up u -> positionAfterMove(u.position(), u.position() - 1, position);
            case Edit.Down d -> positionAfterMove(d.position(), d.position() + 1, position);
            case Edit.Move m -> positionAfterMove(m.from(), m.to(), position);
            case Edit.Add a -> position;
        };
    }

    private static int positionAfterMove(int from, int to, int position) {
        if (position == from) return to;
        if (from < position && to >= position) return position - 1;
        if (from > position && to <= position) return position + 1;
        return position;
    }

    /**
     * Perl: playlistsDeleteCommand, _wipePlaylist — removes the file, the tracks of the playlist and the playlist; the
     * players that have it loaded forget it
     */
    @Transactional
    public boolean delete(Track playlistObj) {
        if (playlistObj == null || !PlaylistService.isPlaylist(playlistObj)) {
            LOGGER.error("PlaylistObj not right for this sub: {}", playlistObj);
            return false;
        }

        long id = playlistObj.getId();
        events.publishEvent(new LibraryEvent.SavedPlaylistDeleted(id));

        removeFromDisk(playlistObj);

        // Do a fast delete, and then commit it.
        playlistService.setTracks(playlistObj, List.of());
        trackService.delete(playlistObj);
        return true;
    }

    /**
     * Perl: playlistsRenameCommand — renames the playlist and its file, keeping #CURTRACK; a playlist of the new name
     * is deleted. The players that have it loaded pick up the new name. A dry run only tells whether one exists.
     */
    @Transactional
    public Renamed rename(Track playlistObj, String newName, boolean dryRun) {
        newName = cleanupFilename(newName);

        String playlistDir = playlistDir();
        String newUrl = FileUrls.fileURLFromPath(Path.of(playlistDir != null ? playlistDir : "", newName + ".m3u"));

        TrackItem existingPlaylist = trackService.findTrack(newUrl);
        Long existingId = existingPlaylist != null ? existingPlaylist.id() : null;
        if (dryRun) return new Renamed(null, existingId, true);

        if (existingId != null && !existingId.equals(playlistObj.getId())) {
            playlistService.find(existingId).ifPresent(this::delete);
        }

        int index = savedPlaylistPosition.read(playlistObj);

        removeFromDisk(playlistObj);
        playlistObj = trackService.renamePlaylist(playlistObj, newUrl, newName);
        // tell clients to pick up the new name
        events.publishEvent(new LibraryEvent.SavedPlaylistRenamed(playlistObj));

        boolean written = playlistFiles.writeM3u(playlistService.tracks(playlistObj), playlistObj.path(),
                Optional.of(index)).isPresent();
        // TODO Perl: plugin hook Slim::Utils::Scanner::API onNewPlaylistHandler is not ported
        return new Renamed(playlistObj, existingId, written);
    }

    /** The tracks of a saved playlist (library tracks and remote entries) */
    public List<LibraryItem> tracks(Track playlist) {
        return playlistService.tracks(playlist);
    }

    /**
     * Whether the playlist has the name of an untitled one: its file is not written, and a play queue saved as it
     * does not become the loaded playlist (Perl: scheduleWriteOfPlaylist, playlistSaveCommand —
     * $playlistObj->title ne $client->string('UNTITLED'))
     */
    public boolean untitled(Track playlist) {
        return translations.serverLookup("UNTITLED").equals(playlist.getTitle());
    }

    /** Perl: scheduleWriteOfPlaylist — the file with its tracks and #CURTRACK; null if it was not written */
    private boolean write(Track playlistObj, int curTrack) {
        // Perl: return 0 — nothing to write counts as written
        if (playlistObj == null || playlistDir() == null) return true;

        if (untitled(playlistObj)) {
            LOGGER.warn("Not writing out untitled playlist.");
            return true;
        }

        return playlistFiles.writeM3u(playlistService.tracks(playlistObj), playlistObj.path(),
                Optional.of(curTrack)).isPresent();
    }

    /** Perl: removePlaylistFromDisk — delete the playlist file */
    private void removeFromDisk(Track playlistObj) {
        String path = playlistObj.path();
        if (path != null && playlistFiles.delete(Path.of(path))) return;
        String playlistDir = playlistDir();
        if (playlistDir != null) playlistFiles.delete(Path.of(playlistDir, playlistObj.getTitle() + ".m3u"));
    }

    /**
     * Perl: Slim::Utils::Misc::cleanupFilename($filename) — tr|:\x00-\x1f\/\\| |s; s/^\.//
     * (every run of ':', control characters, '/' and '\' becomes one space, a leading dot is removed)
     */
    private static String cleanupFilename(String filename) {
        if (filename == null) return null;
        filename = filename.replaceAll("[:\\x00-\\x1f/\\\\]+", " ");
        return filename.startsWith(".") ? filename.substring(1) : filename;
    }
}
