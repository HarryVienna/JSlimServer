package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.favorites.FavoritesMenu;
import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumSort;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.SearchField;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef.TrackSearch;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryList;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.control.dispatch.BrowseFilterCodec;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * My Music as the LMS answers it (Perl: BrowseLibrary cliQuery with XMLBrowser): the address of a list from the
 * parameters, and a list as Jive and CLI answer.
 */
class BrowseLibraryRequestsTest {

    private final MyMusic myMusic = mock(MyMusic.class);
    private final FavoritesMenu favoritesMenu = mock(FavoritesMenu.class);
    private final BrowseJiveAdapter adapter = new BrowseJiveAdapter(TestTexts.MENU_TEXTS, TestTexts.TRANSLATIONS);
    private final BrowseTreeNavigator navigator = new BrowseTreeNavigator(myMusic, TestTexts.MENU_TEXTS, adapter);
    private final BrowseLibraryRequests renderer = new BrowseLibraryRequests(navigator,
            TestJiveSupport.of(TouchToPlay.REPLACE), null, null,
            new JiveMenuRenderer(TestJiveSupport.of(TouchToPlay.REPLACE), TestTexts.MENU_TEXTS, TestTexts.TRANSLATIONS,
                    mock(Favorites.class), null),
            null, favoritesMenu, null, null, null, null, null);

