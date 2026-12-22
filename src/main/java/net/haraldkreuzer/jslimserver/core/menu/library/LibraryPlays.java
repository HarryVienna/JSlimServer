package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.DbUrls;
import net.haraldkreuzer.jslimserver.core.library.PathContents;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Target;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.queue.LibraryPlayback;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What an entry of the core's menus puts into the play queue (Perl: Slim::Buttons::XMLBrowser playItem with the
 * play/add/insert actions of the feeds of Slim::Menu::BrowseLibrary — playlistcontrol with the filter of the list and
 * the id of the entry, _playlistXtracksCommand_parseSearchTerms — or with the URLs of the audio items of a level).
 */
@Service
public class LibraryPlays {

    /**
     * What the user chose on a player's menu that triggered a queue change — observed by protocol adapters that need
     * to announce menu-triggered playback without leaking menu concepts into {@link PlayerCommand}.
     */
    public sealed interface ChoiceOrigin {
        record Library(LibraryFilter filter, TrackSort sort, Integer playIndex) implements ChoiceOrigin {
        }

        record Url(String url, String title) implements ChoiceOrigin {
        }
    }

    /** Observes menu-triggered playback executed via {@link #execute(Player, QueueChange, Placement)} */
    public interface Observer {
        void starting(Player player, Placement placement, ChoiceOrigin origin);

        void executed(Player player, Placement placement, ChoiceOrigin origin, int itemCount);

        void skipped(Player player, Placement placement, ChoiceOrigin origin);
    }

    /**
     * A change of the queue: the entries, where to start (Load), the saved playlist they are (Load), where they come
     * from (Perl: playlistXtracksCommand LIBRARY, playlistXitemCommand ITEM). Empty entries with PLAY: the queue is
     * cleared (Perl: playlistcontrol "if loading, first stop & clear everything").
     *
     * @param choiceOrigin what the menu entry stands for, null where none applies
     */
    public record QueueChange(List<QueueItem> items, Integer start, Track savedPlaylist, Origin origin,
                              ChoiceOrigin choiceOrigin) {

        public QueueChange {
            items = List.copyOf(items);
        }

        QueueChange(List<QueueItem> items, Integer start, Track savedPlaylist, Origin origin) {
            this(items, start, savedPlaylist, origin, null);
        }

        /** The command for the player */
        public PlayerCommand command(Placement placement) {
            if (items.isEmpty() && placement == Placement.PLAY) return new PlayerCommand.Clear();
            return switch (placement) {
                // Perl: playlistXitemCommand play — $jumpToIndex = 0 if !defined: an item plays from its first
                // entry (null would only load it, as resume does)
                case PLAY -> new PlayerCommand.Load(items, start == null && origin == Origin.ITEM ? Integer.valueOf(0)
                        : start, savedPlaylist, false, origin, null);
                case END -> new PlayerCommand.Add(items, origin);
                case NEXT -> new PlayerCommand.Insert(items, origin);
            };
        }
    }

    private final LibraryPlayback libraryPlayback;
    private final TrackService trackService;
    private final UrlItems urlItems;
    private final MyMusic myMusic;
    private final PathContents pathContents;
    private final ProtocolHandlers protocols;
    private final PlayerControl control;
    private final ObjectProvider<Observer> observers;

    public LibraryPlays(LibraryPlayback libraryPlayback, TrackService trackService, UrlItems urlItems,
                        MyMusic myMusic, PathContents pathContents, ProtocolHandlers protocols,
                        PlayerControl control, ObjectProvider<Observer> observers) {
        this.protocols = protocols;
        this.libraryPlayback = libraryPlayback;
        this.trackService = trackService;
        this.urlItems = urlItems;
        this.myMusic = myMusic;
        this.pathContents = pathContents;
        this.control = control;
        this.observers = observers;
    }

