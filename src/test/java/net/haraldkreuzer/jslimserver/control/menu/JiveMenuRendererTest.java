package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.TouchToPlay;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * A menu of the core as the LMS answers it to Jive and the CLI (Perl: Slim::Control::XMLBrowser cliQuery for the
 * items of Slim::Menu::FolderInfo, TrackInfo, AlbumInfo, ArtistInfo, PlaylistInfo, SystemInfo).
 */
class JiveMenuRendererTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private final JiveMenuRenderer renderer = new JiveMenuRenderer(TestJiveSupport.of(TouchToPlay.PROTECT_UNLESS_RADIO), TestTexts.MENU_TEXTS, TestTexts.TRANSLATIONS,
            mock(Favorites.class), null);

    private static MenuText t(Object text) {
        return MenuText.text(text);
    }

    private Request render(DisplayEntry.Folder menu, Object... params) {
        return renderWithSlots(menu, 0, params);
    }

    private Request renderWithSlots(DisplayEntry.Folder menu, int reservedLeadingSlots, Object... params) {
        Map<String, Object> p = new HashMap<>(Map.of("_index", 0, "_quantity", 100));
        for (int i = 0; i < params.length; i += 2) p.put((String) params[i], params[i + 1]);
        Request request = new Request(null, Operation.of("trackinfo", "items", true), p);
        renderer.render("trackinfo", menu, request, reservedLeadingSlots);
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

    private Map<String, Object> only(DisplayEntry item) {
        return loop(render(new DisplayEntry.Folder(t("x"), List.of(item)), "menu", 1), "item_loop").getFirst();
    }

    @Test
    void playingAFolderLoadsItAndGoesToNowPlaying() {
        Request request = render(new DisplayEntry.Folder(t("Folder"), List.of(
                new DisplayEntry.Enqueue(t("Play"), new DisplayEntry.Playable.MusicFolder(42), MenuItem.Placement.PLAY),
                new DisplayEntry.Enqueue(t("Play next"), new DisplayEntry.Playable.MusicFolder(42), MenuItem.Placement.NEXT))),
                "menu", 1);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(request.getResult("title")).isEqualTo("Folder");
        assertThat(request.getResult("count")).isEqualTo(2);
        assertThat(map(request.getResult("window"))).containsEntry("windowStyle", "text_list");

        Map<String, Object> play = loop(request, "item_loop").get(0);
        assertThat(play).containsEntry("type", "text").containsEntry("text", "Play").containsEntry("style", "item_play")
                .containsEntry("addAction", "go").doesNotContainKey("action");
        Map<String, Object> go = map(map(play.get("actions")).get("go"));
        assertThat(go).containsEntry("player", 0).containsEntry("cmd", List.of("playlistcontrol"))
                .containsEntry("params", Map.of("folder_id", "42", "cmd", "load"))
                .containsEntry("nextWindow", "nowPlaying");
        assertThat(map(play.get("actions")).get("play")).isEqualTo(go);

        Map<String, Object> next = loop(request, "item_loop").get(1);
        assertThat(map(map(next.get("actions")).get("go")))
                .containsEntry("params", Map.of("folder_id", "42", "cmd", "insert")).containsEntry("nextWindow", "parent");
    }

    @Test
    void aTextHasNoActionAndADetailReadsLabelColonValue() {
        assertThat(only(new DisplayEntry.Text(t("Version: 8.3.0"))))
                .isEqualTo(Map.of("type", "text", "text", "Version: 8.3.0", "style", "itemNoAction", "action", "none"));
        assertThat(only(new DisplayEntry.Detail("TRACK_NUMBER", t(3))))
                .containsEntry("text", TEXTS.text("TRACK_NUMBER") + TEXTS.text("COLON") + " 3");
    }

    @Test
    void anAlbumPlaysWithTheFilterOfItsListAsItemActions() {
        Map<String, Object> play = only(new DisplayEntry.Enqueue(t("Play"), new DisplayEntry.Playable.Album(7,
                new DisplayEntry.ListScope(528L, null, null, null)), MenuItem.Placement.PLAY));

        Map<String, Object> actions = map(play.get("actions"));
        assertThat(actions).containsOnlyKeys("go", "play");
        assertThat(map(actions.get("go"))).containsEntry("cmd", List.of("playlistcontrol"))
                .containsEntry("params", Map.of("cmd", "load", "album_id", 7L, "artist_id", "528", "menu", 1))
                .containsEntry("nextWindow", "nowPlaying");
        assertThat(play).containsEntry("style", "itemplay").containsEntry("addAction", "go");
    }

    @Test
    void inThePlayQueueTheIndexIsTheStringOfTheRequest() {
        Map<String, Object> move = only(new DisplayEntry.QueueEntry(t("Play next"), new DisplayEntry.QueueOp.Move(5, 2)));
        assertThat(map(map(move.get("actions")).get("go")).get("cmd")).isEqualTo(List.of("playlist", "move", "5", 2));
        assertThat(move).doesNotContainKey("style");

        Map<String, Object> jump = only(new DisplayEntry.QueueEntry(t("Play"), new DisplayEntry.QueueOp.Jump(3)));
        assertThat(jump).containsEntry("style", "itemplay");
        assertThat(map(map(jump.get("actions")).get("go")).get("cmd")).isEqualTo(List.of("playlist", "jump", "3"));
    }

    @Test
    void browseLinksArePlaylistsWithTheirActionsAndAPreset() {
        Map<String, Object> artist = only(new DisplayEntry.Browse("ARTIST", t("Placebo"), new DisplayEntry.Target.Artist(9),
                true, null));
        assertThat(artist).containsEntry("type", "playlist")
                .containsEntry("presetParams", Map.of("favorites_url", "blabla", "favorites_title", "Placebo",
                        "favorites_type", "playlist"));
        Map<String, Object> actions = map(artist.get("actions"));
        assertThat(actions).containsOnlyKeys("more", "go", "play", "add", "add-hold");
        assertThat(map(actions.get("go"))).containsEntry("cmd", List.of("browselibrary", "items"))
                .containsEntry("params", Map.of("mode", "albums", "artist_id", 9L, "library_id", "", "menu", 1));
        assertThat(map(actions.get("more"))).containsEntry("window", Map.of("isContextMenu", 1));

        Map<String, Object> year = only(new DisplayEntry.Browse("YEAR", t(2006), new DisplayEntry.Target.Year(2006), false,
                null));
        // the name of the entry, as text (Perl: the raw number of the database; no client notices)
        assertThat(map(year.get("presetParams"))).containsEntry("favorites_title", "2006");
        assertThat(map(map(year.get("actions")).get("more")).get("params"))
                .isEqualTo(Map.of("year", 2006, "menu", 1));
    }

    @Test
    void thePresetsOfTheBrowseEntriesGoIntoTheBase() {
        Request request = render(new DisplayEntry.Folder(t("x"), List.of(new DisplayEntry.Browse("ARTIST", t("Placebo"),
                new DisplayEntry.Target.Artist(9), true, null))), "menu", 1);
        Map<String, Object> base = map(map(request.getResult("base")).get("actions"));
        assertThat(map(base.get("set-preset-1"))).containsEntry("cmd", List.of("jivefavorites", "set_preset", "key:1"));
    }

    @Test
    void deletingAPlaylistAsksBack() {
        Map<String, Object> delete = only(new DisplayEntry.DeletePlaylist(t("Delete Playlist Party"), 77, "Party",
                "file:///Party.m3u"));
        assertThat(delete).containsEntry("style", "item").containsEntry("text", "Delete Playlist Party");
        assertThat(map(map(delete.get("actions")).get("go"))).containsEntry("cmd", List.of("jiveplaylists", "delete"))
                .containsEntry("params", Map.of("url", "file:///Party.m3u", "playlist_id", 77L, "title", "Party",
                        "menu", "track", "menu_all", 1));
    }

    @Test
    void aFolderOpensByItsItemIdAndAnEmptyOneShowsEmpty() {
        DisplayEntry.Folder menu = new DisplayEntry.Folder(t("Info"), List.of(
                new DisplayEntry.Folder(t("Server"), List.of(new DisplayEntry.Text(t("Version: 8.3.0")))),
                new DisplayEntry.Folder(t("Logs"), List.of())));

        Request top = render(menu, "menu", 1);
        Map<String, Object> server = loop(top, "item_loop").getFirst();
        Map<String, Object> go = map(map(server.get("actions")).get("go"));
        assertThat(go.get("cmd")).isEqualTo(List.of("trackinfo", "items"));
        String itemId = (String) map(go.get("params")).get("item_id");
        assertThat(itemId).matches("[a-f0-9]{8}\\.0");

        Request opened = render(menu, "menu", 1, "item_id", itemId);
        assertThat(opened.getResult("title")).isEqualTo("Server");
        assertThat(loop(opened, "item_loop")).extracting(i -> i.get("text")).containsExactly("Version: 8.3.0");

        Request empty = render(menu, "menu", 1, "item_id", itemId.replaceFirst("0$", "1"));
        assertThat(loop(empty, "item_loop")).extracting(i -> i.get("text")).containsExactly(TEXTS.text("EMPTY"));
    }

    @Test
    void reservedLeadingSlotsKeepItemIdsStableWhenQueueActionsAreOmitted() {
        DisplayEntry.Folder menu = new DisplayEntry.Folder(t("Song"), List.of(
                new DisplayEntry.QueueEntry(t("Remove"), new DisplayEntry.QueueOp.Remove(1)),
                new DisplayEntry.Folder(t("More Info"), List.of(new DisplayEntry.Text(t("Track Number: 2"))))));

        Request request = renderWithSlots(menu, 3, "menu", 1);
        assertThat(request.getResult("count")).isEqualTo(2);
        assertThat(loop(request, "item_loop")).extracting(i -> i.get("text")).containsExactly("Remove", "More Info");
        Map<String, Object> go = map(map(loop(request, "item_loop").get(1).get("actions")).get("go"));
        String itemId = (String) map(go.get("params")).get("item_id");
        assertThat(itemId).matches("[a-f0-9]{8}\\.3");

        Request opened = renderWithSlots(menu, 3, "menu", 1, "item_id", itemId);
        assertThat(opened.getResult("title")).isEqualTo("More Info");
        assertThat(loop(opened, "item_loop")).extracting(i -> i.get("text")).containsExactly("Track Number: 2");
    }

    @Test
    void aLongTextGoesIntoTheTextArea() {
        Request request = render(new DisplayEntry.Folder(t("Lyrics"), List.of(new DisplayEntry.LongText("LYRICS",
                t("la la la")))), "menu", 1);
        assertThat(map(request.getResult("window"))).containsEntry("textarea", "la la la");
        assertThat(request.getResult("count")).isEqualTo(0);
        // Perl: no entry said otherwise, so all of them play on touch; without a player the play is defeated
        Map<String, Object> base = map(map(request.getResult("base")).get("actions"));
        assertThat(base.get("go")).isSameAs(base.get("playControl"));
    }

    @Test
    void withoutMenuModeTheCliGetsTheLoopOfNames() {
        Request request = render(new DisplayEntry.Folder(t("x"), List.of(
                new DisplayEntry.Text(t("a")), new DisplayEntry.Folder(t("b"), List.of()),
                new DisplayEntry.Browse("YEAR", t(2006), new DisplayEntry.Target.Year(2006), false, null))));
        List<Map<String, Object>> items = loop(request, "loop_loop");
        assertThat(items.get(0)).containsEntry("name", "a").containsEntry("type", "text")
                .containsEntry("isaudio", 0).containsEntry("hasitems", 0);
        assertThat(items.get(1)).containsEntry("name", "b").containsEntry("hasitems", 1).doesNotContainKey("type");
        assertThat(items.get(2)).containsEntry("isaudio", 1).containsEntry("hasitems", 1)
                .containsEntry("name", TEXTS.text("YEAR") + TEXTS.text("COLON") + " 2006");
        assertThat(request.getResult("base")).isNull();
    }

    @Test
    void aPlaylistCommandNeedsAPlayer() {
        Request request = new Request(null, Operation.of("trackinfo", "playlist", true),
                new HashMap<>(Map.of("_method", "play")));
        renderer.render("trackinfo", new DisplayEntry.Folder(t("x"), List.of()), request);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }
}
