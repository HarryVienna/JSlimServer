package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;

import java.util.List;

/**
 * Where a list of My Music is: which kind of list, from which part of the library, sorted and searched how (Perl: the
 * mode and the passthrough of a feed of Slim::Menu::BrowseLibrary). An address, not the list: the content of the core
 * builds the list from it, a renderer writes it as the parameters of its client and reads it back.
 */
public sealed interface LibraryRef {

    /** The part of the library */
    LibraryFilter filter();

    /** The artists (Perl: _artists); search: words of the names, null: none */
    record Artists(LibraryFilter filter, String search) implements LibraryRef {
    }

    /**
     * The albums (Perl: _albums).
     *
     * @param sort   the order asked for, null: the default (by artist when roles are given, else by title)
     * @param search words of the titles, null: none
     */
    record Albums(LibraryFilter filter, AlbumSort sort, String search) implements LibraryRef {
    }

    /** The genres (Perl: _genres); search: words of the names, null: none */
    record Genres(LibraryFilter filter, String search) implements LibraryRef {
    }

    /** The years of the albums (Perl: _years) */
    record Years(LibraryFilter filter) implements LibraryRef {
    }

    /**
     * The tracks (Perl: _tracks).
     *
     * @param sort   the order, null: none asked for (Perl: a search without sort); unknown orders are by title
     * @param search a search, null: none
     */
    record Tracks(LibraryFilter filter, TrackSort sort, TrackSearch search) implements LibraryRef {
    }

    /** What a list of tracks searches */
    sealed interface TrackSearch {
        /** words of the titles (Perl: search) */
        record Words(String words) implements TrackSearch {
        }

        /**
         * LIKE patterns on one field, any of them (Perl: the "All Songs" of a search, search:sql=… with the patterns of
         * the first word)
         */
        record Patterns(SearchField field, List<String> patterns) implements TrackSearch {
            public Patterns {
                patterns = List.copyOf(patterns);
            }
        }
    }

    /** The field a search of patterns looks at */
    enum SearchField { TITLE, ARTIST, ALBUM }

    /** The content of a music folder, the media folders without folder (Perl: _bmf) */
    record Folder(LibraryFilter filter) implements LibraryRef {
    }

    /** The saved playlists (Perl: _playlists); search: words of the titles, null: none */
    record Playlists(LibraryFilter filter, String search) implements LibraryRef {
    }

    /**
     * The tracks of a saved playlist (Perl: _playlistTracks); noEdit: a playlist in a folder (a cue sheet), not one to
     * edit
     */
    record PlaylistTracks(LibraryFilter filter, boolean noEdit) implements LibraryRef {
    }

    /** The searches of the library: artists, albums, songs, playlists (Perl: _search) */
    record Search(LibraryFilter filter) implements LibraryRef {
    }
}