    /** Executes a menu-triggered queue change on the player and notifies any registered {@link Observer}s */
    public boolean execute(Player player, QueueChange change, Placement placement) {
        PlayerCommand command = change.command(placement);
        ChoiceOrigin chosen = change.choiceOrigin();
        if (chosen == null || command instanceof PlayerCommand.Clear) {
            return control.execute(player.id(), command);
        }
        observers.orderedStream().forEach(o -> o.starting(player, placement, chosen));
        boolean done = control.execute(player.id(), command);
        observers.orderedStream().forEach(o -> {
            if (done) o.executed(player, placement, chosen, change.items().size());
            else o.skipped(player, placement, chosen);
        });
        return done;
    }

    /**
     * What an entry of a list of My Music puts into the queue; empty: nothing (Perl: a cue sheet of a music folder has
     * no action and bumps).
     *
     * @param list      the list the entry is in
     * @param level     all entries of the list as shown (the other files of a music folder play with a file)
     * @param wholeList a track plays with its list from it on (Perl: the player's playtrackalbum)
     */
    @Transactional(readOnly = true)
    public Optional<QueueChange> of(LibraryRef ref, LibraryList list, List<MenuItem> level, MenuItem entry,
                                    Placement placement, boolean wholeList) {
        return switch (entry) {
            case LibraryEntry e -> ofEntry(list.scope(), e, placement);
            case TrackEntry t -> Optional.of(ofTrack(ref, level, t, placement, wholeList));
            default -> Optional.empty();
        };
    }

    /**
     * What an entry with a URL puts into the queue (Perl: XMLBrowser playItem and _cliQuery_done — setRemoteMetadata
     * with its title and image, then playlist play|add|insert of its URL; one of the library its list's tracks, _dbItem)
     */
    @Transactional
    public QueueChange of(BrowseNode.UrlEntry entry, String title) {
        if (entry.plays() != null) return new QueueChange(listTracks(entry.plays()), null, null, Origin.LIBRARY);
        return new QueueChange(itemsOfUrl(entry.url(), title, imagePath(entry.image())), null, null, Origin.ITEM,
                new ChoiceOrigin.Url(entry.url(), title));
    }

    /** An entry of a menu as a client chose it, with the title it showed */
    public record Choice(MenuItem entry, String title) {
    }

    /**
     * What a single audio entry chosen by a client puts into the queue (Perl: XMLBrowser _cliQuery_done, the single
     * item — playlist &lt;method&gt; $url with its title and image); empty for an entry without a URL
     */
    @Transactional
    public Optional<QueueChange> ofItem(Choice choice) {
        return switch (choice.entry()) {
            case BrowseNode.UrlEntry u -> Optional.of(of(u, choice.title()));
            case TrackEntry t -> Optional.of(new QueueChange(itemsOfUrl(t.url(), null, null), null, null, Origin.ITEM));
            default -> Optional.empty();
        };
    }

    /**
     * What "play all" of a list puts into the queue (Perl: XMLBrowser _cliQuery_done, "play all streams of an item" —
     * playlist loadtracks|addtracks|inserttracks listref with the URLs of the audio entries): the songs, and each
     * stream with its title and its image.
     * Unlike Perl: an album, artist, genre or year of the favorites plays its tracks; Perl leaves it out. A
     * stream gets its own image, the list's only if it has none; Perl gives every stream the image of the list
     * (setRemoteMetadata cover of $subFeed).
     *
     * @param start     where to start (Load), null: from the first
     * @param listImage the image of the list (an external URL or a path of the server's files), null: none
     */
    @Transactional
    public QueueChange ofAll(List<Choice> choices, Integer start, String listImage) {
        List<QueueItem> items = new ArrayList<>();
        for (Choice choice : choices) {
            String url = switch (choice.entry()) {
                case BrowseNode.UrlEntry u -> u.url();
                case TrackEntry t -> t.url();
                default -> null;
            };
            if (url == null) continue;
            if (!isPath(url)) {
                String image = choice.entry() instanceof BrowseNode.UrlEntry u ? imagePath(u.image()) : null;
                items.addAll(urlItems.of(url, choice.title(), image != null ? image : listImage));
            } else {
                // Perl: _playlistXtracksCommand_parseListRef — the object of each URL
                UrlItems.entry(trackService.findOrCreateTrack(url)).ifPresent(items::add);
            }
        }
        return new QueueChange(items, start, null, Origin.LIBRARY);
    }