    private static Map<String, Object> params(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void theJiveAlbumOrderWinsOverTheOrderAskedForExceptForNewAndRandom() {
        assertThat(BrowseFilterCodec.ref(params("mode", "albums", "sort", "artflow"), AlbumSort.ALBUM))
                .isEqualTo(new LibraryRef.Albums(LibraryFilter.NONE, AlbumSort.ALBUM, null));
        assertThat(BrowseFilterCodec.ref(params("mode", "albums", "sort", "artflow"), null))
                .isEqualTo(new LibraryRef.Albums(LibraryFilter.NONE, AlbumSort.ARTFLOW, null));
        assertThat(BrowseFilterCodec.ref(params("mode", "albums", "sort", "new"), AlbumSort.ALBUM))
                .isEqualTo(new LibraryRef.Albums(LibraryFilter.NONE, AlbumSort.NEW, null));
    }

    @Test
    void theSearchTagsBecomeTheFilterAndBack() {
        LibraryRef ref = BrowseFilterCodec.ref(params("mode", "tracks", "artist_id", "161", "album_id", "33",
                "role_id", "ALBUMARTIST", "year", "0"), null);
        LibraryFilter filter = LibraryFilter.NONE.withArtist(161L).withAlbum(33L)
                .withRoles(List.of(ContributorRole.ALBUMARTIST));
        assertThat(ref).isEqualTo(new LibraryRef.Tracks(filter, TrackSort.ALBUMTRACK, null));
        assertThat(BrowseFilterCodec.params(filter))
                .containsExactly(Map.entry("artist_id", "161"), Map.entry("album_id", "33"),
                        Map.entry("role_id", "ALBUMARTIST"));
        assertThat(BrowseFilterCodec.params(LibraryFilter.NONE.withOnlineArtists(true)))
                .containsExactly(Map.entry("include_online_only_artists", "1"));
        assertThat(BrowseFilterCodec.ref(params("mode", "vaalbums"), null)).isNull();
    }

    @Test
    void theAllSongsOfASearchAreReadBackFromItsSql() {
        LibraryRef ref = BrowseFilterCodec.ref(params("mode", "tracks", "sort", "albumtrack",
                "search", "sql=(contributors.namesearch LIKE 'THE%' OR contributors.namesearch LIKE '% THE%')"), null);
        assertThat(ref).isEqualTo(new LibraryRef.Tracks(LibraryFilter.NONE, TrackSort.ALBUMTRACK,
                new TrackSearch.Patterns(SearchField.ARTIST, List.of("THE%", "% THE%"))));
        // a search of words has no album order
        assertThat(BrowseFilterCodec.ref(params("mode", "tracks", "search", "love"), null))
                .isEqualTo(new LibraryRef.Tracks(LibraryFilter.NONE, null, new TrackSearch.Words("love")));
    }

    /** The album artists Kasabian and Muse, and All Albums */
    private void artists() {
        LibraryFilter albumArtists = LibraryFilter.NONE.withRoles(List.of(ContributorRole.ALBUMARTIST));
        List<BrowseNode> items = List.of(
                artist(161, "Kasabian", "K", albumArtists), artist(288, "Muse", "M", albumArtists),
                new LibraryEntry(MenuText.token("ALL_ALBUMS"), null, null, null, new LibraryObject.AllAlbums(),
                        new LibraryRef.Albums(albumArtists.withOnlineArtists(true), null, null),
                        new LibraryRef.Tracks(albumArtists.withOnlineArtists(true), TrackSort.ALBUMTRACK, null)));
        when(myMusic.open(any(), any())).thenReturn(new LibraryList(null, albumArtists,
                range -> new ListPage<>(items, 3), count -> List.of(), Optional::empty));
    }

    private static BrowseNode artist(long id, String name, String key, LibraryFilter filter) {
        return new LibraryEntry(MenuText.text(name), null, null, key, new LibraryObject.Artist(id, name),
                new LibraryRef.Albums(filter.withArtist(id), null, null),
                new LibraryRef.Tracks(filter.withArtist(id), TrackSort.ALBUMTRACK, null));
    }

    private Request request(Object... params) {
        Map<String, Object> p = new HashMap<>(Map.of("_index", 0, "_quantity", 200));
        for (int i = 0; i < params.length; i += 2) p.put((String) params[i], params[i + 1]);
        Request request = new Request(null, Operation.of("browselibrary", "items", true), p);
        renderer.cliQuery(request);
        return request;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loop(Request request, String name) {
        return (List<Map<String, Object>>) request.getResult(name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    /**
     * Perl: XMLBrowser cliQuery, bug 14100 — a newWindow request of SqueezePlay has tagged params where _index and
     * _quantity belong; they are taken as params, the page is 0 and 200. For every feed, here the favorites.
     */
    @Test
    void taggedParamsInIndexAndQuantityAreParams_alsoForTheFavorites() {
        when(favoritesMenu.menu("Meds", true)).thenReturn(new BrowseNode.Folder(MenuText.text("Favorites"), List.of()));
        Request request = new Request(null, Operation.of("favorites", "items", true),
                new HashMap<>(Map.of("_index", "search:Meds", "_quantity", "menu:1")));

        renderer.favorites(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(request.getParams()).containsEntry("search", "Meds").containsEntry("menu", "1")
                .containsEntry("_index", 0).containsEntry("_quantity", 200);
    }

    @Test
    void theArtistsOnJiveGoToTheirAlbumsWithTheirIdAsCommonParam() {
        artists();
        Request request = request("mode", "artists", "role_id", "ALBUMARTIST", "menu", 1);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(request.getResult("count")).isEqualTo(3);
        Map<String, Object> actions = map(map(request.getResult("base")).get("actions"));
        assertThat(map(actions.get("go"))).containsEntry("cmd", List.of("browselibrary", "items"))
                .containsEntry("params", Map.of("mode", "albums", "role_id", "ALBUMARTIST", "menu", 1))
                .containsEntry("itemsParams", "commonParams");
        assertThat(map(actions.get("more"))).containsEntry("cmd", List.of("artistinfo", "items"));
        assertThat(actions).containsKey("set-preset-0");

        Map<String, Object> kasabian = loop(request, "item_loop").getFirst();
        assertThat(kasabian).containsEntry("type", "playlist").containsEntry("text", "Kasabian")
                .containsEntry("commonParams", Map.of("artist_id", "161")).containsEntry("textkey", "K")
                .doesNotContainKey("params");
        assertThat(map(kasabian.get("presetParams"))).containsEntry("favorites_url", "db:contributor.name=Kasabian")
                .containsEntry("favorites_type", "playlist");

        Map<String, Object> all = loop(request, "item_loop").get(2);
        assertThat(map(map(all.get("actions")).get("go")).get("params"))
                .isEqualTo(Map.of("mode", "albums", "role_id", "ALBUMARTIST", "include_online_only_artists", "1",
                        "menu", 1));
        assertThat(map(all.get("actions"))).containsEntry("more", "none");
        assertThat(map(request.getResult("window"))).containsEntry("windowStyle", "text_list");
    }

    @Test
    void theArtistsOnTheCliHaveIdsByPosition() {
        artists();
        Request request = request("mode", "artists", "role_id", "ALBUMARTIST");
        List<Map<String, Object>> items = loop(request, "loop_loop");
        assertThat(items.getFirst()).containsEntry("id", "0").containsEntry("name", "Kasabian")
                .containsEntry("type", "playlist").containsEntry("isaudio", 1).containsEntry("hasitems", 1);
        assertThat(items.get(2)).containsEntry("id", "2")
                .containsEntry("name", TestTexts.MENU_TEXTS.render(MenuText.token("ALL_ALBUMS"), TextForm.FULL));
        assertThat(request.getResult("count")).isEqualTo(3);
    }

    @Test
    void anEmptyListOfTheLibraryShowsEmpty() {
        when(myMusic.open(any(), any())).thenReturn(new LibraryList(null, LibraryFilter.NONE,
                range -> new ListPage<>(List.of(), 0), count -> List.of(), Optional::empty));
        Request request = request("mode", "playlists");
        assertThat(request.getResult("count")).isEqualTo(1);
        assertThat(loop(request, "loop_loop").getFirst()).containsEntry("type", "text").doesNotContainKey("name")
                .containsKey("title").containsEntry("isaudio", 0).containsEntry("hasitems", 0);
    }

    @Test
    void anUnknownModeIsABadRequest() {
        Request request = request("mode", "vaalbums", "menu", 1);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    // =================================================================================================================
    // the feed of a plugin (Perl OPMLBased cliQuery)
    // =================================================================================================================

    private final AtomicInteger listRead = new AtomicInteger();

    private MenuFeed demoFeed() {
        BrowseNode station = new BrowseNode.UrlEntry(MenuText.text("SWR3"), "demo://swr3",
                UrlKind.AUDIO,
                new Image.Url("https://example.org/swr3.png"));
        return MenuFeed.home("demo", "demo", "PLUGIN_DEMO", 20, "html/images/radio.png",
                context -> new BrowseNode.Folder(MenuText.text("Demo"), List.of(
                        new BrowseNode.Search(MenuText.text("Search"),
                                words -> List.of(new BrowseNode.UrlEntry(MenuText.text("Found " + words), "demo://x",
                                        UrlKind.AUDIO, null))),
                        new BrowseNode.Lazy(MenuText.text("Popular"), () -> {
                            listRead.incrementAndGet();
                            return List.of(station);
                        }),
                        new BrowseNode.Text(MenuText.text("A note")))));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> feedItems(Object... params) {
        Map<String, Object> p = new HashMap<>(Map.of("_index", 0, "_quantity", 200));
        for (int i = 0; i < params.length; i += 2) p.put((String) params[i], params[i + 1]);
        Request request = new Request(null, Operation.of("demo", "items", true), p);
        renderer.feed(demoFeed(), request);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        return (List<Map<String, Object>>) request.getResult("loop_loop");
    }

    @Test
    void theTopOfAFeedHasItsSearchItsListsAndItsLines_aListIsOnlyReadWhenItIsOpened() {
        List<Map<String, Object>> top = feedItems();

        assertThat(top).extracting(i -> i.get("name") + "=" + i.get("type"))
                .containsExactly("Search=search", "Popular=link", "A note=text");
        assertThat(listRead).hasValue(0);
    }

    @Test
    void anOpenedListShowsItsStationsAsAudioWithTheirIcon() {
        List<Map<String, Object>> popular = feedItems("item_id", "1");

        assertThat(popular).singleElement().satisfies(station -> assertThat(station)
                .containsEntry("name", "SWR3").containsEntry("type", "audio").containsEntry("isaudio", 1)
                .containsEntry("image", "https://example.org/swr3.png").containsEntry("id", "1.0"));
        assertThat(listRead).hasValue(1);
    }

    @Test
    void theSearchGetsTheWordsOfTheClient() {
        List<Map<String, Object>> found = feedItems("item_id", "0", "search", "bayern");

        assertThat(found).singleElement().satisfies(entry -> assertThat(entry)
                .containsEntry("name", "Found bayern").containsEntry("id", "0_bayern.0"));
    }
}
