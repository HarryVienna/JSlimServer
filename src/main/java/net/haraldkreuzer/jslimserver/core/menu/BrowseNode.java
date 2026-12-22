package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.core.library.UrlKind;

import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A node in a browsable feed: My Music lists, global search results, favorites, and plugin feeds (Perl: items of
 * Slim::Menu::BrowseLibrary, GlobalSearch, Favorites, OPMLBased).
 */
public sealed interface BrowseNode extends MenuItem {

    /** A line of text to read, nothing to select (Perl: type text) */
    record Text(MenuText title) implements BrowseNode {
    }

    /** A folder with its child nodes; image: its picture, null: none (e.g. a folder of the favorites) */
    record Folder(MenuText title, List<BrowseNode> items, Image image) implements BrowseNode {
        public Folder(MenuText title, List<BrowseNode> items) {
            this(title, items, null);
        }

        public Folder withItems(List<BrowseNode> newItems) {
            return new Folder(title, newItems, image);
        }
    }

    /** A folder whose entries are only built when it is opened (Perl: an outline with a code ref as url) */
    record Lazy(MenuText title, Supplier<List<BrowseNode>> items, Image image) implements BrowseNode {
        public Lazy(MenuText title, Supplier<List<BrowseNode>> items) {
            this(title, items, null);
        }
    }

    /**
     * Asks for words and shows what they find (Perl: an OPML outline of type search, the {QUERY} of its url): the
     * search of a plugin's feed, e.g. the stations of a radio directory.
     *
     * @param results the entries found for the words; empty for none
     */
    record Search(MenuText title, Function<String, List<BrowseNode>> results, Image image) implements BrowseNode {
        public Search(MenuText title, Function<String, List<BrowseNode>> results) {
            this(title, results, null);
        }
    }

    /**
     * An entry with a URL from outside the library: a favorite or a station of a radio directory (Perl: an item with
     * url and type of a feed). Audio and playlists play; a link opens the menu at the URL.
     *
     * @param image its picture, null: none
     * @param opens the list of the library it opens (a favorite of an album, an artist, a genre), null: none
     * @param plays the list of the library it plays, null: its URL
     */
    record UrlEntry(MenuText title, String url, UrlKind kind, Image image, LibraryRef opens, LibraryRef plays,
                    StreamInfo info) implements BrowseNode {
        public UrlEntry(MenuText title, String url, UrlKind kind, Image image, LibraryRef opens, LibraryRef plays) {
            this(title, url, kind, image, opens, plays, null);
        }

        public UrlEntry(MenuText title, String url, UrlKind kind, Image image) {
            this(title, url, kind, image, null, null, null);
        }

        /** a stream of a directory with what it tells about it */
        public UrlEntry(MenuText title, String url, Image image, StreamInfo info) {
            this(title, url, UrlKind.AUDIO, image, null, null, info);
        }
    }

    /**
     * What a directory tells about a stream (Perl: the attributes of an OPML outline that XMLBrowser shows — subtext as
     * the second line, description, bitrate, genre; mapAttributes for the details of an audio item).
     *
     * @param line2       the second line in a list, e.g. "MP3 128 kbps · AT · jazz"; null: none
     * @param description what it is, e.g. country, language, tags; null: none
     * @param bitrate     kbps, 0 unknown
     * @param genre       null: none
     * @param homepage    the station's site, null: none
     */
    record StreamInfo(MenuText line2, String description, int bitrate, String genre, String homepage) {
    }

    /**
     * An entry of a list of My Music that opens another list: an artist, album, genre, year, saved playlist or music
     * folder, or "All Albums" / "All Songs" (Perl: an item of Slim::Menu::BrowseLibrary with a feed as url).
     *
     * @param line2   a second line, e.g. the artist of an album; null: none
     * @param image   null: none
     * @param sortKey the letter it sorts under (Perl: textkey); null: none
     * @param opens   the list it opens
     * @param plays   the list whose tracks play when the entry plays (Perl: the playlist feed of the item)
     */
    record LibraryEntry(MenuText title, MenuText line2, Image image, String sortKey, LibraryObject object,
                        LibraryRef opens, LibraryRef plays) implements BrowseNode {
    }

    /** What a {@link LibraryEntry} stands for */
    sealed interface LibraryObject {
        record Artist(long id, String name) implements LibraryObject {
        }

        /** an album; year and artist (its main artist, null: none) for the players that show them with the title */
        record Album(long id, String title, Integer year, String artist) implements LibraryObject {
        }

        record Genre(long id, String name) implements LibraryObject {
        }

        record Year(int year) implements LibraryObject {
        }

        /** a saved playlist; cueSheet: a playlist file in a music folder (Perl: a cue sheet, noEdit) */
        record Playlist(long id, String title, String url, boolean remote, boolean cueSheet) implements LibraryObject {
        }

        record MusicFolder(long id) implements LibraryObject {
        }

        /** "All Albums" at the end of a list of artists */
        record AllAlbums() implements LibraryObject {
        }

        /** "All Songs" at the end of a list of albums */
        record AllSongs() implements LibraryObject {
        }

        /** "All Songs" at the end of the result of a search: the list searched and how many entries it found */
        record AllSongsFound(LibraryRef searched, String words, int found) implements LibraryObject {
        }
    }

    /**
     * A track in a list (Perl: an audio item): it plays; with listIndex the list plays from it on (Perl: playall,
     * play_index), else it plays as part of the list without a position (a file of a music folder).
     *
     * @param line2     e.g. "artist - album"; null: none
     * @param image     null: none
     * @param url       what plays (a volatile tmp:// URL for a playlist file in a music folder)
     * @param listIndex its position in the list, null: none
     * @param sortKey   the letter it sorts under (a file of a music folder); null: none
     * @param byTitle   the title of the track names it, so a player shows it in its title format (Perl: hasMetadata
     *                  'track'); a file of a music folder is named by its file
     */
    record TrackEntry(MenuText title, MenuText line2, Image image, long trackId, String url, Integer listIndex,
                      String sortKey, boolean byTitle) implements BrowseNode {
    }

    /**
     * A file of a music folder that is nothing to play or open, sorted under a letter (Perl: _bmf, type unknown — e.g.
     * the audio file behind a cue sheet).
     */
    record FolderFile(MenuText title, String sortKey) implements BrowseNode {
    }

    /**
     * A search of the library: it asks for words and opens what it finds (Perl: type search), or it has the words
     * already and opens what it finds (Perl: type link with searchParam, the entries of the global search).
     *
     * @param finds  the list that is searched, without words
     * @param recent the kind of search for the list of recent searches (Perl: cachesearch, e.g. ARTISTS)
     * @param words  the words, null: it asks for them
     */
    record LibrarySearch(MenuText title, Image image, LibraryRef finds, String recent, String words)
            implements BrowseNode {
        public LibrarySearch(MenuText title, Image image, LibraryRef finds, String recent) {
            this(title, image, finds, recent, null);
        }

        /** The same search with these words */
        public LibrarySearch withWords(String w) {
            return new LibrarySearch(title, image, finds, recent, w);
        }
    }
}