    /** What a browse entry of an info menu puts into the queue (Perl: the play/add/insert actions of infoContributors …) */
    @Transactional(readOnly = true)
    public QueueChange of(DisplayEntry.Browse browse) {
        LibraryFilter f = LibraryFilter.NONE;
        f = switch (browse.target()) {
            case Target.Artist a -> f.withArtist(a.artistId());
            case Target.Album a -> f.withAlbum(a.albumId());
            case Target.Genre g -> f.withGenres(List.of(g.genreId()));
            case Target.Year y -> f.withYear(y.year());
        };
        return selection(f, null);
    }

    /** Perl: the play action of the feed of the list — playlistcontrol with the filter of the list and the entry */
    private Optional<QueueChange> ofEntry(LibraryFilter scope, LibraryEntry e, Placement placement) {
        return switch (e.object()) {
            case LibraryObject.Artist a -> Optional.of(selection(scope.withArtist(a.id()), null));
            case LibraryObject.Album a -> Optional.of(selection(scope.withAlbum(a.id()), null));
            case LibraryObject.Genre g -> Optional.of(selection(scope.withGenres(List.of(g.id())), null));
            case LibraryObject.Year y -> Optional.of(selection(scope.withYear(y.year()), null));
            case LibraryObject.AllAlbums all -> Optional.of(selection(e.opens().filter(), null));
            case LibraryObject.AllSongs all -> Optional.of(selection(e.opens().filter(), null));
            // Perl: browselibrary playlist play of the "All Songs" of a search — the tracks it found, in their order
            case LibraryObject.AllSongsFound found -> Optional.of(new QueueChange(listTracks(e.plays()), null, null,
                    Origin.LIBRARY));
            case LibraryObject.Playlist p -> p.cueSheet() ? Optional.empty() : Optional.of(savedPlaylist(p.id(), null));
            case LibraryObject.MusicFolder f -> Optional.of(folder(f.id(), placement));
        };
    }

    /** Perl: the actions of a track — with playtrackalbum the list from it on (playall), else the track alone */
    private QueueChange ofTrack(LibraryRef ref, List<MenuItem> level, TrackEntry t, Placement placement,
                                boolean wholeList) {
        boolean all = placement == Placement.PLAY && wholeList;
        switch (ref) {
            case LibraryRef.Tracks tracksRef when all && !(tracksRef.search() instanceof LibraryRef.TrackSearch.Words) -> {
                // Perl: playall — playlistcontrol load with the searchTags, the sort and play_index
                return selection(tracksRef.filter(), tracksRef.sort(), t.listIndex());
            }
            case LibraryRef.PlaylistTracks p when all -> {
                return savedPlaylist(p.filter().playlistId(), t.listIndex());
            }
            case LibraryRef.Folder f -> {
                if (all) {
                    // Perl: playItem with $others — the audio items of the level, from this one on
                    List<QueueItem> items = new ArrayList<>();
                    Integer start = null;
                    for (MenuItem m : level) {
                        if (!(m instanceof TrackEntry other)) continue;
                        if (other.url() != null && other.url().equals(t.url())) start = items.size();
                        items.addAll(itemsOfUrl(other.url(), null, null));
                    }
                    return new QueueChange(items, start, null, Origin.LIBRARY);
                }
                // Perl: playlist add|insert|play $url $title
                return new QueueChange(itemsOfUrl(t.url(), null, null), placement == Placement.PLAY ? 0 : null, null,
                        Origin.ITEM);
            }
            default -> {
                // Perl: playlistcontrol with track_id
                return new QueueChange(List.of(new LibraryTrack(t.trackId(), t.url())), null, null, Origin.LIBRARY,
                        new ChoiceOrigin.Library(LibraryFilter.NONE.withTrack(t.trackId()), null, null));
            }
        }
    }

