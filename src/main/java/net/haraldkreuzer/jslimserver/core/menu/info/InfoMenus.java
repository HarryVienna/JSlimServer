package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.PlaylistService;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * The info menus by what they are about (Perl: the lookup of Slim::Menu::* cliQuery): the id becomes the subject, the
 * menu of the subject is the one of its {@link InfoMenu}. An id that names nothing has no menu.
 */
@Component
public class InfoMenus {

    /** What an info menu is about, by its id */
    public sealed interface Subject {
        record Artist(long id) implements Subject {
        }

        /** an album; scope: the list it was chosen from (Perl: artist_id genre_id year library_id) */
        record Album(long id, DisplayEntry.ListScope scope) implements Subject {
        }

        record Genre(long id) implements Subject {
        }

        record Year(int year) implements Subject {
        }

        record Playlist(long id) implements Subject {
        }

        record MusicFolder(long id) implements Subject {
        }
    }

    /**
     * The track of a track info (Perl: TrackInfo cliQuery — track_id, url, playlist_index); inPlaylist: chosen from
     * the play queue (context:playlist); libraryId: the virtual library of the list it was chosen from
     */
    public record TrackSubject(OptionalLong id, Optional<String> url, OptionalInt queueIndex, boolean inPlaylist,
                               String libraryId) {

        /** the entry of the player's queue at the index */
        public static TrackSubject queued(int index) {
            return new TrackSubject(OptionalLong.empty(), Optional.empty(), OptionalInt.of(index), false, null);
        }

        /** the track of the id, from a list of the library (Perl: the info action — trackinfo items track_id) */
        public static TrackSubject of(long id) {
            return new TrackSubject(OptionalLong.of(id), Optional.empty(), OptionalInt.empty(), false,
                    null);
        }
    }

    /** The track info; queued: the track or stream of the play queue it is about, when the queue named it */
    public record TrackMenu(DisplayEntry.Folder menu, Optional<TrackItem> queued) {
    }

    private final SystemInfoMenu systemInfo;
    private final ArtistInfoMenu artistInfo;
    private final AlbumInfoMenu albumInfo;
    private final GenreInfoMenu genreInfo;
    private final YearInfoMenu yearInfo;
    private final PlaylistInfoMenu playlistInfo;
    private final FolderInfoMenu folderInfo;
    private final TrackInfoMenu trackInfo;
    private final StreamInfoMenu streamInfo;
    private final LibraryCatalog catalog;
    private final TrackService trackService;
    private final PlayerQueries queries;
    private final RemoteTitles remoteTitles;

    public InfoMenus(SystemInfoMenu systemInfo, ArtistInfoMenu artistInfo, AlbumInfoMenu albumInfo,
                     GenreInfoMenu genreInfo, YearInfoMenu yearInfo, PlaylistInfoMenu playlistInfo,
                     FolderInfoMenu folderInfo, TrackInfoMenu trackInfo, StreamInfoMenu streamInfo,
                     LibraryCatalog catalog, TrackService trackService, PlayerQueries queries,
                     RemoteTitles remoteTitles) {
        this.systemInfo = systemInfo;
        this.artistInfo = artistInfo;
        this.albumInfo = albumInfo;
        this.genreInfo = genreInfo;
        this.yearInfo = yearInfo;
        this.playlistInfo = playlistInfo;
        this.folderInfo = folderInfo;
        this.trackInfo = trackInfo;
        this.streamInfo = streamInfo;
        this.catalog = catalog;
        this.trackService = trackService;
        this.queries = queries;
        this.remoteTitles = remoteTitles;
    }

    /**
     * The info menu of the subject; empty if its id names nothing. Unlike Perl (find('Playlist', $id) takes any row
     * of the tracks): a playlist id must name a playlist.
     */
    @Transactional(readOnly = true)
    public Optional<DisplayEntry.Folder> menu(MenuContext context, Subject subject) {
        return switch (subject) {
            case Subject.Artist a -> catalog.contributor(a.id()).map(artist -> artistInfo.menu(context, artist));
            case Subject.Album a -> catalog.album(a.id())
                    .map(album -> albumInfo.menu(context, new AlbumInfoMenu.About(album, a.scope())));
            case Subject.Genre g -> catalog.genre(g.id()).map(genre -> genreInfo.menu(context, genre));
            case Subject.Year y -> Optional.of(yearInfo.menu(context, y.year()));
            case Subject.Playlist p -> catalog.track(p.id()).filter(PlaylistService::isPlaylist)
                    .map(playlist -> playlistInfo.menu(context, playlist));
            case Subject.MusicFolder f -> Optional.of(folderInfo.menu(context, new DisplayEntry.Playable.MusicFolder(f.id())));
        };
    }

    /** Perl: Slim::Menu::SystemInfo — the information about the server, the library and the player */
    public DisplayEntry.Folder system(MenuContext context) {
        return systemInfo.menu(context, null);
    }

    /**
     * The info of a track of the library or of a stream (Perl: Slim::Menu::TrackInfo cliQuery): the one of the id;
     * without an id the entry of the player's queue ("special case-- playlist_index given but no trackId"); else the
     * one of the url; else the entry of the queue ("sometimes we get a $trackId which wouldn't return a valid track
     * object"). Empty without any.
     */
    @Transactional(readOnly = true)
    public Optional<TrackMenu> track(MenuContext context, TrackSubject subject) {
        if (subject.id().isEmpty()) {
            Optional<TrackItem> queued = queued(context, subject);
            if (queued.isPresent()) return Optional.of(menu(context, subject, queued.get(), true));
        }
        Optional<TrackItem> named = byId(subject.id()).or(() -> subject.url().map(trackService::findTrack));
        if (named.isPresent()) return Optional.of(menu(context, subject, named.get(), false));
        return subject.id().isPresent()
                ? queued(context, subject).map(queued -> menu(context, subject, queued, true))
                : Optional.empty();
    }

    private TrackMenu menu(MenuContext context, TrackSubject subject, TrackItem item, boolean queued) {
        // Perl: menuContext playlist — without an index the first entry
        OptionalInt position = subject.inPlaylist() ? OptionalInt.of(subject.queueIndex().orElse(0))
                : OptionalInt.empty();
        DisplayEntry.Folder menu = switch (item) {
            case Track track -> trackInfo.menu(context, new TrackInfoMenu.About(track, position, subject.libraryId()));
            case RemoteTrack track -> {
                RemoteEntry entry = RemoteEntry.of(track);
                yield streamInfo.menu(context, new StreamInfoMenu.About(track, remoteTitles.title(entry),
                        remoteTitles.metadata(entry).orElse(null), position));
            }
            default -> throw new IllegalArgumentException("no info menu for " + item);
        };
        return new TrackMenu(menu, queued ? Optional.of(item) : Optional.empty());
    }

    private Optional<TrackItem> byId(OptionalLong id) {
        return id.isPresent() ? Optional.ofNullable(trackService.find(id.getAsLong())) : Optional.empty();
    }

    /** Perl: Slim::Player::Playlist::song — the entry of the player's queue at the index */
    private Optional<TrackItem> queued(MenuContext context, TrackSubject subject) {
        if (context.player() == null || subject.queueIndex().isEmpty()) return Optional.empty();
        return queries.queued(context.player().id(), subject.queueIndex().getAsInt()).map(item -> switch (item) {
            case LibraryTrack track -> trackService.find(track.trackId());
            case RemoteEntry remote -> remoteTitles.track(remote);
        });
    }
}
