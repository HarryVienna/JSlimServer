package net.haraldkreuzer.jslimserver.core.favorites;

import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The favorites of the server (Perl: Slim::Plugin::Favorites::OpmlFavorites and the cli commands) */
class FavoritesTest {

    @TempDir
    Path prefs;

    private final List<Object> events = new ArrayList<>();
    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final ProtocolHandlers protocols = mock(ProtocolHandlers.class);
    private SettingsStore store;
    private Favorites favorites;

    @BeforeEach
    void setUp() {
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), events::add);
        favorites = new Favorites(store, remoteTracks, protocols);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private static Favorite audio(String title) {
        return Favorite.entry(title, "file:///" + title + ".flac", UrlKind.AUDIO, Optional.empty(), Optional.empty());
    }

    private List<String> titles(List<Favorite> level) {
        return level.stream().map(Favorite::title).toList();
    }

    @Test
    void aStreamKeepsTheLogoTheServerKnowsForItsUrl() {
        remoteTracks.updateOrCreate("http://fm4/stream").describe("FM4", "http://fm4/logo.png");

        favorites.add(Playable.audio("http://fm4/stream", "FM4"));
        favorites.insert(FavoritePath.of(1), Favorite.entry("FM4 again", "http://fm4/stream", UrlKind.AUDIO,
                Optional.empty(), Optional.empty()));
        favorites.insert(FavoritePath.of(2), Favorite.entry("Own", "http://fm4/stream", UrlKind.AUDIO,
                Optional.of("http://own/logo.png"), Optional.empty()));
        favorites.add(Playable.audio("http://other/stream", "Other"));

        assertThat(favorites.top().stream().map(Favorite::image)).containsExactly(Optional.of("http://fm4/logo.png"),
                Optional.of("http://fm4/logo.png"), Optional.of("http://own/logo.png"), Optional.empty());
    }

    @Test
    void addKeepsAUrlOnce_atTheEndOfTheTopLevel() {
        // Perl: add — "if it is already a favorite, don't add it again return the existing entry"
        assertThat(favorites.add(new Playable("http://radio/a", "A", UrlKind.AUDIO, Optional.empty(), Optional.empty())))
                .isEqualTo(FavoritePath.of(0));
        assertThat(favorites.add(new Playable("http://radio/b?sessionid=42", "B", UrlKind.AUDIO, Optional.empty(),
                Optional.empty()))).isEqualTo(FavoritePath.of(1));
        assertThat(favorites.add(new Playable("http://radio/a", "A again", UrlKind.AUDIO, Optional.empty(), Optional.empty())))
                .isEqualTo(FavoritePath.of(0));
        // Bug 3362: the session id is no part of the URL
        assertThat(favorites.top().get(1).url()).hasValue("http://radio/b");
        assertThat(favorites.find("http://radio/b?sessionid=7")).hasValue(FavoritePath.of(1));
        assertThat(favorites.add(new Playable("http://dir/stations.opml", "Dir", UrlKind.AUDIO, Optional.empty(),
                Optional.empty()))).isEqualTo(FavoritePath.of(2));
        assertThat(favorites.top().get(2).kind()).hasValue(UrlKind.LINK);
        assertThat(titles(favorites.top())).containsExactly("A", "B", "Dir");
    }

    @Test
    void insertBeforeAPositionOrAtTheEnd_alsoTwice() {
        favorites.insert(FavoritePath.TOP, audio("a"));
        favorites.insert(FavoritePath.TOP, Favorite.folder("Radio"));
        assertThat(favorites.insert(FavoritePath.of(0), audio("first"))).hasValue(FavoritePath.of(0));
        assertThat(favorites.insert(FavoritePath.of(9), audio("a"))).hasValue(FavoritePath.of(3));
        // into the folder: before its first, then at its end
        assertThat(favorites.insert(FavoritePath.of(2, 0), audio("x"))).hasValue(FavoritePath.of(2, 0));
        assertThat(favorites.insert(FavoritePath.of(2, 5), audio("y"))).hasValue(FavoritePath.of(2, 1));
        // through an entry there is no way
        assertThat(favorites.insert(FavoritePath.of(0, 0), audio("z"))).isEmpty();

        assertThat(titles(favorites.top())).containsExactly("first", "a", "Radio", "a");
        assertThat(titles(favorites.at(FavoritePath.of(2)).orElseThrow().items())).containsExactly("x", "y");
        // the last of two equal URLs
        assertThat(favorites.find("file:///a.flac")).hasValue(FavoritePath.of(3));
    }

    @Test
    void deleteRenameAndTheEntriesThatPlay() {
        favorites.insert(FavoritePath.TOP, Favorite.folder("Radio"));
        favorites.insert(FavoritePath.of(0, 0), audio("x"));
        favorites.insert(FavoritePath.TOP, Favorite.entry("List", "db:album.title=Meds", UrlKind.PLAYLIST,
                Optional.empty(), Optional.empty()));
        favorites.insert(FavoritePath.TOP, Favorite.entry("Feed", "http://feed.opml", UrlKind.LINK,
                Optional.empty(), Optional.empty()));

        assertThat(favorites.all()).extracting(Favorite::title).containsExactly("x", "List");
        assertThat(favorites.rename(FavoritePath.of(0), "Stations")).isTrue();
        assertThat(favorites.rename(FavoritePath.of(7), "nothing")).isFalse();
        assertThat(favorites.delete(FavoritePath.of(0, 0))).isTrue();
        assertThat(favorites.delete(FavoritePath.of(0, 0))).isFalse();
        assertThat(favorites.deleteUrl("db:album.title=Meds")).isTrue();
        assertThat(titles(favorites.top())).containsExactly("Stations", "Feed");
        assertThat(favorites.at(FavoritePath.of(0)).orElseThrow().items()).isEmpty();
    }

    @Test
    void moveWithinAFolderAndBetweenFolders() {
        for (String title : List.of("a", "b", "c")) favorites.insert(FavoritePath.TOP, audio(title));
        favorites.insert(FavoritePath.TOP, Favorite.folder("F"));
        // Perl: splice out, then splice in at to (counted after taking it out)
        assertThat(favorites.move(FavoritePath.of(0), FavoritePath.of(2))).isTrue();
        assertThat(titles(favorites.top())).containsExactly("b", "c", "a", "F");
        // into the folder that moves up one place when b is taken out before it
        assertThat(favorites.move(FavoritePath.of(0), FavoritePath.of(3, 0))).isTrue();
        assertThat(titles(favorites.top())).containsExactly("c", "a", "F");
        assertThat(titles(favorites.at(FavoritePath.of(2)).orElseThrow().items())).containsExactly("b");
        // out of the folder again, to the end
        assertThat(favorites.move(FavoritePath.of(2, 0), FavoritePath.of(9))).isTrue();
        assertThat(titles(favorites.top())).containsExactly("c", "a", "F", "b");
        // no favorite at from, a folder into itself
        assertThat(favorites.move(FavoritePath.of(8), FavoritePath.of(0))).isFalse();
        assertThat(favorites.move(FavoritePath.of(2), FavoritePath.of(2, 0))).isFalse();
    }

    @Test
    void theFavoritesAreKeptInTheirFile_everyChangeIsReported() throws Exception {
        favorites.insert(FavoritePath.TOP, Favorite.folder("Radio"));
        favorites.insert(FavoritePath.of(0, 0), Favorite.entry("FM4", "http://fm4/stream", UrlKind.AUDIO,
                Optional.of("http://fm4/logo.png"), Optional.empty()));
        store.close();

        // the favorites and nothing derived from them (whether one is a folder follows from its URL)
        assertThat(Files.readString(prefs.resolve("favorites.yaml"))).contains("FM4").contains("http://fm4/stream")
                .doesNotContain("folder:");
        SettingsStore again = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
        assertThat(new Favorites(again, remoteTracks, protocols).at(FavoritePath.of(0, 0)).orElseThrow().image()).hasValue("http://fm4/logo.png");
        again.close();
        assertThat(events).hasSize(2);
    }

    @Test
    void bookmarkResolutionAppliesAtTheStorageBoundaryForAddInsertFindAndDelete() {
        String sessionUrl = "spotifyconnect://00:04:20:12:34:56";
        String playlistUrl = "spotify:playlist:37i9dQZEVXcUELAUJj45OP";
        when(protocols.bookmark(sessionUrl)).thenReturn(Optional.of(
                new ProtocolHandler.Bookmark(playlistUrl, "Discover Weekly", "https://i.scdn.co/cover")));

        // add resolves URL, title and cover
        FavoritePath added = favorites.add(Playable.audio(sessionUrl, "Current Song"));
        Favorite stored = favorites.at(added).orElseThrow();
        assertThat(stored.url()).contains(playlistUrl);
        assertThat(stored.title()).isEqualTo("Discover Weekly");
        assertThat(stored.image()).contains("https://i.scdn.co/cover");

        // find resolves session URL to the stored bookmark
        assertThat(favorites.find(sessionUrl)).contains(added);
        assertThat(favorites.find(playlistUrl)).contains(added);

        // deleteUrl resolves session URL and deletes the stored bookmark
        assertThat(favorites.deleteUrl(sessionUrl)).isTrue();
        assertThat(favorites.find(playlistUrl)).isEmpty();

        // insert resolves URL, title and cover as well
        FavoritePath inserted = favorites.insert(FavoritePath.TOP,
                Favorite.entry("Current Song", sessionUrl, UrlKind.AUDIO, Optional.empty(), Optional.empty())).orElseThrow();
        Favorite fromInsert = favorites.at(inserted).orElseThrow();
        assertThat(fromInsert.url()).contains(playlistUrl);
        assertThat(fromInsert.title()).isEqualTo("Discover Weekly");
        assertThat(fromInsert.image()).contains("https://i.scdn.co/cover");
    }

    @Test
    void paths() {
        assertThat(FavoritePath.parse("2.0.1")).hasValue(FavoritePath.of(2, 0, 1));
        assertThat(FavoritePath.parse("")).hasValue(FavoritePath.TOP);
        assertThat(FavoritePath.parse(null)).hasValue(FavoritePath.TOP);
        assertThat(FavoritePath.parse("a.1")).isEmpty();
        assertThat(FavoritePath.of(2, 0, 1)).hasToString("2.0.1");
    }
}
