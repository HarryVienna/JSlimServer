package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The favorites of the server, shared by all players (Perl: Slim::Plugin::Favorites::OpmlFavorites — "favorites are
 * shared by all clients"). Every change goes through {@link SettingsStore#update}, one after the other, and is
 * reported as the SettingsChanged of {@link FavoriteList#AREA} (Perl: save — notify favorites changed).
 * <p>
 * Unlike Perl: Perl keeps an index URL → position and rebuilds it after every save and rescan; here a lookup walks the
 * tree, which is small.
 */
@Component
public class Favorites {

    private static final Logger LOGGER = LoggerFactory.getLogger(Favorites.class);

    /** Perl: Bug 3362, ignore sessionID's within URLs (Live365) */
    private static final Pattern SESSION_ID = Pattern.compile("\\?sessionid.+", Pattern.CASE_INSENSITIVE);

    /** Where a new favorite goes: the folder (its path; the top level: empty) and the position in it (null: the end) */
    private record Slot(List<Integer> folder, Integer index) {
    }

    private final SettingsStore store;
    private final RemoteTracks remoteTracks;
    private final ProtocolHandlers protocols;

    public Favorites(SettingsStore store, RemoteTracks remoteTracks, ProtocolHandlers protocols) {
        this.store = store;
        this.remoteTracks = remoteTracks;
        this.protocols = Objects.requireNonNull(protocols, "protocols");
    }

    /** The top level (Perl: toplevel) */
    public List<Favorite> top() {
        return store.get(FavoriteList.AREA).items();
    }

    /** The favorite at this path (Perl: entry); none for the top level or a path that leads nowhere */
    public Optional<Favorite> at(FavoritePath path) {
        return at(top(), path);
    }

    /**
     * Perl: findUrl — where the URL is a favorite; if it is there more than once, the last one (Perl's index keeps the
     * last it saw)
     */
    public Optional<FavoritePath> find(String url) {
        String resolved = resolveUrl(url);
        if (resolved == null) return Optional.empty();
        String key = withoutSessionId(resolved);
        AtomicReference<FavoritePath> found = new AtomicReference<>();
        walk(top(), FavoritePath.TOP, (path, favorite) -> {
            if (favorite.url().filter(key::equals).isPresent()) found.set(path);
        });
        return Optional.ofNullable(found.get());
    }

    /** Perl: all — the favorites that play (audio and playlists), from all folders, in order */
    public List<Favorite> all() {
        List<Favorite> playable = new ArrayList<>();
        walk(top(), FavoritePath.TOP, (path, favorite) -> {
            if (favorite.kind().filter(k -> k == UrlKind.AUDIO || k == UrlKind.PLAYLIST).isPresent())
                playable.add(favorite);
        });
        return playable;
    }

    /**
     * Perl: add — makes the URL a favorite at the end of the top level, unless it is one already; where it is. An
     * .opml URL is a menu to browse. It keeps the picture of what is added (a station's logo) as its icon.
     */
    public FavoritePath add(Playable playable) {
        Playable target = resolve(playable);
        String clean = withoutSessionId(target.url());
        AtomicReference<FavoritePath> path = new AtomicReference<>();
        update(items -> {
            Optional<FavoritePath> existing = find(items, clean);
            if (existing.isPresent()) {
                LOGGER.info("Url already exists in favorites as index {}", existing.get());
                path.set(existing.get());
                return items;
            }
            UrlKind actual = clean.endsWith(".opml") ? UrlKind.LINK : target.kind();
            path.set(FavoritePath.of(items.size()));
            return with(items, items.size(),
                    Favorite.entry(target.title(), clean, actual, target.image(), target.parser()));
        });
        return path.get();
    }

    /**
     * Perl: favorites add / addlevel — puts the favorite at this position, before the one there; a position after
     * the last of its folder, or the top level itself, puts it at the end. Also a URL that is a favorite already.
     *
     * @return where it went; none if the path does not lead into a folder
     */
    public Optional<FavoritePath> insert(FavoritePath at, Favorite favorite) {
        Favorite target = resolve(favorite);
        AtomicReference<FavoritePath> path = new AtomicReference<>();
        update(items -> {
            Optional<Slot> slot = slot(items, at.indices(), true);
            if (slot.isEmpty()) return items;
            return changeFolder(items, slot.get().folder(), level -> {
                int index = slot.get().index() != null ? slot.get().index() : level.size();
                path.set(new FavoritePath(slot.get().folder()).child(index));
                return with(level, index, target);
            });
        });
        return Optional.ofNullable(path.get());
    }

    private String resolveUrl(String url) {
        return url == null ? null : protocols.bookmark(url).map(ProtocolHandler.Bookmark::url).orElse(url);
    }

    private Playable resolve(Playable playable) {
        if (playable.url() == null) return playable;
        return protocols.bookmark(playable.url())
                .map(b -> new Playable(b.url(), b.title(), playable.kind(), playable.parser(),
                        playable.image().or(() -> Optional.ofNullable(b.image()))))
                .orElse(playable);
    }

    private Favorite resolve(Favorite favorite) {
        if (favorite.url().isEmpty()) return favorite;
        return protocols.bookmark(favorite.url().get())
                .map(b -> Favorite.entry(b.title(), withoutSessionId(b.url()), favorite.kind().orElse(UrlKind.AUDIO),
                        favorite.image().or(() -> Optional.ofNullable(b.image())), favorite.parser()))
                .orElse(favorite);
    }

    /** The level with a new favorite at the index */
    private List<Favorite> with(List<Favorite> level, int index, Favorite favorite) {
        List<Favorite> longer = new ArrayList<>(level);
        longer.add(index, withImage(favorite));
        return longer;
    }

    /**
     * A stream added without a picture keeps the one the server knows for its URL: the info menu of a client names
     * only the URL and the title (Perl: the cache remote_image_$url, asked whenever the favorites are shown)
     */
    private Favorite withImage(Favorite favorite) {
        if (favorite.image().isPresent()) return favorite;
        return favorite.url().map(remoteTracks::fetch).map(RemoteTrack::getImage).map(favorite::withImage).orElse(favorite);
    }

    /** Perl: deleteIndex — false if there is no favorite at the path */
    public boolean delete(FavoritePath at) {
        AtomicReference<Boolean> done = new AtomicReference<>(false);
        update(items -> {
            if (at(items, at).isEmpty()) return items;
            done.set(true);
            return changeFolder(items, parent(at), level -> {
                List<Favorite> shorter = new ArrayList<>(level);
                shorter.remove((int) last(at));
                return shorter;
            });
        });
        if (done.get()) LOGGER.info("Removed entry at index {}", at);
        return done.get();
    }

    /** Perl: deleteUrl — false if the URL is no favorite */
    public boolean deleteUrl(String url) {
        Optional<FavoritePath> at = find(url);
        if (at.isEmpty()) {
            LOGGER.warn("Can't delete {} index does not exist", url);
            return false;
        }
        return delete(at.get());
    }

    /** Perl: favorites rename — false if there is no favorite at the path */
    public boolean rename(FavoritePath at, String title) {
        AtomicReference<Boolean> done = new AtomicReference<>(false);
        update(items -> {
            Optional<Favorite> favorite = at(items, at);
            if (favorite.isEmpty()) return items;
            done.set(true);
            return changeFolder(items, parent(at), level -> {
                List<Favorite> renamed = new ArrayList<>(level);
                renamed.set(last(at), favorite.get().withTitle(title));
                return renamed;
            });
        });
        return done.get();
    }

    /**
     * Perl: favorites move — both positions are found in the tree as it is (level($from, 1), level($to, 1)); then the
     * favorite is taken out of its folder and put into the target folder at the target position, which in the same
     * folder counts after taking it out.
     * <p>
     * Unlike Perl: Perl moves the first entry of the folder when there is none at from, puts it first when there is
     * none at to, and loses it when to lies inside it; here such a move does nothing, and a target after the last
     * puts it at the end.
     *
     * @return false if from is no favorite, to leads into no folder or into the moved one
     */
    public boolean move(FavoritePath from, FavoritePath to) {
        AtomicReference<Boolean> done = new AtomicReference<>(false);
        update(items -> {
            Optional<Favorite> moved = at(items, from);
            Optional<Slot> slot = slot(items, to.indices(), true);
            boolean intoItself = to.indices().size() > from.indices().size() && startsWith(to.indices(), from.indices());
            if (moved.isEmpty() || to.isTop() || slot.isEmpty() || intoItself) return items;
            List<Favorite> without = changeFolder(items, parent(from), level -> {
                List<Favorite> shorter = new ArrayList<>(level);
                shorter.remove((int) last(from));
                return shorter;
            });
            // the target folder moves up one place if the favorite came out of a folder above it, before it
            List<Integer> folder = new ArrayList<>(slot.get().folder());
            List<Integer> fromFolder = parent(from);
            if (fromFolder.size() < folder.size() && startsWith(folder, fromFolder)
                    && folder.get(fromFolder.size()) > last(from)) {
                folder.set(fromFolder.size(), folder.get(fromFolder.size()) - 1);
            }
            done.set(true);
            return changeFolder(without, folder, level -> {
                List<Favorite> longer = new ArrayList<>(level);
                Integer index = slot.get().index();
                longer.add(index != null && index <= longer.size() ? index : longer.size(), moved.get());
                return longer;
            });
        });
        if (done.get()) LOGGER.info("moving item from index {} to index {}", from, to);
        return done.get();
    }

    // =================================================================================================================
    // The tree
    // =================================================================================================================

    private void update(UnaryOperator<List<Favorite>> change) {
        store.update(FavoriteList.AREA, list -> new FavoriteList(change.apply(list.items())));
    }

    private static String withoutSessionId(String url) {
        return SESSION_ID.matcher(url).replaceFirst("");
    }

    private static Optional<FavoritePath> find(List<Favorite> items, String url) {
        AtomicReference<FavoritePath> found = new AtomicReference<>();
        walk(items, FavoritePath.TOP, (path, favorite) -> {
            if (favorite.url().filter(url::equals).isPresent()) found.set(path);
        });
        return Optional.ofNullable(found.get());
    }

    /** Every favorite with its path, folders before their items */
    private static void walk(List<Favorite> level, FavoritePath at, BiConsumer<FavoritePath, Favorite> visit) {
        for (int i = 0; i < level.size(); i++) {
            Favorite favorite = level.get(i);
            visit.accept(at.child(i), favorite);
            if (favorite.isFolder()) walk(favorite.items(), at.child(i), visit);
        }
    }

    /** Perl: entry — through folders only; none for the top level */
    private static Optional<Favorite> at(List<Favorite> items, FavoritePath path) {
        if (path.isTop()) return Optional.empty();
        List<Favorite> level = items;
        Favorite favorite = null;
        for (int index : path.indices()) {
            if (level == null || index >= level.size()) return Optional.empty();
            favorite = level.get(index);
            level = favorite.isFolder() ? favorite.items() : null;
        }
        return Optional.of(favorite);
    }

    /**
     * Perl: level($index, 'contains') — the folder the path points into and the position in it if there is a
     * favorite at it; none if a step on the way is no folder
     */
    private static Optional<Slot> slot(List<Favorite> items, List<Integer> indices, boolean contains) {
        int count = indices.size() - (contains && !indices.isEmpty() ? 1 : 0);
        List<Favorite> level = items;
        List<Integer> folder = new ArrayList<>();
        int step = 0;
        while (count > 0 && indices.get(step) < level.size() && level.get(indices.get(step)).isFolder()) {
            folder.add(indices.get(step));
            level = level.get(indices.get(step)).items();
            step++;
            count--;
        }
        if (count > 0) return Optional.empty();
        Integer index = contains && step < indices.size() && indices.get(step) < level.size() ? indices.get(step) : null;
        return Optional.of(new Slot(folder, index));
    }

    /** The tree with the folder at the path changed */
    private static List<Favorite> changeFolder(List<Favorite> level, List<Integer> folder,
                                               UnaryOperator<List<Favorite>> change) {
        if (folder.isEmpty()) return change.apply(level);
        int index = folder.getFirst();
        List<Favorite> changed = new ArrayList<>(level);
        Favorite parent = level.get(index);
        changed.set(index, parent.withItems(changeFolder(parent.items(), folder.subList(1, folder.size()), change)));
        return changed;
    }

    private static List<Integer> parent(FavoritePath path) {
        return path.indices().subList(0, path.indices().size() - 1);
    }

    private static int last(FavoritePath path) {
        return path.indices().getLast();
    }

    private static boolean startsWith(List<Integer> path, List<Integer> prefix) {
        return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix);
    }
}
