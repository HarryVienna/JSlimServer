package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;

import java.util.List;
import java.util.function.Supplier;

/**
 * An entry of an info menu (Perl: Slim::Menu::TrackInfo, AlbumInfo, ArtistInfo, GenreInfo, YearInfo, PlaylistInfo,
 * FolderInfo, SystemInfo): what it shows and what it means, without presentation keys. Titles are {@link MenuText}s
 * and labels are string tokens translated by the presentation layer.
 */
public sealed interface DisplayEntry extends MenuItem {

    /** A line of text to read, nothing to select (Perl: type text) */
    record Text(MenuText title) implements DisplayEntry {
    }

    /** A labelled value, e.g. "Track Number: 3" (Perl: type text with label) */
    record Detail(String label, MenuText value) implements DisplayEntry {
        @Override
        public MenuText title() {
            return value;
        }
    }

    /** A long text to read in full, e.g. a comment or lyrics (Perl: type text with label and wrap) */
    record LongText(String label, MenuText title) implements DisplayEntry {
    }

    /**
     * A folder with its entries (Perl: an outline with items); a context menu opens over the current screen
     * (Perl: isContextMenu).
     */
    record Folder(MenuText title, List<DisplayEntry> items, boolean contextMenu) implements DisplayEntry {
        public Folder(MenuText title, List<DisplayEntry> items) {
            this(title, items, false);
        }

        public Folder withItems(List<DisplayEntry> newItems) {
            return new Folder(title, newItems, contextMenu);
        }
    }

    /** A folder whose entries are only built when it is opened (Perl: an outline with a code ref as url) */
    record Lazy(MenuText title, Supplier<List<DisplayEntry>> items, boolean contextMenu) implements DisplayEntry {
    }

    /**
     * Saves a URL as a favorite, or removes it if it is one (Perl: the favorites entry of the info menus).
     *
     * @param url   what becomes a favorite
     * @param name  its name as a favorite
     * @param saved it is a favorite already: the entry removes it
     */
    record FavoriteEntry(MenuText title, String url, String name, boolean saved) implements DisplayEntry {
    }

    /** Puts something into the play queue (Perl: the add / insert / play items of the info menus) */
    record Enqueue(MenuText title, Playable what, Placement placement) implements DisplayEntry {
    }

    /** What can be put into the play queue from an info menu */
    sealed interface Playable {
        /** a folder of the music folders with everything in it (Perl: folder_id) */
        record MusicFolder(long folderId) implements Playable {
        }

        /** a track of the library */
        record Track(long trackId) implements Playable {
        }

        /** an album, limited to what the list it was chosen from shows (Perl: the filter of AlbumInfo) */
        record Album(long albumId, ListScope scope) implements Playable {
        }

        /** all tracks of an artist (Perl: ArtistInfo, artist_id) */
        record Artist(long artistId) implements Playable {
        }

        /** all tracks of a genre (Perl: GenreInfo, genre_id) */
        record Genre(long genreId) implements Playable {
        }

        /** all tracks of a year (Perl: YearInfo, year) */
        record Year(int year) implements Playable {
        }

        /** a saved playlist (Perl: PlaylistInfo, playlist_id) */
        record SavedPlaylist(long playlistId) implements Playable {
        }
    }

    /**
     * Deletes a saved playlist, after the client asks back (Perl: PlaylistInfo deletePlaylist); the url is the
     * playlist's.
     */
    record DeletePlaylist(MenuText title, long playlistId, String name, String url) implements DisplayEntry {
    }

    /**
     * The list an entry was chosen from — an artist, genres or a year and the virtual library, each null if not given
     * (Perl: the filter artist_id, genre_id, year, library_id of the info menus).
     */
    record ListScope(Long artistId, List<Long> genreIds, Integer year, String libraryId) {
        public static final ListScope NONE = new ListScope(null, null, null, null);

        public ListScope {
            genreIds = genreIds != null && !genreIds.isEmpty() ? List.copyOf(genreIds) : null;
        }

        /** the artist, genres, year and virtual library of a list of the library */
        public static ListScope of(LibraryFilter filter) {
            return new ListScope(filter.artistId(), filter.genreIds(), filter.year(), filter.libraryId());
        }
    }

    /** Changes the entry at this position of the play queue (Perl: the items of the track info in context:playlist) */
    record QueueEntry(MenuText title, QueueOp op) implements DisplayEntry {
    }

    /** What happens to the entry of the play queue */
    sealed interface QueueOp {
        /** it is removed */
        record Remove(int index) implements QueueOp {
        }

        /** it moves to another position */
        record Move(int index, int to) implements QueueOp {
        }

        /** it plays */
        record Jump(int index) implements QueueOp {
        }
    }

    /**
     * Opens this artist, album, genre or year in the library (Perl: type playlist with the browse actions);
     * withLibrary: the actions name the virtual library, libraryId (null: none) — the track info always does, the
     * year of the album info does not.
     */
    record Browse(String label, MenuText value, Target target, boolean withLibrary, String libraryId)
            implements DisplayEntry {
        @Override
        public MenuText title() {
            return value;
        }
    }

    /** What a {@link Browse} entry opens */
    sealed interface Target {
        record Artist(long artistId) implements Target {
        }

        record Album(long albumId) implements Target {
        }

        record Genre(long genreId) implements Target {
        }

        record Year(int year) implements Target {
        }
    }

    /** Where the file of a track is; the web UI offers it for download (Perl: the LOCATION item with weblink) */
    record FileLocation(String path, long trackId) implements DisplayEntry {
        @Override
        public MenuText title() {
            return MenuText.text(path);
        }
    }

    /** Shows the cover of this track full screen (Perl: the artwork item of the track info) */
    record Artwork(MenuText title, long trackId) implements DisplayEntry {
    }
}
