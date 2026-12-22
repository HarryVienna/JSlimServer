package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.LibrarySelection;
import net.haraldkreuzer.jslimserver.core.library.LibraryTracks;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Folder;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Single source of truth in the core for resolving library choices (saved playlist, track ids, filtered selection,
 * folder) into playable {@link TrackItem}s and {@link QueueItem}s. Used by both {@code core.menu.library} and
 * {@code control.dispatch} so playlistcontrol, menus, and WebUI follow identical rules (including artist roles).
 */
@Service
public class LibraryPlayback {

    private static final Logger LOGGER = LoggerFactory.getLogger(LibraryPlayback.class);

    /** Resolved playback target: its library items, queue entries, and saved playlist (if it is one) */
    public record Resolved(List<TrackItem> tracks, List<QueueItem> items, Track savedPlaylist) {
        public static final Resolved EMPTY = new Resolved(List.of(), List.of(), null);

        public Resolved {
            tracks = List.copyOf(tracks);
            items = List.copyOf(items);
        }

        public boolean isEmpty() {
            return items.isEmpty();
        }
    }

    /** What from the library should be resolved into queue entries */
    public sealed interface Target {
        record SavedPlaylist(Long id, String name) implements Target {}
        record Tracks(List<Long> trackIds) implements Target {}
        record Selection(LibrarySelection selection) implements Target {}
    }

    private final LibraryTracks libraryTracks;
    private final LibraryCatalog catalog;
    private final TrackService trackService;
    private final PlaylistService playlists;

    public LibraryPlayback(LibraryTracks libraryTracks, LibraryCatalog catalog, TrackService trackService,
                           PlaylistService playlists) {
        this.libraryTracks = libraryTracks;
        this.catalog = catalog;
        this.trackService = trackService;
        this.playlists = playlists;
    }

    /** Resolves a library target into tracks and queue entries (in playback order) */
    @Transactional(readOnly = true)
    public Resolved resolve(Target target) {
        return switch (target) {
            case Target.SavedPlaylist p -> resolveSavedPlaylist(p);
            case Target.Tracks t -> resolveTracks(t.trackIds());
            case Target.Selection s -> resolveSelection(s.selection());
        };
    }

    /** Convenience: resolves a menu {@link LibraryFilter} and optional {@link TrackSort} into queue entries */
    @Transactional(readOnly = true)
    public Resolved resolveFilter(LibraryFilter filter, TrackSort sort) {
        if (filter.trackId() != null) {
            Track track = catalog.track(filter.trackId()).orElse(null);
            if (track == null) return Resolved.EMPTY;
            return new Resolved(List.of(track), List.of(new LibraryTrack(track.getId(), track.getUrl())), null);
        }
        LibrarySelection selection = new LibrarySelection(
                null, filter.albumId(), filter.artistId(), filter.roles(), filter.genreIds(), filter.year(), null,
                null, null, null, null, orderOf(sort), null, null);
        return resolveSelection(selection);
    }

    /** Looks up a music folder by id; empty if missing or not a directory */
    @Transactional(readOnly = true)
    public Optional<LibraryItem> folder(long folderId) {
        LibraryItem item = trackService.findFolder(folderId);
        return item != null && Folder.CONTENT_TYPE.equals(item.contentType()) ? Optional.of(item) : Optional.empty();
    }

    /** Converts mixed track objects and URLs into {@link TrackItem}s, dropping entries that cannot be resolved */
    public List<TrackItem> toTrackItems(List<?> entries) {
        List<TrackItem> objects = new ArrayList<>();
        for (Object entry : entries) {
            Object obj = entry instanceof String url ? trackService.findOrCreateTrack(url) : entry;
            if (obj instanceof TrackItem track) {
                objects.add(track);
            } else if (entry != null) {
                LOGGER.warn("playlist: no track for {}", entry);
            }
        }
        return objects;
    }

    /** Converts {@link TrackItem}s into {@link QueueItem}s */
    public List<QueueItem> toQueueItems(List<? extends TrackItem> tracks) {
        List<QueueItem> items = new ArrayList<>(tracks.size());
        for (TrackItem track : tracks) {
            UrlItems.entry(track).ifPresent(items::add);
        }
        return items;
    }

    /** Maps a {@link TrackSort} from library menus to the track-selection playback order */
    public static LibrarySelection.Order orderOf(TrackSort sort) {
        // Perl: the sorts albumtrack, artistalbum, new, random are album sorts; any other keeps the order of the tracks
        return sort == null || sort == TrackSort.ALBUMTRACK
                ? LibrarySelection.Order.ALBUMS
                : LibrarySelection.Order.TRACKS;
    }

    /**
     * Maps an LMS sort parameter to the track-selection playback order: album sorts with year first, other album sorts
     * (or null) by album, unknown sorts by track order.
     */
    public static LibrarySelection.Order sortOrder(String sort) {
        if (sort == null) return LibrarySelection.Order.ALBUMS;
        if (sort.matches("^(artflow|yearartistalbum|yearalbum)$")) return LibrarySelection.Order.YEAR_FIRST;
        if (sort.matches("^(artistalbum|albumtrack|new|changed|random)$")) return LibrarySelection.Order.ALBUMS;
        LOGGER.warn("playlist: sort {} is not ported", sort);
        return LibrarySelection.Order.TRACKS;
    }

    private Resolved resolveSavedPlaylist(Target.SavedPlaylist target) {
        Track playlist = null;
        if (target.name() != null) {
            playlist = playlists.byTitle(target.name()).orElse(null);
        }
        if (playlist == null && target.id() != null) {
            playlist = playlists.find(target.id()).orElse(null);
        }
        if (playlist == null) return Resolved.EMPTY;
        List<LibraryItem> raw = playlists.tracks(playlist);
        List<TrackItem> trackItems = toTrackItems(raw);
        return new Resolved(trackItems, toQueueItems(trackItems), playlist);
    }

    private Resolved resolveTracks(List<Long> trackIds) {
        if (trackIds == null || trackIds.isEmpty()) return Resolved.EMPTY;
        List<TrackItem> found = trackService.find(trackIds);
        return new Resolved(found, toQueueItems(found), null);
    }

    private Resolved resolveSelection(LibrarySelection selection) {
        List<Track> found = libraryTracks.of(selection);
        List<TrackItem> trackItems = new ArrayList<>(found);
        List<QueueItem> items = new ArrayList<>(found.size());
        for (Track track : found) {
            items.add(new LibraryTrack(track.getId(), track.getUrl()));
        }
        return new Resolved(trackItems, items, null);
    }
}
