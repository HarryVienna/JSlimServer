package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.favorites.Favorite;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.favorites.FavoriteList;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritePath;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritesMenu;
import net.haraldkreuzer.jslimserver.core.favorites.PlayerPresets;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;
import net.haraldkreuzer.jslimserver.core.library.TrackService;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The favorites commands (Perl: Slim::Plugin::Favorites::Plugin cliAdd, cliDelete, cliRename, cliMove, cliExists and
 * the notification favorites changed) — the wire format of {@link Favorites}: positions as "2.0.1", the type as a
 * string, the popups to Jive.
 */
@Component
public class FavoritesRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(FavoritesRequests.class);

    private final Favorites favorites;
    private final FavoritesMenu favoritesMenu;
    private final TrackService trackService;
    private final Translations translations;
    private final RequestNotifier notifier;
    private final PlayerPresets presets;

    public FavoritesRequests(Favorites favorites, FavoritesMenu favoritesMenu, TrackService trackService,
                             Translations translations, RequestNotifier notifier, PlayerPresets presets) {
        this.presets = presets;
        this.favorites = favorites;
        this.favoritesMenu = favoritesMenu;
        this.trackService = trackService;
        this.translations = translations;
        this.notifier = notifier;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("favorites", "add"), 0, 0, 1, this::add);
        registry.addDispatch(List.of("favorites", "addlevel"), 0, 0, 1, this::add);
        registry.addDispatch(List.of("favorites", "delete"), 0, 0, 1, this::delete);
        registry.addDispatch(List.of("favorites", "rename"), 0, 0, 1, this::rename);
        registry.addDispatch(List.of("favorites", "move"), 0, 0, 1, this::move);
        registry.addDispatch(List.of("favorites", "exists", "_id"), 0, 1, 1, this::exists);
        registry.addDispatch(List.of("favorites", "changed"), 0, 0, 0, null);
        registry.addDispatch(List.of("jivefavorites", "_cmd"), 1, 0, 1, this::jiveFavoritesCommand);
    }

    /**
     * Perl: cliAdd — favorites add url: title: [type: icon: parser: item_id:], favorites addlevel title: [item_id:];
     * at item_id (before the favorite there), else at the end of the top level
     */
    public void add(Request request) {
        String command = request.getOperation().getSubCommand();
        String url = request.getParam("url");
        String title = request.getParam("title");
        String icon = request.getParam("icon");
        Optional<FavoritePath> at = FavoritePath.parse(request.getParam("item_id"));

        Favorite favorite;
        if ("add".equals(command) && title != null && url != null) {
            favorite = Favorite.entry(title, url, UrlKind.ofType(request.getParam("type")), present(icon),
                    present(request.getParam("parser")));
        } else if ("addlevel".equals(command) && title != null) {
            favorite = Favorite.folder(title);
        } else {
            LOGGER.info("can't perform {} bad title or url", command);
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Optional<FavoritePath> added = at.flatMap(path -> favorites.insert(path, favorite));
        if (added.isEmpty()) {
            LOGGER.info("index {} invalid", request.getParam("item_id"));
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        Favorite stored = favorites.at(added.get()).orElse(favorite);
        String savedTitle = stored.title();
        String savedUrl = stored.url().orElse(url);
        LOGGER.info("added {} at index {}", savedTitle, added.get());
        request.addResult("count", 1);
        if (url != null && !Objects.equals(savedUrl, url)) request.addResult("title", savedTitle);
        if (request.getParams().get("hotkey") != null) {
            LOGGER.error("hotkeys (presets) can no longer be set with this command");
        }
        // Perl: show feedback to jive — the icon given, else the one of the URL ($favs->icon($url))
        String shown = stored.image()
                .orElseGet(() -> savedUrl != null ? favoritesMenu.icon(savedUrl) : null);
        popup(request, new Popup.Added(translations.text("FAVORITES_ADDING"), savedTitle, Popup.Badge.FAVORITE, shown));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: cliDelete — favorites delete item_id: | url: [title:] */
    public void delete(Request request) {
        String url = request.getParam("url");
        String title = request.getParam("title");
        Optional<FavoritePath> at = FavoritePath.parse(request.getParam("item_id"))
                .filter(path -> request.getParam("item_id") != null && favorites.at(path).isPresent());
        // what the popup names: the title or URL asked with, else the title of the favorite at the index (a folder
        // deleted by its index has neither — the popup once failed on the missing name and the answer never came);
        // if the URL resolved to a different bookmarked URL, report the stored favorite's title.
        Optional<Favorite> target = at.flatMap(favorites::at)
                .or(() -> url != null && !url.isEmpty() ? favorites.find(url).flatMap(favorites::at) : Optional.empty());
        if (at.isPresent()) {
            favorites.delete(at.get());
        } else if (url != null && !url.isEmpty()) {
            favorites.deleteUrl(url);
        } else {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        boolean resolvedBookmark = url != null && target.flatMap(Favorite::url).filter(u -> !u.equals(url)).isPresent();
        String shown = resolvedBookmark ? target.get().title()
                : title != null && !title.isEmpty() ? title
                : url != null && !url.isEmpty() ? url : target.map(Favorite::title).orElse("");
        if (resolvedBookmark) request.addResult("title", target.get().title());
        // Perl: show feedback if this action came from jive cometd session
        popup(request, new Popup.Text(List.of(translations.text("FAVORITES_DELETING"), shown)));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: cliRename — favorites rename item_id: title: */
    public void rename(Request request) {
        String index = request.getParam("item_id");
        String title = request.getParam("title");
        Optional<FavoritePath> at = FavoritePath.parse(index).filter(path -> index != null);
        if (at.isEmpty() || title == null || !favorites.rename(at.get(), title)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        LOGGER.info("rename index {} to {}", index, title);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: cliMove — favorites move from_id: to_id: */
    public void move(Request request) {
        Optional<FavoritePath> from = FavoritePath.parse(request.getParam("from_id"));
        Optional<FavoritePath> to = FavoritePath.parse(request.getParam("to_id"));
        if (from.isEmpty() || to.isEmpty() || !favorites.move(from.get(), to.get())) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: cliExists — favorites exists &lt;track id or URL&gt;: exists 1 and the index, or exists 0 */
    public void exists(Request request) {
        String id = request.getParam("_id");
        String url = id;
        if (id != null && id.matches("\\d+")) {
            TrackItem track = trackService.find(Long.parseLong(id));
            if (track == null) {
                request.setStatus(RequestStatus.BAD_PARAMS);
                return;
            }
            url = track.url();
        }
        Optional<FavoritePath> index = url != null ? favorites.find(url) : Optional.empty();
        if (index.isPresent()) {
            request.addResult("exists", 1);
            request.addResult("index", index.get().toString());
        } else {
            request.addResult("exists", 0);
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['jivefavorites', _cmd] — Perl: Jive.pm jiveFavoritesCommand. set_preset: [jivefavorites set_preset key:N
     * favorites_url:… favorites_title:… favorites_type:… icon:…] or playlist_index:… for the playing entry; key 0 is
     * preset 10; the core saves it (core.screen.Presets). add and delete ask back: Cancel, or Add/Delete with the
     * title, which runs favorites add|delete.
     */
    public void jiveFavoritesCommand(Request request) {
        String command = request.getParam("_cmd");
        if (command == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        if (command.equals("set_preset")) {
            setPreset(request);
        } else {
            askBack(request, command);
        }
    }

    /** Perl: jiveFavoritesCommand set_preset */
    private void setPreset(Request request) {
        Player client = request.getPlayer();
        int preset = (int) PerlUtils.toNumber(request.getParam("key"));
        if (preset == 0) preset = 10;
        Optional<String> parser = Optional.ofNullable(request.getParam("parser"));
        // favorite needs to be saved as either a playlist or default to audio
        UrlKind kind = "playlist".equals(request.getParam("favorites_type")) ? UrlKind.PLAYLIST : UrlKind.AUDIO;
        // Unlike Perl: the picture the entry sent in its presetParams (a station's logo) is kept with the preset
        Playable chosen = new Playable(request.getParam("favorites_url"), request.getParam("favorites_title"), kind,
                parser, Optional.ofNullable(request.getParam("icon")));

        // if playlist_index is sent, that's for the current NP track, derive everything you need from it
        Object playlistIndex = request.getParams().get("playlist_index");
        if (playlistIndex != null) {
            int index = (int) PerlUtils.toNumber(playlistIndex);
            Optional<Playable> playing = client.playback().flatMap(playback -> playback.playable(index));
            if (playing.isPresent()) {
                chosen = new Playable(playing.get().url(), playing.get().title(), UrlKind.AUDIO, parser,
                        playing.get().image());
            }
        }

        if (chosen.title() == null || chosen.url() == null) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }
        Playable saved = presets.store(client.id(), preset, chosen);
        Display.showBriefly(client, DisplayParts.ofPopup(new Popup.Play(List.of(
                translations.text(client.profile(), "PRESET_ADDING", preset), saved.title()))), 0);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: jiveFavoritesCommand for add and delete — the menu that asks back */
    private void askBack(Request request, String command) {
        String title = request.getParam("title");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("title", title);
        params.put("url", request.getParam("url"));
        params.put("type", request.getParam("type"));
        params.put("parser", request.getParam("parser"));
        if (request.getParam("icon") != null) params.put("icon", request.getParam("icon"));
        if (request.getParams().get("item_id") != null) params.put("item_id", request.getParam("item_id"));
        List<Map<String, Object>> menu = List.of(
                map("text", translations.text("CANCEL"),
                        "actions", map("go", map("player", 0, "cmd", List.of("jiveblankcommand"))),
                        "nextWindow", "parent"),
                // Perl: $client->string($token) . ' ' . $title — the token is ADD or DELETE
                map("text", translations.text(command.toUpperCase(Locale.ROOT)) + " " + title,
                        "actions", map("go", map("player", 0, "cmd", List.of("favorites", command), "params", params)),
                        "nextWindow", "grandparent"));
        request.addResult("offset", 0);
        request.addResult("count", 2);
        request.addResult("item_loop", menu);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: OpmlFavorites save — notify favorites changed */
    @EventListener
    public void changed(SettingsChanged.Global<FavoriteList> event) {
        notifier.notify(null,Operation.of("favorites", "changed", false), null);
    }

    /** Perl: if ($request->source && $request->source =~ /\/slim\/request/) — feedback only to a Jive session */
    private static void popup(Request request, Popup popup) {
        Player client = request.getPlayer();
        if (client != null && request.getSource() != null && request.getSource().contains("/slim/request")) {
            Display.showBriefly(client, DisplayParts.ofPopup(popup), 0);
        }
    }

    /** Builds an insertion-ordered map from key/value pairs (a Perl hash literal) */
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Optional<String> present(String value) {
        return value == null || value.isEmpty() ? Optional.empty() : Optional.of(value);
    }
}