    private QueueChange selection(LibraryFilter f, TrackSort sort) {
        return selection(f, sort, null);
    }

    /** Resolves genre/artist/role/album/year/track filters through the single {@link LibraryPlayback} service */
    private QueueChange selection(LibraryFilter f, TrackSort sort, Integer start) {
        ChoiceOrigin chosen = new ChoiceOrigin.Library(f, sort, start);
        LibraryPlayback.Resolved resolved = libraryPlayback.resolveFilter(f, sort);
        return new QueueChange(resolved.items(), f.trackId() != null ? null : start, null, Origin.LIBRARY, chosen);
    }

    /** Perl: playlistcontrol playlist_id — playlist loadtracks playlist.id, with the playlist as the loaded one */
    private QueueChange savedPlaylist(Long playlistId, Integer start) {
        ChoiceOrigin chosen = new ChoiceOrigin.Library(LibraryFilter.NONE.withPlaylist(playlistId), null, start);
        if (playlistId == null) return new QueueChange(List.of(), null, null, Origin.LIBRARY, chosen);
        LibraryPlayback.Resolved resolved = libraryPlayback.resolve(new LibraryPlayback.Target.SavedPlaylist(playlistId, null));
        if (resolved.savedPlaylist() == null) return new QueueChange(List.of(), null, null, Origin.LIBRARY, chosen);
        return new QueueChange(resolved.items(), start, resolved.savedPlaylist(), Origin.LIBRARY, chosen);
    }

    /** Perl: playlistcontrol folder_id — playlist $cmd $folder->url, played from the start */
    private QueueChange folder(long folderId, Placement placement) {
        LibraryItem folder = trackService.findFolder(folderId);
        String url = folder != null ? folder.url() : null;
        return new QueueChange(url != null ? itemsOfUrl(url, null, null) : List.of(), placement == Placement.PLAY ? 0 : null,
                null, Origin.ITEM, new ChoiceOrigin.Library(LibraryFilter.NONE.withFolder(folderId), null, null));
    }

    /**
     * Perl: Slim::Utils::Scanner->scanPathOrURL — the entries of a song, folder or playlist file; a stream, and a URL
     * the scanner does not know, play as they are, with the title and image of their entry
     */
    private List<QueueItem> itemsOfUrl(String url, String title, String image) {
        if (url == null) return List.of();
        if (!isPath(url)) return urlItems.of(url, title, image);
        List<String> found = pathContents.urls(url);
        if (found.isEmpty()) return urlItems.of(url, title, image);
        List<QueueItem> items = new ArrayList<>();
        for (String entry : found) {
            UrlItems.entry(trackService.findOrCreateTrack(entry)).ifPresent(items::add);
        }
        return items;
    }

    /** The URL is a file or folder; not a stream, and not a favorite of the library (db:), which names its tracks */
    private boolean isPath(String url) {
        return !protocols.isRemoteURL(url) && !DbUrls.isDbUrl(url);
    }

    private static String imagePath(Image image) {
        return image != null ? image.path() : null;
    }

    /** The tracks of a list of My Music, in its order */
    private List<QueueItem> listTracks(LibraryRef ref) {
        List<QueueItem> items = new ArrayList<>();
        for (MenuItem m : myMusic.open(ref, new MenuContext(null, false)).page(ListPage.Range.ALL).items()) {
            if (m instanceof TrackEntry t) items.add(new LibraryTrack(t.trackId(), t.url()));
        }
        return items;
    }
}
