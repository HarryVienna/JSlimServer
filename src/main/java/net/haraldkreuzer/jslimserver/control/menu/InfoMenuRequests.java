package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.Subject;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenus.TrackSubject;
import net.haraldkreuzer.jslimserver.core.menu.info.PlayQueueEntries;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistrar;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandRegistry;
import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Function;

/**
 * The info menus of the core for Jive and the CLI: [&lt;menu&gt; items _index _quantity] and [&lt;menu&gt; playlist
 * _method] (Perl: Slim::Menu::* cliQuery, cliPlaylistCmd) — the parameters become the subject of the menu, the core's
 * {@link InfoMenus} finds it, the {@link JiveMenuRenderer} answers.
 * <p>
 * Album, artist and folder info keep the menu each connection asked for last, for its follow-up requests (item_id
 * without album_id …; Perl: %cachedFeed by connectionID); genre, year and playlist info have none, like Perl.
 * Track info keeps the last menu of each connection for [trackinfo playlist _method].
 */
@Component
public class InfoMenuRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(InfoMenuRequests.class);

    private final InfoMenus infoMenus;
    private final JiveMenuRenderer renderer;

    /** Perl: my %cachedFeed of AlbumInfo, ArtistInfo and FolderInfo */
    private final FollowUpMenus albumMenus = new FollowUpMenus();
    private final FollowUpMenus artistMenus = new FollowUpMenus();
    private final FollowUpMenus folderMenus = new FollowUpMenus();
    /**
     * Perl: my $cachedFeed of TrackInfo. Unlike Perl: Perl keeps one for all clients, Java one per
     * connection like the other info menus, so [trackinfo playlist] never acts on the menu of another client.
     */
    private final FollowUpMenus trackMenus = new FollowUpMenus();

    public InfoMenuRequests(InfoMenus infoMenus, JiveMenuRenderer renderer) {
        this.infoMenus = infoMenus;
        this.renderer = renderer;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("folderinfo", "items", "_index", "_quantity"), 0, 1, 1, this::folderinfo);
        registry.addDispatch(List.of("trackinfo", "items", "_index", "_quantity"), 0, 1, 1, this::trackinfo);
        registry.addDispatch(List.of("trackinfo", "playlist", "_method"), 1, 1, 1, this::trackinfoPlaylist);
        registry.addDispatch(List.of("albuminfo", "items", "_index", "_quantity"), 0, 1, 1, this::albuminfo);
        registry.addDispatch(List.of("albuminfo", "playlist", "_method"), 1, 1, 1, this::albuminfo);
        registry.addDispatch(List.of("artistinfo", "items", "_index", "_quantity"), 0, 1, 1, this::artistinfo);
        registry.addDispatch(List.of("artistinfo", "playlist", "_method"), 1, 1, 1, this::artistinfo);
        registry.addDispatch(List.of("genreinfo", "items", "_index", "_quantity"), 0, 1, 1, this::genreinfo);
        registry.addDispatch(List.of("genreinfo", "playlist", "_method"), 1, 1, 1, this::genreinfo);
        registry.addDispatch(List.of("yearinfo", "items", "_index", "_quantity"), 0, 1, 1, this::yearinfo);
        registry.addDispatch(List.of("yearinfo", "playlist", "_method"), 1, 1, 1, this::yearinfo);
        registry.addDispatch(List.of("playlistinfo", "items", "_index", "_quantity"), 0, 1, 1, this::playlistinfo);
        registry.addDispatch(List.of("playlistinfo", "playlist", "_method"), 1, 1, 1, this::playlistinfo);
        registry.addDispatch(List.of("systeminfo", "items", "_index", "_quantity"), 0, 1, 1, this::systeminfo);
    }

    /** Perl: menu mode — SqueezePlay offers the actions as entries and wants the short texts */
    private static MenuContext context(Request request) {
        return new MenuContext(request.getPlayer(), PerlUtils.isTrue(request.getParam("menu")));
    }

    /**
     * WebUI or newWindow param from SP side results in no _index _quantity args being sent, but XML Browser actually
     * needs them, so they need to be hacked in here and the tagged params mistakenly put in _index and _quantity
     * need to be re-added to the $request params
     */
    private static void fixIndexAndQuantity(Request request) {
        Object index = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");
        if (index != null && index.toString().contains(":")) {
            String[] kv = index.toString().split(":", 2);
            request.addParam(kv[0], kv[1]);
            request.addParam("_index", 0);
        }
        if (quantity != null && quantity.toString().contains(":")) {
            String[] kv = quantity.toString().split(":", 2);
            request.addParam(kv[0], kv[1]);
            request.addParam("_quantity", 200);
        }
    }

    /** The filter of the info menus: the list the entry was chosen from (Perl: artist_id genre_id year library_id) */
    private static DisplayEntry.ListScope scope(Request request) {
        OptionalLong artist = number(request, "artist_id");
        OptionalLong year = number(request, "year");
        Object genres = request.getParams().get("genre_id");
        Object library = request.getParams().get("library_id");
        return new DisplayEntry.ListScope(artist.isPresent() ? artist.getAsLong() : null,
                PerlUtils.isTrue(genres) ? numbers(String.valueOf(genres)) : null,
                year.isPresent() ? (int) year.getAsLong() : null,
                PerlUtils.isTrue(library) ? String.valueOf(library) : null);
    }

    /** The ids of a list param ("3,7"); the ones that are no number name nothing */
    private static List<Long> numbers(String list) {
        List<Long> ids = new ArrayList<>();
        for (String id : list.split(",")) {
            try {
                ids.add(Long.parseLong(id.trim()));
            } catch (NumberFormatException e) {
                // names nothing
            }
        }
        return ids;
    }

    /** The number of the param; empty without one or if it is no number (then it names nothing) */
    private static OptionalLong number(Request request, String key) {
        Object value = request.getParams().get(key);
        if (!PerlUtils.isTrue(value)) return OptionalLong.empty();
        try {
            return OptionalLong.of(Long.parseLong(String.valueOf(value).trim()));
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }

    /** Perl: Slim::Menu::SystemInfo cliQuery — [systeminfo items _index _quantity] */
    public void systeminfo(Request request) {
        renderer.render("systeminfo", infoMenus.system(context(request)), request);
    }

    /** Perl: Slim::Menu::FolderInfo cliQuery — [folderinfo items _index _quantity] folder_id:… (else the last one) */
    public void folderinfo(Request request) {
        fixIndexAndQuantity(request);
        renderOrFollowUp(request, "folderinfo", folderMenus, "folder_id", Subject.MusicFolder::new);
    }

    /** Perl: Slim::Menu::ArtistInfo cliQuery — [artistinfo items _index _quantity] artist_id:… (else the last one) */
    public void artistinfo(Request request) {
        fixIndexAndQuantity(request);
        renderOrFollowUp(request, "artistinfo", artistMenus, "artist_id", Subject.Artist::new);
    }

    /**
     * Perl: Slim::Menu::AlbumInfo cliQuery — [albuminfo items _index _quantity] and [albuminfo playlist _method]
     * album_id:… (else the last one). TODO Perl: url (objectForUrl for db:album.title= urls)
     */
    public void albuminfo(Request request) {
        fixIndexAndQuantity(request);
        renderOrFollowUp(request, "albuminfo", albumMenus, "album_id", id -> new Subject.Album(id, scope(request)));
    }

    /** Perl: Slim::Menu::GenreInfo cliQuery — [genreinfo items _index _quantity] genre_id:… */
    public void genreinfo(Request request) {
        fixIndexAndQuantity(request);
        render(request, "genreinfo", menu(request, "genreinfo", "genre_id", Subject.Genre::new));
    }

    /** Perl: Slim::Menu::YearInfo cliQuery — [yearinfo items _index _quantity] year:… (no lookup: the year itself) */
    public void yearinfo(Request request) {
        fixIndexAndQuantity(request);
        render(request, "yearinfo", menu(request, "yearinfo", "year", year -> new Subject.Year(year.intValue())));
    }

    /** Perl: Slim::Menu::PlaylistInfo cliQuery — [playlistinfo items _index _quantity] playlist_id:… */
    public void playlistinfo(Request request) {
        fixIndexAndQuantity(request);
        render(request, "playlistinfo", menu(request, "playlistinfo", "playlist_id", Subject.Playlist::new));
    }

    /**
     * The menu of the subject the id of key names; empty without one. Unlike Perl: Perl dies on an unknown id and
     * finds the subject of a url — neither comes from the clients; both are empty, so the request answers bad params.
     */
    private Optional<DisplayEntry.Folder> menu(Request request, String name, String key, Function<Long, Subject> subject) {
        if (PerlUtils.isTrue(request.getParam("url"))) {
            LOGGER.error("{}: no object found for {}", name, request.getParam("url"));
            return Optional.empty();
        }
        OptionalLong id = number(request, key);
        Optional<DisplayEntry.Folder> menu = id.isPresent()
                ? infoMenus.menu(context(request), subject.apply(id.getAsLong()))
                : Optional.empty();
        if (menu.isEmpty()) LOGGER.error("{}: nothing found for {} {}", name, key, request.getParams().get(key));
        return menu;
    }

    /** The menu, bad params without one */
    private void render(Request request, String name, Optional<DisplayEntry.Folder> menu) {
        menu.ifPresentOrElse(folder -> renderer.render(name, folder, request),
                () -> request.setStatus(RequestStatus.BAD_PARAMS));
    }

    /**
     * The menu of the subject the request names (by key or by url), else the one its connection asked for last
     * (Perl: $cachedFeed{$connectionId}); bad params without either.
     */
    private void renderOrFollowUp(Request request, String name, FollowUpMenus followUps, String key,
                                  Function<Long, Subject> subject) {
        boolean named = PerlUtils.isTrue(request.getParam("url")) || PerlUtils.isTrue(request.getParams().get(key));
        Optional<DisplayEntry.Folder> menu = named ? menu(request, name, key, subject)
                : followUps.last(request.getConnection());
        menu.ifPresent(folder -> followUps.remember(request.getConnection(), folder));
        render(request, name, menu);
    }

    /**
     * Perl: Slim::Menu::TrackInfo cliQuery — [trackinfo items _index _quantity] track_id:… | url:… | playlist_index:…
     * context:playlist. A track the queue named becomes the request's track (Perl: addParam track_id and url), for
     * the actions of the menu.
     */
    public void trackinfo(Request request) {
        fixIndexAndQuantity(request);

        Object index = request.getParams().get("playlist_index");
        String url = request.getParam("url");
        TrackSubject subject = new TrackSubject(number(request, "track_id"),
                PerlUtils.isTrue(url) ? Optional.of(url) : Optional.empty(),
                index != null ? OptionalInt.of((int) PerlUtils.toNumber(index)) : OptionalInt.empty(),
                "playlist".equals(request.getParam("context")), scope(request).libraryId());

        Optional<TrackMenu> shown = infoMenus.track(context(request), subject);
        if (shown.isEmpty()) {
            LOGGER.error("Didn't get either valid trackId or url.");
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        shown.get().queued().ifPresent(track -> {
            request.addParam("track_id", track.id());
            request.addParam("url", track.url());
        });
        trackMenus.remember(request.getConnection(), shown.get().menu());
        int reservedLeadingSlots = subject.inPlaylist() && request.getPlayer() != null
                && PerlUtils.isTrue(request.getParam("menu")) ? PlayQueueEntries.ACTION_SLOTS : 0;
        renderer.render("trackinfo", shown.get().menu(), request, reservedLeadingSlots);
    }

    /** Perl: Slim::Menu::TrackInfo cliPlaylistCmd — [trackinfo playlist _method] on the last track info */
    public void trackinfoPlaylist(Request request) {
        Optional<DisplayEntry.Folder> menu = trackMenus.last(request.getConnection());
        if (request.getPlayer() == null || !PerlUtils.isTrue(request.getParam("_method")) || menu.isEmpty()) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        renderer.render("trackinfo", menu.get(), request);
    }
}
